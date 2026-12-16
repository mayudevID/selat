#!/usr/bin/env python3
"""Execution regression tests for the catalog image bootstrap without remote data."""

import contextlib
import io
import json
import os
import struct
import tempfile
import unittest
import uuid
import zlib
from pathlib import Path
from unittest.mock import patch

import seed_catalog_images as seed

CAR = "30000000-0000-4000-8000-000000000001"


def png_fixture(rgb):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    header = struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(b"\0" + bytes(rgb))) + chunk(b"IEND", b"")


PNG_A = png_fixture((255, 0, 0))
PNG_B = png_fixture((0, 0, 255))


class FakeApi:
    def __init__(self, *_):
        self.objects = {}
        self.rows = {}
        self.calls = []
        self.active_cars = {CAR}
        self.fail_metadata = False

    def request(self, method, path, body=None, content_type="application/json", extra_headers=None):
        self.calls.append((method, path, body, content_type, extra_headers or {}))
        parsed = seed.urllib.parse.urlsplit(path)
        query = dict(seed.urllib.parse.parse_qsl(parsed.query))
        if parsed.path == "/rest/v1/cars":
            car = query.get("id", "")[3:]
            return 200, json.dumps([{"id": car}] if car in self.active_cars else []).encode()
        if parsed.path == "/rest/v1/car_images" and method == "GET":
            if "id" in query:
                rows = [row for row in self.rows.values() if row["id"] == query["id"][3:]]
            else:
                car = query["car_id"][3:]
                rows = [row for row in self.rows.values() if row["car_id"] == car and row["is_primary"]]
            return 200, json.dumps(rows).encode()
        if parsed.path.startswith("/storage/v1/object/car-images/"):
            path = seed.urllib.parse.unquote(parsed.path.rsplit("/", 1)[1])
            if method == "POST":
                self.objects[path] = body
                return 200, b"{}"
        if parsed.path == "/rest/v1/car_images" and method == "POST":
            if self.fail_metadata:
                return 400, b"failure"
            row = json.loads(body)
            self.rows[row["id"]] = row
            return 201, b"{}"
        if parsed.path == "/rest/v1/car_images" and method == "PATCH":
            row_id = query["id"][3:]
            self.rows[row_id].update(json.loads(body))
            return 204, b""
        raise AssertionError((method, path))


class SeedCatalogImagesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.image = self.root / "same.png"
        self.image.write_bytes(PNG_A)
        self.manifest = self.root / "manifest.json"
        self.api = FakeApi()
        self.env = patch.dict(os.environ, {
            "SUPABASE_URL": "http://127.0.0.1:54321",
            "SUPABASE_SERVICE_ROLE_KEY": "local-test-admin",
        })
        self.env.start()
        self.api_patch = patch.object(seed, "Api", return_value=self.api)
        self.api_patch.start()

    def tearDown(self):
        self.api_patch.stop()
        self.env.stop()
        self.temp.cleanup()

    def run_seed(self, rows=None):
        self.manifest.write_text(json.dumps(rows or [{"car_id": CAR, "file": str(self.image), "primary": True}]))
        output = io.StringIO()
        with patch("sys.argv", ["seed_catalog_images.py", str(self.manifest)]), contextlib.redirect_stdout(output):
            seed.main()
        return output.getvalue()

    def test_upload_rerun_path_public_url_and_primary(self):
        self.run_seed()
        first_id, row = next(iter(self.api.rows.items()))
        self.assertEqual(row["id"], first_id)
        self.assertTrue(row["is_primary"])
        self.assertEqual(len(self.api.objects), 1)
        upload = next(call for call in self.api.calls if call[1].startswith("/storage/v1/object/car-images/"))
        self.assertNotIn("?upsert=true", upload[1])
        self.assertEqual({"x-upsert": "true"}, upload[4])
        self.assertIn("Already present", self.run_seed())
        self.assertEqual(len(self.api.rows), 1)

    def test_different_content_with_same_filename_is_immutable(self):
        self.run_seed()
        self.image.write_bytes(PNG_B)
        self.run_seed([{"car_id": CAR, "file": str(self.image), "primary": False, "sort_order": 1}])
        self.assertEqual(len(self.api.rows), 2)
        self.assertEqual(len(self.api.objects), 2)

    def test_manifest_order_and_primary_update_reconciled(self):
        self.run_seed()
        self.run_seed([{"car_id": CAR, "file": str(self.image), "primary": False, "sort_order": 7}])
        row = next(iter(self.api.rows.values()))
        self.assertFalse(row["is_primary"])
        self.assertEqual(row["sort_order"], 7)
        self.assertTrue(any(call[0] == "PATCH" for call in self.api.calls))

    def test_invalid_signature_rejected_before_any_upload(self):
        self.image.write_bytes(b"not a png")
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.assertFalse(self.api.objects)

    def test_inactive_or_unknown_vehicle_rejected(self):
        self.api.active_cars.clear()
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.assertFalse(self.api.objects)

    def test_non_local_endpoint_rejected(self):
        with patch.dict(os.environ, {"SUPABASE_URL": "https://example.com"}):
            with self.assertRaises(SystemExit):
                self.run_seed()
        self.assertFalse(self.api.objects)

    def test_publishable_client_key_is_rejected_for_upload(self):
        with patch.dict(os.environ, {"SUPABASE_SERVICE_ROLE_KEY": "sb_publishable_test"}):
            with self.assertRaises(SystemExit):
                self.run_seed()
        self.assertFalse(self.api.objects)

    def test_oversized_and_mime_signature_mismatch_rejected(self):
        self.image.write_bytes(b"\x89PNG\r\n\x1a\n" + b"x" * seed.MAX_BYTES)
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.image.write_bytes(b"\x89PNG\r\n\x1a\nvalid")
        self.image.rename(self.root / "wrong.gif")
        self.image = self.root / "wrong.gif"
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.assertFalse(self.api.objects)

    def test_publish_conflict_rejected_before_upload(self):
        other_id = str(uuid.uuid4())
        self.api.rows[other_id] = {"id": other_id, "car_id": CAR, "is_primary": True}
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.assertFalse(self.api.objects)

    def test_metadata_failure_keeps_uploaded_object(self):
        self.api.fail_metadata = True
        with self.assertRaises(SystemExit):
            self.run_seed()
        self.assertEqual(len(self.api.objects), 1)
        self.assertFalse(self.api.rows)

    def test_unrelated_objects_are_preserved(self):
        self.api.objects["unrelated/keep.png"] = b"keep"
        self.run_seed()
        self.assertEqual(self.api.objects["unrelated/keep.png"], b"keep")

    def test_duplicate_primary_and_bad_vehicle_uuid_are_rejected(self):
        with self.assertRaises(SystemExit):
            self.run_seed([{"car_id": CAR, "file": str(self.image), "primary": True},
                           {"car_id": CAR, "file": str(self.image), "primary": True}])
        with self.assertRaises(ValueError):
            self.run_seed([{"car_id": "bad", "file": str(self.image)}])
        self.assertFalse(self.api.objects)


if __name__ == "__main__":
    unittest.main()
