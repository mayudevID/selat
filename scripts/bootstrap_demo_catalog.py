#!/usr/bin/env python3
"""Prepare real licensed JPEGs; optionally publish them to Local Supabase."""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image, ImageOps
from seed_catalog_images import Api, local_url, MAX_BYTES

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ROOT / "supabase/catalog/demo_photos.json"
OUTPUT = ROOT / "supabase/catalog/photos"
MAX_DOWNLOAD = 16 * 1024 * 1024
Image.MAX_IMAGE_PIXELS = 40_000_000


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError("Unexpected source redirect")


def download(entry):
    url = urllib.parse.urlsplit(entry["source_url"])
    if url.scheme != "https" or url.netloc != "upload.wikimedia.org" or not url.path.startswith("/wikipedia/commons/"):
        raise ValueError("Unexpected photo source")
    request = urllib.request.Request(entry["source_url"], headers={
        "User-Agent": "SelatDemoCatalog/1.0 (https://github.com/mayudevID/selat; local development)"
    })
    with urllib.request.build_opener(NoRedirect()).open(request, timeout=45) as response:
        if response.headers.get_content_type() != "image/jpeg":
            raise ValueError("Expected JPEG")
        original = response.read(MAX_DOWNLOAD + 1)
    if len(original) > MAX_DOWNLOAD or hashlib.sha1(original).hexdigest() != entry["source_sha1"]:
        raise ValueError("Source bytes do not match pinned Wikimedia SHA-1")
    return original


def prepare_photo(original):
    with Image.open(io.BytesIO(original)) as image:
        if image.format != "JPEG":
            raise ValueError("Source is not JPEG")
        photo = ImageOps.exif_transpose(image).convert("RGB")
        photo.thumbnail((1600, 1200), Image.Resampling.LANCZOS)
        buffer = io.BytesIO()
        # Preserve whole image; no crop, no padding, remove camera/GPS metadata.
        photo.save(buffer, "JPEG", quality=88, optimize=True, progressive=False)
    result = buffer.getvalue()
    if not result.startswith(b"\xff\xd8\xff") or len(result) > MAX_BYTES:
        raise ValueError("Prepared image exceeds Storage constraints")
    return result


def verify_photo(path):
    with Image.open(path) as image:
        if image.format != "JPEG" or not (0 < image.width <= 1600 and 0 < image.height <= 1200):
            raise ValueError(f"Invalid JPEG dimensions: {path.name}")
        image.verify()
    if path.stat().st_size > MAX_BYTES:
        raise ValueError(f"Image exceeds 5 MiB: {path.name}")


def prepare(entries):
    OUTPUT.mkdir(parents=True, exist_ok=True)
    # Retain existing verified outputs to preserve content-addressed object IDs.
    lock_path = OUTPUT / "checksums.json"
    lock = json.loads(lock_path.read_text()) if lock_path.exists() else {}
    manifest = []
    for entry in entries:
        path = OUTPUT / entry["file"]
        old = lock.get(entry["file"])
        if not path.exists() or not old or old.get("source_sha1") != entry["source_sha1"] or old.get("sha256") != hashlib.sha256(path.read_bytes()).hexdigest():
            data = prepare_photo(download(entry))
            with tempfile.NamedTemporaryFile(dir=OUTPUT, delete=False) as temp:
                temp.write(data)
                temp_path = Path(temp.name)
            try:
                verify_photo(temp_path)
                temp_path.replace(path)
            finally:
                temp_path.unlink(missing_ok=True)
            lock[entry["file"]] = {"source_sha1": entry["source_sha1"], "sha256": hashlib.sha256(data).hexdigest()}
            lock_path.write_text(json.dumps(lock, indent=2) + "\n")
        verify_photo(path)
        manifest.append({"car_id": entry["car_id"], "file": str(path), "primary": True, "sort_order": 0})
        print(f"Ready: {path.name} ({path.stat().st_size} bytes)")
    (OUTPUT / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    credits = ["# Demo catalogue photo credits", "", "All are model reference images, not photos of the actual rental units. Changes: resized to fit 1600 x 1200, JPEG re-encoding and EXIF removal; no cropping.", ""]
    for entry in entries:
        credits.append(f"- {entry['file']}: [{entry['author']}]({entry['source_page']}), [{entry['license']}]({entry['license_url']}).")
    (OUTPUT / "CREDITS.md").write_text("\n".join(credits) + "\n")
    return manifest


def publish(entries):
    endpoint = os.environ.get("SUPABASE_URL", "").rstrip("/")
    key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "")
    parsed = urllib.parse.urlsplit(endpoint)
    if not local_url(endpoint) or parsed.port != 54321 or parsed.path or parsed.query or parsed.fragment or parsed.username or parsed.password or not key:
        raise SystemExit("Expected Local Supabase at http://localhost:54321 and a local admin key.")
    # Reuse existing content-addressed upload + publication safeguards.
    api = Api(endpoint, key)
    for entry in entries:
        query = urllib.parse.urlencode({"select": "id,slug,description", "id": f"eq.{entry['car_id']}", "slug": f"eq.{entry['slug']}", "is_active": "eq.true"})
        status, body = api.request("GET", "/rest/v1/cars?" + query)
        if status != 200 or len(json.loads(body)) != 1:
            raise SystemExit(f"Missing expected seeded model: {entry['slug']}")
    subprocess.run([sys.executable, str(ROOT / "scripts/seed_catalog_images.py"), str(OUTPUT / "manifest.json")], cwd=ROOT, check=True)
    for entry in entries:
        # Do not overwrite user-edited descriptions, prices, inventory or other data.
        query = urllib.parse.urlencode({"id": f"eq.{entry['car_id']}", "slug": f"eq.{entry['slug']}", "description": f"eq.Fixture katalog {entry['name']}."})
        status, _ = api.request("PATCH", "/rest/v1/cars?" + query, json.dumps({"description": entry["description"]}).encode())
        if not 200 <= status < 300:
            raise SystemExit(f"Description update failed: {entry['slug']}")
        query = urllib.parse.urlencode({"select": "storage_path", "car_id": f"eq.{entry['car_id']}", "is_primary": "eq.true", "is_published": "eq.true"})
        status, body = api.request("GET", "/rest/v1/car_images?" + query)
        rows = json.loads(body)
        if status != 200 or len(rows) != 1:
            raise SystemExit(f"Primary metadata missing: {entry['slug']}")
        path = urllib.parse.quote(rows[0]["storage_path"], safe="/")
        # Public download must not require the administrative credential.
        with urllib.request.build_opener(NoRedirect()).open(endpoint + "/storage/v1/object/public/car-images/" + path, timeout=30) as response:
            remote = response.read(MAX_BYTES + 1)
        local = (OUTPUT / entry["file"]).read_bytes()
        if remote != local:
            raise SystemExit(f"Public Storage bytes mismatch: {entry['slug']}")
        print(f"PASS published JPEG + metadata: {entry['slug']}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publish", action="store_true", help="Upload to local Storage and update fixture descriptions")
    args = parser.parse_args()
    entries = json.loads(SOURCES.read_text())
    if len(entries) != 7 or len({e["car_id"] for e in entries}) != 7 or len({e["file"] for e in entries}) != 7:
        raise SystemExit("Expected seven distinct models")
    prepare(entries)
    if args.publish:
        publish(entries)


if __name__ == "__main__":
    main()
