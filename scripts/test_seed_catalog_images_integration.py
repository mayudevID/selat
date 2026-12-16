#!/usr/bin/env python3
"""Exercise the catalog image bootstrap against a disposable Local Supabase stack."""

from __future__ import annotations

import json
import os
import struct
import subprocess
import sys
import tempfile
import unittest
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zlib
from pathlib import Path
from urllib.parse import urlsplit

MAX_BYTES = 5 * 1024 * 1024
REPO = Path(__file__).resolve().parents[1]


def png_fixture(rgb: tuple[int, int, int]) -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    header = struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(
        b"IDAT", zlib.compress(b"\0" + bytes(rgb))
    ) + chunk(b"IEND", b"")


class Api:
    def __init__(self, base_url: str, key: str):
        self.base_url = base_url.rstrip("/")
        self.key = key

    def request(self, method: str, path: str, body: bytes | None = None, content_type: str = "application/json", extra_headers=None):
        headers = {"apikey": self.key, "Authorization": f"Bearer {self.key}"}
        if body is not None:
            headers["Content-Type"] = content_type
        headers.update(extra_headers or {})
        request = urllib.request.Request(self.base_url + path, data=body, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()

    def json(self, method: str, path: str, value=None):
        body = None if value is None else json.dumps(value).encode()
        status, response = self.request(method, path, body)
        return status, json.loads(response) if response else None


class SeedCatalogImagesIntegrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if os.environ.get("SELAT_DISPOSABLE_SUPABASE") != "1":
            raise unittest.SkipTest("Set SELAT_DISPOSABLE_SUPABASE=1 only for an isolated disposable stack.")
        cls.endpoint = os.environ.get("SUPABASE_URL", "").rstrip("/")
        cls.admin_key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY") or os.environ.get("SERVICE_ROLE_KEY", "")
        cls.anon_key = os.environ.get("SUPABASE_ANON_KEY") or os.environ.get("ANON_KEY") or os.environ.get("PUBLISHABLE_KEY", "")
        parsed = urlsplit(cls.endpoint)
        if parsed.scheme != "http" or parsed.hostname not in {"127.0.0.1", "localhost", "::1"}:
            raise unittest.SkipTest("Image bootstrap integration accepts only a local HTTP Supabase endpoint.")
        if not cls.admin_key or not cls.anon_key:
            raise unittest.SkipTest("Local Supabase administrative and anonymous keys are required in the environment.")
        cls.admin = Api(cls.endpoint, cls.admin_key)
        cls.anon = Api(cls.endpoint, cls.anon_key)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="selat-image-integration-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.manufacturer_id = str(uuid.uuid4())
        self.car_id = str(uuid.uuid4())
        self.addCleanup(self._cleanup)
        suffix = uuid.uuid4().hex
        status, _ = self.admin.json("POST", "/rest/v1/manufacturers", {
            "id": self.manufacturer_id,
            "name": f"Selat integration {suffix}",
            "slug": f"selat-integration-{suffix}",
            "is_active": True,
        })
        self.assertIn(status, (200, 201), "Could not create isolated integration manufacturer.")
        status, _ = self.admin.json("POST", "/rest/v1/cars", {
            "id": self.car_id,
            "manufacturer_id": self.manufacturer_id,
            "name": "Integration fixture vehicle",
            "slug": f"selat-integration-car-{suffix}",
            "vehicle_type": "mpv",
            "production_year": 2024,
            "transmission": "automatic",
            "fuel_type": "gasoline",
            "seating_capacity": 5,
            "daily_rate": 1_000_000,
            "description": "Disposable image bootstrap fixture.",
            "is_active": True,
        })
        self.assertIn(status, (200, 201), "Could not create isolated integration vehicle.")

    def test_upload_public_bytes_idempotency_content_addressing_and_reconciliation(self):
        first = self._image("gallery/front.png", (255, 0, 0))
        second = self._image("gallery/rear.png", (0, 0, 255))
        manifest = self._manifest([
            {"car_id": self.car_id, "file": str(first), "primary": True, "sort_order": 5},
            {"car_id": self.car_id, "file": str(second), "primary": False, "sort_order": 2},
        ])
        self._run_bootstrap(manifest)
        rows = self._rows()
        self.assertEqual(2, len(rows))
        self.assertEqual(1, sum(1 for row in rows if row["is_primary"]))
        self.assertEqual([2, 5], [row["sort_order"] for row in sorted(rows, key=lambda row: row["sort_order"])])
        for row, expected in ((self._row_for_image(rows, first), first.read_bytes()),
                              (self._row_for_image(rows, second), second.read_bytes())):
            status, downloaded = self._public_download(row["storage_path"])
            self.assertEqual(200, status)
            self.assertEqual(expected, downloaded)

        self._run_bootstrap(manifest)
        self.assertEqual(2, len(self._rows()), "An identical manifest rerun must not duplicate metadata.")

        reconciled = self._manifest([{"car_id": self.car_id, "file": str(second), "primary": False, "sort_order": 0}])
        self._run_bootstrap(reconciled)
        rear = self._row_for_image(self._rows(), second)
        self.assertEqual(0, rear["sort_order"])
        self.assertFalse(rear["is_primary"])
        self.assertTrue(self._row_for_image(self._rows(), first)["is_primary"])

        conflict = self._manifest([{"car_id": self.car_id, "file": str(second), "primary": True, "sort_order": 0}])
        failed = self._run_bootstrap(conflict, expect_success=False)
        self.assertIn("already has a primary image", failed.stderr)
        self.assertEqual(1, sum(1 for row in self._rows() if row["is_primary"]))

        changed = self._image("changed/same.png", (0, 255, 0))
        old_named = self._image("original/same.png", (10, 20, 30))
        self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(old_named), "primary": False, "sort_order": 8}]))
        before = self._rows()
        old_path = self._row_for_image(before, old_named)["storage_path"]
        self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(changed), "primary": False, "sort_order": 9}]))
        after = self._rows()
        new_path = self._row_for_image(after, changed)["storage_path"]
        all_paths = {row["storage_path"] for row in after}
        self.assertNotEqual(old_path, new_path)
        self.assertIn(old_path, all_paths, "Replacing same-name content must retain the immutable old object.")
        self.assertIn(new_path, all_paths)

    def test_invalid_images_inactive_car_and_unauthorized_mutations_are_rejected(self):
        invalid = self.root / "bad.jpg"
        invalid.write_bytes(png_fixture((9, 9, 9)))
        result = self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(invalid)}]), expect_success=False)
        self.assertIn("contents do not match", result.stderr)
        self.assertEqual([], self._rows())

        oversized = self.root / "large.png"
        oversized.write_bytes(png_fixture((1, 2, 3)) + b"x" * MAX_BYTES)
        result = self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(oversized)}]), expect_success=False)
        self.assertIn("between 1 byte and 5 MiB", result.stderr)
        self.assertEqual([], self._rows())

        self._patch_car(active=False)
        valid = self._image("inactive.png", (4, 5, 6))
        result = self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(valid)}]), expect_success=False)
        self.assertIn("was not found", result.stderr)
        self.assertEqual([], self._rows())
        self._patch_car(active=True)

        attack_path = f"{self.car_id}/unauthorized.png"
        self.addCleanup(self._remove_object, attack_path)
        status, _ = self.anon.request(
            "POST", f"/storage/v1/object/car-images/{urllib.parse.quote(attack_path, safe='/')}",
            png_fixture((7, 8, 9)), "image/png", {"x-upsert": "true"},
        )
        self.assertIn(status, (400, 401, 403), "Anonymous catalog image upload unexpectedly succeeded.")
        status, _ = self.anon.request(
            "POST", "/rest/v1/car_images",
            json.dumps({
                "id": str(uuid.uuid4()), "car_id": self.car_id,
                "storage_path": f"{self.car_id}/unauthorized.png", "image_type": "gallery",
                "sort_order": 0, "is_primary": False, "is_published": True,
            }).encode(),
        )
        self.assertIn(status, (401, 403), "Anonymous catalog metadata insert unexpectedly succeeded.")

        allowed_fixture = self._image("published.png", (11, 12, 13))
        self._run_bootstrap(self._manifest([{"car_id": self.car_id, "file": str(allowed_fixture), "sort_order": 0}]))
        row = self._row_for_image(self._rows(), allowed_fixture)
        metadata_query = urllib.parse.urlencode({"id": f"eq.{row['id']}"})
        status, _ = self.anon.json("PATCH", f"/rest/v1/car_images?{metadata_query}", {"sort_order": 99})
        self.assertIn(status, (401, 403), "Anonymous catalog metadata update unexpectedly succeeded.")
        self.assertEqual(0, self._row_for_image(self._rows(), allowed_fixture)["sort_order"])

    def test_metadata_failure_keeps_uploaded_fixture_and_unrelated_storage_object(self):
        unrelated_path = f"integration-unrelated/{uuid.uuid4()}.png"
        unrelated_bytes = png_fixture((31, 32, 33))
        status, _ = self.admin.request(
            "POST", f"/storage/v1/object/car-images/{unrelated_path}", unrelated_bytes, "image/png",
            {"x-upsert": "false"},
        )
        self.assertIn(status, (200, 201), "Could not create isolated unrelated-object sentinel.")
        self.addCleanup(self._remove_object, unrelated_path)

        image = self._image("metadata-failure.png", (40, 50, 60))
        result = self._run_bootstrap(self._manifest([{
            "car_id": self.car_id, "file": str(image), "primary": False, "sort_order": 2**31,
        }]), expect_success=False)
        self.assertIn("metadata insert failed", result.stderr)
        self.assertEqual([], self._rows())
        storage_path = self._expected_storage_path(image)
        status, uploaded = self._public_download(storage_path)
        self.assertEqual(200, status, "Upload-first policy should retain the uploaded fixture after metadata failure.")
        self.assertEqual(image.read_bytes(), uploaded)
        status, still_there = self._public_download(unrelated_path)
        self.assertEqual(200, status)
        self.assertEqual(unrelated_bytes, still_there)

    def _run_bootstrap(self, manifest: Path, expect_success=True):
        environment = os.environ.copy()
        environment["SUPABASE_URL"] = self.endpoint
        environment["SUPABASE_SERVICE_ROLE_KEY"] = self.admin_key
        process = subprocess.run(
            [sys.executable, str(REPO / "scripts/seed_catalog_images.py"), str(manifest)],
            cwd=REPO, env=environment, capture_output=True, text=True, timeout=90,
        )
        if expect_success:
            self.assertEqual(0, process.returncode, process.stderr)
        else:
            self.assertNotEqual(0, process.returncode)
        return process

    def _image(self, relative: str, rgb: tuple[int, int, int]) -> Path:
        target = self.root / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(png_fixture(rgb))
        return target

    def _manifest(self, rows) -> Path:
        path = self.root / f"manifest-{uuid.uuid4().hex}.json"
        path.write_text(json.dumps(rows), encoding="utf-8")
        return path

    def _rows(self):
        query = urllib.parse.urlencode({
            "select": "id,car_id,storage_path,image_type,sort_order,is_primary,is_published",
            "car_id": f"eq.{self.car_id}", "order": "sort_order.asc,id.asc",
        })
        status, rows = self.admin.json("GET", f"/rest/v1/car_images?{query}")
        self.assertEqual(200, status)
        return rows or []

    def _row_for_image(self, rows, image: Path):
        expected = self._expected_storage_path(image)
        matches = [row for row in rows if row["storage_path"] == expected]
        self.assertEqual(1, len(matches), f"Expected one metadata row for content-addressed path {expected}")
        return matches[0]

    def _public_download(self, path: str):
        url = f"{self.endpoint}/storage/v1/object/public/car-images/{urllib.parse.quote(path, safe='/')}"
        request = urllib.request.Request(url, method="GET")
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()

    def _patch_car(self, active: bool):
        query = urllib.parse.urlencode({"id": f"eq.{self.car_id}"})
        status, _ = self.admin.json("PATCH", f"/rest/v1/cars?{query}", {"is_active": active})
        self.assertIn(status, (200, 204))

    def _expected_storage_path(self, image: Path) -> str:
        import hashlib
        import uuid as uuid_module
        namespace = uuid_module.UUID("4977e945-fac7-4d6d-b4f5-9b88d2616a77")
        digest = hashlib.sha256(image.read_bytes()).hexdigest()
        image_id = uuid_module.uuid5(namespace, f"{self.car_id}:{image.name}:{digest}")
        return f"{self.car_id}/{image_id}{image.suffix.lower()}"

    def _remove_object(self, path: str):
        quoted = urllib.parse.quote(path, safe="/")
        status, _ = self.admin.json("DELETE", "/storage/v1/object/car-images", {"prefixes": [path]})
        if status not in (200, 204):
            # Still exact to the test-owned path; never enumerate or sweep bucket contents.
            self.admin.request("DELETE", f"/storage/v1/object/car-images/{quoted}")

    def _cleanup(self):
        query = urllib.parse.urlencode({"select": "storage_path", "car_id": f"eq.{self.car_id}"})
        status, rows = self.admin.json("GET", f"/rest/v1/car_images?{query}")
        if status == 200:
            for row in rows or []:
                if row.get("storage_path", "").startswith(self.car_id + "/"):
                    self._remove_object(row["storage_path"])
        for path in self.root.glob("manifest-*.json"):
            try:
                for row in json.loads(path.read_text(encoding="utf-8")):
                    file_path = Path(row.get("file", ""))
                    if file_path.exists():
                        self._remove_object(self._expected_storage_path(file_path))
            except (OSError, ValueError, KeyError):
                pass
        metadata_filter = urllib.parse.urlencode({"car_id": f"eq.{self.car_id}"})
        self.admin.request("DELETE", f"/rest/v1/car_images?{metadata_filter}")
        self.admin.request("DELETE", f"/rest/v1/cars?id=eq.{self.car_id}")
        self.admin.request("DELETE", f"/rest/v1/manufacturers?id=eq.{self.manufacturer_id}")


if __name__ == "__main__":
    unittest.main(verbosity=2)
