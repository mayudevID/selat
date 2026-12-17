#!/usr/bin/env python3
"""Offline regression checks for demo photo preparation."""
import hashlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from PIL import Image
import bootstrap_demo_catalog as bootstrap


def sample_jpeg():
    image = Image.new("RGB", (2400, 1200), (220, 230, 240))
    for x, color in ((0, (255, 0, 0)), (2350, (0, 0, 255))):
        image.paste(color, (x, 0, x + 50, 1200))
    buffer = io.BytesIO()
    image.save(buffer, "JPEG")
    return buffer.getvalue()


class DemoCatalogTest(unittest.TestCase):
    def test_seed_manifest(self):
        entries = json.loads(bootstrap.SOURCES.read_text())
        self.assertEqual(7, len(entries))
        self.assertEqual(7, len({entry["car_id"] for entry in entries}))
        seed = (bootstrap.ROOT / "supabase/seed.sql").read_text()
        for entry in entries:
            self.assertIn("'" + entry["car_id"] + "'", seed)
            self.assertIn("'" + entry["description"] + "'", seed)
            self.assertEqual(entry["slug"] + ".jpg", entry["file"])
            self.assertRegex(entry["source_sha1"], r"^[a-f0-9]{40}$")
            self.assertTrue(entry["source_url"].startswith("https://upload.wikimedia.org/wikipedia/commons/"))
            self.assertTrue(entry["source_page"].startswith("https://commons.wikimedia.org/wiki/File:"))
            self.assertIn(entry["license"], {"CC BY-SA 4.0", "CC0 1.0"})

    def test_preserves_full_photo_and_ratio(self):
        data = bootstrap.prepare_photo(sample_jpeg())
        with Image.open(io.BytesIO(data)) as result:
            self.assertEqual("JPEG", result.format)
            self.assertEqual((1600, 800), result.size)
            self.assertGreater(result.getpixel((10, 400))[0], 200)
            self.assertGreater(result.getpixel((1590, 400))[2], 200)
        self.assertLess(len(data), bootstrap.MAX_BYTES)

    def test_reuses_verified_files_and_repairs_corruption(self):
        entry = json.loads(bootstrap.SOURCES.read_text())[0]
        with tempfile.TemporaryDirectory() as tmp, patch.object(bootstrap, "OUTPUT", Path(tmp)), patch.object(bootstrap, "download", return_value=sample_jpeg()) as download:
            first = bootstrap.prepare([entry])
            target = Path(first[0]["file"])
            checksum = hashlib.sha256(target.read_bytes()).hexdigest()
            self.assertTrue(first[0]["primary"])
            self.assertEqual(0, first[0]["sort_order"])
            self.assertEqual(first, bootstrap.prepare([entry]))
            self.assertEqual(1, download.call_count)
            target.write_bytes(b"corrupt")
            bootstrap.prepare([entry])
            self.assertEqual(2, download.call_count)
            self.assertEqual(checksum, hashlib.sha256(target.read_bytes()).hexdigest())

    def test_rejects_non_jpeg(self):
        with self.assertRaises(Exception):
            bootstrap.prepare_photo(b"not a jpeg")


if __name__ == "__main__":
    unittest.main()
