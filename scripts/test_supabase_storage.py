#!/usr/bin/env python3
"""Local Supabase Storage authorization tests using real Auth JWTs and object API."""

from __future__ import annotations

import json
import os
import secrets
import struct
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zlib
from dataclasses import dataclass
from urllib.parse import urlsplit

assertion_count = 0


def png_pixel(red: int, green: int, blue: int) -> bytes:
    """Build a valid 1x1 RGBA PNG fixture without third-party packages."""

    def chunk(kind: bytes, payload: bytes) -> bytes:
        body = kind + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0)
    scanline = bytes((0, red, green, blue, 255))
    png = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(scanline))
        + chunk(b"IEND", b"")
    )
    return png


@dataclass
class Response:
    status: int
    body: bytes


class Api:
    def __init__(self, base_url: str, api_key: str, bearer: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.bearer = bearer or api_key

    def request(
        self,
        method: str,
        route: str,
        *,
        body: bytes | dict | None = None,
        content_type: str | None = None,
        upsert: bool | None = None,
    ) -> Response:
        headers = {
            "apikey": self.api_key,
            "Authorization": f"Bearer {self.bearer}",
        }
        if isinstance(body, dict):
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        else:
            data = body
            if content_type:
                headers["Content-Type"] = content_type
        if upsert is not None:
            headers["x-upsert"] = "true" if upsert else "false"
        request = urllib.request.Request(
            f"{self.base_url}{route}", data=data, headers=headers, method=method
        )
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return Response(response.status, response.read())
        except urllib.error.HTTPError as error:
            return Response(error.code, error.read())

    def storage_upload(self, bucket: str, path: str, image: bytes, *, upsert: bool = False) -> Response:
        encoded = urllib.parse.quote(path, safe="/")
        return self.request(
            "POST",
            f"/storage/v1/object/{bucket}/{encoded}",
            body=image,
            content_type="image/png",
            upsert=upsert,
        )

    def storage_remove(self, bucket: str, paths: list[str]) -> Response:
        return self.request(
            "DELETE", f"/storage/v1/object/{bucket}", body={"prefixes": paths}
        )

    def storage_download(self, bucket: str, path: str, *, public: bool = False) -> Response:
        encoded = urllib.parse.quote(path, safe="/")
        access = "public" if public else "authenticated"
        return self.request("GET", f"/storage/v1/object/{access}/{bucket}/{encoded}")


def require(condition: bool, message: str) -> None:
    global assertion_count
    if not condition:
        raise AssertionError(message)
    assertion_count += 1
    print(f"PASS {message}")


def require_ok(response: Response, message: str) -> None:
    require(200 <= response.status < 300, f"{message} (HTTP {response.status})")


def require_denied(response: Response, message: str) -> None:
    require(not 200 <= response.status < 300, f"{message} (HTTP {response.status})")


def create_user(admin: Api, base_url: str, user_ids: list[str]) -> tuple[str, str]:
    email = f"storage-{uuid.uuid4().hex}@example.test"
    password = secrets.token_urlsafe(32)
    created = admin.request(
        "POST",
        "/auth/v1/admin/users",
        body={"email": email, "password": password, "email_confirm": True},
    )
    require_ok(created, "create local Auth fixture")
    user_id = json.loads(created.body)["id"]
    user_ids.append(user_id)

    anon_key = os.environ["ANON_KEY"]
    signed_in = Api(base_url, anon_key).request(
        "POST",
        "/auth/v1/token?grant_type=password",
        body={"email": email, "password": password},
    )
    require_ok(signed_in, "sign in local Auth fixture")
    access_token = json.loads(signed_in.body)["access_token"]
    return user_id, access_token


def cleanup(admin: Api, service_role: Api, user_ids: list[str], objects: dict[str, list[str]]) -> None:
    errors: list[str] = []
    for bucket, paths in objects.items():
        if paths:
            response = service_role.storage_remove(bucket, paths)
            if not 200 <= response.status < 300:
                errors.append(f"Storage API cleanup for bucket {bucket} returned HTTP {response.status}")
    for user_id in user_ids:
        profile = service_role.request(
            "DELETE",
            f"/rest/v1/profiles?id=eq.{urllib.parse.quote(user_id)}",
            content_type="application/json",
        )
        if not 200 <= profile.status < 300:
            errors.append(f"profile fixture cleanup returned HTTP {profile.status}")
        deleted = admin.request("DELETE", f"/auth/v1/admin/users/{user_id}")
        if not 200 <= deleted.status < 300:
            errors.append(f"Auth fixture cleanup returned HTTP {deleted.status}")
    if errors:
        raise RuntimeError("; ".join(errors))


def main() -> int:
    base_url = os.environ.get("SUPABASE_URL", "").rstrip("/")
    anon_key = os.environ.get("ANON_KEY", "")
    service_key = os.environ.get("SERVICE_ROLE_KEY", "")
    require(bool(base_url and anon_key and service_key), "local Supabase test credentials are present")

    parsed = urlsplit(base_url)
    require(parsed.scheme in ("http", "https") and parsed.hostname in ("127.0.0.1", "localhost", "::1"),
            "refuse non-local Supabase endpoints")

    admin = Api(base_url, service_key, service_key)
    service_role = Api(base_url, service_key, service_key)
    user_ids: list[str] = []
    object_cleanup: dict[str, list[str]] = {"avatars": [], "car-images": []}
    primary_error: BaseException | None = None

    try:
        user_a_id, user_a_token = create_user(admin, base_url, user_ids)
        user_b_id, user_b_token = create_user(admin, base_url, user_ids)

        user_a = Api(base_url, anon_key, user_a_token)
        user_b = Api(base_url, anon_key, user_b_token)
        anon = Api(base_url, anon_key, anon_key)

        avatar_a = f"{user_a_id}/{uuid.uuid4().hex}.png"
        avatar_b = f"{user_b_id}/{uuid.uuid4().hex}.png"
        image_a = png_pixel(220, 20, 60)
        image_b = png_pixel(20, 180, 60)
        overwrite_attempt = png_pixel(20, 60, 220)

        require_ok(user_a.storage_upload("avatars", avatar_a, image_a), "User A uploads own avatar")
        object_cleanup["avatars"].append(avatar_a)
        require_ok(user_b.storage_upload("avatars", avatar_b, image_b), "User B uploads own avatar")
        object_cleanup["avatars"].append(avatar_b)
        require(user_a.storage_download("avatars", avatar_a).body == image_a, "User A can read own avatar")
        require(user_b.storage_download("avatars", avatar_b).body == image_b, "User B can read own avatar")

        cross_delete = user_a.storage_remove("avatars", [avatar_b])
        after_delete = user_b.storage_download("avatars", avatar_b)
        require(after_delete.status == 200 and after_delete.body == image_b,
                f"User A cannot delete User B avatar; it remains intact (DELETE HTTP {cross_delete.status})")

        cross_update = user_a.storage_upload("avatars", avatar_b, overwrite_attempt, upsert=True)
        after_update = user_b.storage_download("avatars", avatar_b)
        require(not 200 <= cross_update.status < 300 and after_update.status == 200 and after_update.body == image_b,
                f"User A cannot update User B avatar (upload HTTP {cross_update.status})")

        anonymous_read = anon.storage_download("avatars", avatar_b)
        require(not 200 <= anonymous_read.status < 300 and anonymous_read.body != image_b,
                f"anonymous cannot access private avatar (HTTP {anonymous_read.status})")

        own_delete = user_a.storage_remove("avatars", [avatar_a])
        after_own_delete = user_a.storage_download("avatars", avatar_a)
        require(200 <= own_delete.status < 300 and not 200 <= after_own_delete.status < 300,
                f"User A deletes own avatar and it is no longer available (DELETE HTTP {own_delete.status}, GET HTTP {after_own_delete.status})")
        object_cleanup["avatars"].remove(avatar_a)

        catalog_path = f"ci-fixtures/{uuid.uuid4().hex}.png"
        catalog_fixture = png_pixel(240, 180, 20)
        require_ok(service_role.storage_upload("car-images", catalog_path, catalog_fixture),
                   "initialize public catalog image fixture")
        object_cleanup["car-images"].append(catalog_path)
        require(anon.storage_download("car-images", catalog_path, public=True).body == catalog_fixture,
                "published catalog image is publicly readable")

        catalog_upload = user_a.storage_upload("car-images", f"ci-fixtures/{uuid.uuid4().hex}.png", image_a)
        require_denied(catalog_upload, "client cannot upload catalog images")
        catalog_delete = user_a.storage_remove("car-images", [catalog_path])
        catalog_after_delete = anon.storage_download("car-images", catalog_path, public=True)
        require(catalog_after_delete.status == 200 and catalog_after_delete.body == catalog_fixture,
                f"client cannot delete catalog images; fixture remains intact (DELETE HTTP {catalog_delete.status})")
    except BaseException as error:
        primary_error = error
        raise
    finally:
        try:
            cleanup(admin, service_role, user_ids, object_cleanup)
        except Exception as cleanup_error:
            if primary_error is None:
                raise
            print(f"WARNING local fixture cleanup failed: {cleanup_error}", file=sys.stderr)
    print(f"PASS Storage API integration assertions: {assertion_count}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
