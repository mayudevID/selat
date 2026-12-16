#!/usr/bin/env python3
"""Upload user-supplied catalog photos to the Local Supabase Storage API."""

from __future__ import annotations

import argparse
import hashlib
import json
import mimetypes
import os
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path
from urllib.parse import urlsplit

NAMESPACE = uuid.UUID("4977e945-fac7-4d6d-b4f5-9b88d2616a77")
MAX_BYTES = 5 * 1024 * 1024
ALLOWED = {"image/jpeg", "image/png", "image/webp"}


class Api:
    def __init__(self, base_url: str, key: str):
        self.base_url, self.key = base_url.rstrip("/"), key

    def request(
        self,
        method: str,
        path: str,
        body: bytes | None = None,
        content_type: str = "application/json",
        extra_headers: dict[str, str] | None = None,
    ):
        headers = {"apikey": self.key, "Authorization": f"Bearer {self.key}"}
        if body is not None:
            headers["Content-Type"] = content_type
        headers.update(extra_headers or {})
        request = urllib.request.Request(self.base_url + path, data=body, method=method, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()


def local_url(value: str) -> bool:
    parsed = urlsplit(value)
    return parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost", "::1"}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="JSON array: [{\"car_id\": UUID, \"file\": path, \"primary\": true}]")
    args = parser.parse_args()
    endpoint = os.environ.get("SUPABASE_URL", "").rstrip("/")
    key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "")
    if not endpoint or not local_url(endpoint):
        raise SystemExit("Refusing Storage writes: SUPABASE_URL must be a local HTTP Supabase endpoint.")
    if not key or key.startswith("sb_publishable_"):
        raise SystemExit("SUPABASE_SERVICE_ROLE_KEY must contain a trusted local administrative key.")

    entries = json.loads(args.manifest.read_text(encoding="utf-8"))
    if not isinstance(entries, list) or not entries:
        raise SystemExit("Manifest must be a non-empty JSON array.")
    api = Api(endpoint, key)
    declared_primaries: set[str] = set()
    for entry in entries:
        car_id = str(uuid.UUID(entry["car_id"]))
        is_primary = entry.get("primary", False)
        if not isinstance(is_primary, bool):
            raise SystemExit("The primary field must be true or false.")
        if is_primary and car_id in declared_primaries:
            raise SystemExit(f"More than one primary image was supplied for car {car_id}.")
        if is_primary:
            declared_primaries.add(car_id)
    primary_by_car: set[str] = set()
    for entry in entries:
        car_id = str(uuid.UUID(entry["car_id"]))
        file_path = Path(entry["file"]).expanduser().resolve(strict=True)
        if file_path.suffix.lower() not in {".jpg", ".jpeg", ".png", ".webp"}:
            raise SystemExit(f"Unsupported image extension for {file_path.name}.")
        mime = mimetypes.guess_type(file_path.name)[0]
        if mime not in ALLOWED:
            raise SystemExit(f"Unsupported image content type for {file_path.name}.")
        payload = file_path.read_bytes()
        if not payload or len(payload) > MAX_BYTES:
            raise SystemExit(f"Image must be between 1 byte and 5 MiB: {file_path.name}.")
        signatures = {
            "image/jpeg": payload.startswith(b"\xff\xd8\xff"),
            "image/png": payload.startswith(b"\x89PNG\r\n\x1a\n"),
            "image/webp": payload.startswith(b"RIFF") and payload[8:12] == b"WEBP",
        }
        if not signatures[mime]:
            raise SystemExit(f"File contents do not match the declared image type: {file_path.name}.")
        is_primary = entry.get("primary", False)
        if not isinstance(is_primary, bool):
            raise SystemExit("The primary field must be true or false.")
        sort_order = entry.get("sort_order", 0)
        if not isinstance(sort_order, int) or sort_order < 0:
            raise SystemExit("sort_order must be a non-negative integer.")
        if is_primary and car_id in primary_by_car:
            raise SystemExit(f"More than one primary image was supplied for car {car_id}.")
        if is_primary:
            primary_by_car.add(car_id)

        # Include content so replacing a file under the same filename creates a
        # new immutable object instead of silently overwriting a published image.
        content_hash = hashlib.sha256(payload).hexdigest()
        image_id = str(uuid.uuid5(NAMESPACE, f"{car_id}:{file_path.name}:{content_hash}"))
        storage_path = f"{car_id}/{image_id}{file_path.suffix.lower()}"
        # Check the car before uploading. Only active seeded/catalog entries are eligible.
        car_query = urllib.parse.urlencode({"select": "id", "id": f"eq.{car_id}", "is_active": "eq.true", "limit": "1"})
        status, body = api.request("GET", f"/rest/v1/cars?{car_query}")
        if status != 200 or not json.loads(body):
            raise SystemExit(f"Active car {car_id} was not found; no image was uploaded.")

        existing_query = urllib.parse.urlencode({"select": "id,car_id,storage_path,is_primary", "car_id": f"eq.{car_id}", "is_primary": "eq.true"})
        status, body = api.request("GET", f"/rest/v1/car_images?{existing_query}")
        if status != 200:
            raise SystemExit(f"Could not check existing primary image for {car_id}; no image was uploaded.")
        if is_primary and any(row["id"] != image_id for row in json.loads(body)):
            raise SystemExit(f"Car {car_id} already has a primary image; no image was uploaded.")

        encoded_path = urllib.parse.quote(storage_path, safe="/")
        # Storage API's upsert contract is the x-upsert request header (not a
        # query parameter). The object path is content-addressed and immutable.
        status, _ = api.request(
            "POST", f"/storage/v1/object/car-images/{encoded_path}", payload, mime,
            extra_headers={"x-upsert": "true"},
        )
        if not 200 <= status < 300:
            raise SystemExit(f"Storage upload failed for {storage_path} (HTTP {status}); metadata was not published.")

        existing_query = urllib.parse.urlencode({"select": "id,car_id,storage_path,image_type,sort_order,is_primary,is_published", "id": f"eq.{image_id}", "limit": "1"})
        status, body = api.request("GET", f"/rest/v1/car_images?{existing_query}")
        if status != 200:
            raise SystemExit(f"Could not check image metadata for {storage_path} (HTTP {status}).")
        existing = json.loads(body)
        if existing:
            if any(existing[0].get(key) != value for key, value in {
                "id": image_id, "car_id": car_id, "storage_path": storage_path,
            }.items()):
                raise SystemExit(f"Deterministic metadata ID already belongs to another row: {image_id}.")
            # Manifest edits intentionally reconcile metadata for this exact
            # content-addressed object. Storage objects and unrelated rows stay untouched.
            update = {
                "image_type": "exterior", "sort_order": sort_order,
                "is_primary": is_primary, "is_published": True,
            }
            if any(existing[0].get(key) != value for key, value in update.items()):
                update_query = urllib.parse.urlencode({"id": f"eq.{image_id}", "car_id": f"eq.{car_id}"})
                status, _ = api.request("PATCH", f"/rest/v1/car_images?{update_query}", json.dumps(update).encode(), "application/json")
                if not 200 <= status < 300:
                    raise SystemExit(f"Could not reconcile metadata for {storage_path} (HTTP {status}).")
                print(f"Metadata updated: {storage_path}")
            else:
                print(f"Already present: {storage_path}")
            continue

        row = {
            "id": image_id, "car_id": car_id, "storage_path": storage_path,
            "image_type": "exterior", "sort_order": sort_order,
            "is_primary": is_primary, "is_published": True,
        }
        status, _ = api.request("POST", "/rest/v1/car_images", json.dumps(row).encode(), "application/json")
        if not 200 <= status < 300:
            raise SystemExit(
                f"Image uploaded but metadata insert failed for {storage_path} (HTTP {status}). "
                "Object was kept; resolve the metadata issue and rerun or remove this exact fixture object manually."
            )
        print(f"Uploaded and published: {storage_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
