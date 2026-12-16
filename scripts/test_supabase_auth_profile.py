#!/usr/bin/env python3
"""Local Supabase Auth and profile API tests using isolated test identities."""

from __future__ import annotations

import json
import os
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass
from urllib.parse import urlsplit


@dataclass
class Response:
    status: int
    body: bytes


class Api:
    def __init__(self, base_url: str, api_key: str, bearer: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.bearer = bearer or api_key

    def request(self, method: str, route: str, body: dict | None = None) -> Response:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {
            "apikey": self.api_key,
            "Authorization": f"Bearer {self.bearer}",
        }
        if data is not None:
            headers["Content-Type"] = "application/json"
        if route.startswith("/rest/v1/"):
            headers["Accept"] = "application/json"
            headers["Prefer"] = "return=representation"
        request = urllib.request.Request(
            f"{self.base_url}{route}", data=data, headers=headers, method=method
        )
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return Response(response.status, response.read())
        except urllib.error.HTTPError as error:
            return Response(error.code, error.read())


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)
    print(f"PASS {message}")


def require_ok(response: Response, message: str) -> None:
    require(200 <= response.status < 300, f"{message} (HTTP {response.status})")


def create_user(
    base_url: str, anon_key: str, name: str, old_password: str, user_ids: list[str]
) -> tuple[str, str, str]:
    email = f"profile-{uuid.uuid4().hex}@example.test"
    result = Api(base_url, anon_key).request(
        "POST",
        "/auth/v1/signup",
        {"email": email, "password": old_password, "data": {"full_name": name}},
    )
    require_ok(result, f"{name} registers through the public Auth API")
    payload = json.loads(result.body)
    user_id = payload.get("user", {}).get("id") or payload.get("id")
    if user_id:
        user_ids.append(user_id)
    access_token = payload.get("access_token")
    require(bool(user_id and access_token), "local signup returns a user session (email confirmation disabled)")
    return user_id, access_token, email


def cleanup(base_url: str, service_key: str, user_ids: list[str]) -> None:
    admin = Api(base_url, service_key, service_key)
    errors: list[str] = []
    for user_id in user_ids:
        profile = admin.request(
            "DELETE", f"/rest/v1/profiles?id=eq.{urllib.parse.quote(user_id)}"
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
    require(
        parsed.scheme in ("http", "https") and parsed.hostname in ("127.0.0.1", "localhost", "::1"),
        "refuse non-local Supabase endpoints",
    )

    initial_password = secrets.token_urlsafe(24)
    updated_password = secrets.token_urlsafe(24)
    user_ids: list[str] = []
    failure: BaseException | None = None
    try:
        user_a_id, user_a_token, user_a_email = create_user(
            base_url, anon_key, "User A", initial_password, user_ids
        )
        user_b_id, user_b_token, user_b_email = create_user(
            base_url, anon_key, "User B", secrets.token_urlsafe(24), user_ids
        )

        user_a = Api(base_url, anon_key, user_a_token)
        user_b = Api(base_url, anon_key, user_b_token)
        wrong_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": secrets.token_urlsafe(24)},
        )
        require(not 200 <= wrong_login.status < 300, "invalid password is rejected")

        profile_a = user_a.request(
            "GET",
            f"/rest/v1/profiles?select=id,full_name,phone,birth_date,birth_place,occupation,address,avatar_path&id=eq.{user_a_id}",
        )
        require_ok(profile_a, "authenticated user reads own profile")
        decoded_a = json.loads(profile_a.body)
        require(
            len(decoded_a) == 1 and decoded_a[0]["id"] == user_a_id,
            "Auth trigger creates a profile owned by the new Auth UUID",
        )
        require("email" not in decoded_a[0], "profile response does not duplicate Auth email")

        cross_read = user_a.request(
            "GET", f"/rest/v1/profiles?select=id&id=eq.{user_b_id}"
        )
        require_ok(cross_read, "cross-user profile read query completes")
        require(json.loads(cross_read.body) == [], "RLS hides another user's profile")
        profile_b = user_b.request(
            "GET", f"/rest/v1/profiles?select=id,full_name&id=eq.{user_b_id}"
        )
        require_ok(profile_b, "User B reads own profile")
        require(
            len(json.loads(profile_b.body)) == 1,
            "User B profile remains available to its owner",
        )

        update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_a_id}",
            {"full_name": "User A Updated", "phone": "+628123456789"},
        )
        require_ok(update, "user updates allowed profile fields")
        updated_rows = json.loads(update.body)
        require(
            len(updated_rows) == 1
            and updated_rows[0]["full_name"] == "User A Updated"
            and updated_rows[0]["phone"] == "+628123456789",
            "profile update returns the row owned by the active user",
        )

        cross_update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_b_id}",
            {"full_name": "Changed by A"},
        )
        require_ok(cross_update, "cross-user profile update query completes")
        require(json.loads(cross_update.body) == [], "RLS prevents cross-user profile update")

        protected_update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_a_id}",
            {"id": user_b_id},
        )
        require(
            not 200 <= protected_update.status < 300,
            "profile ownership field cannot be changed by the user",
        )

        changed = user_a.request("PUT", "/auth/v1/user", {"password": updated_password})
        require_ok(changed, "authenticated user updates password through Auth API")
        old_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": initial_password},
        )
        require(not 200 <= old_login.status < 300, "old password is rejected after password update")
        new_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": updated_password},
        )
        require_ok(new_login, "new password signs in through Auth API")
        new_session = json.loads(new_login.body)
        require(new_session.get("user", {}).get("id") == user_a_id, "password update preserves account identity")
    except BaseException as error:
        failure = error
    finally:
        try:
            cleanup(base_url, service_key, user_ids)
        except BaseException as cleanup_error:
            if failure is None:
                failure = cleanup_error
            else:
                print(f"CLEANUP ERROR: {cleanup_error}", file=sys.stderr)

    if failure is not None:
        print(f"FAIL {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
