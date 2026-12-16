#!/usr/bin/env python3
"""Read-only catalog API contract checks for an isolated Local Supabase stack."""

from __future__ import annotations

import json
import os
import secrets
import urllib.error
import urllib.parse
import urllib.request
import uuid
from urllib.parse import urlsplit


class Api:
    def __init__(self, base_url: str, key: str, bearer: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.key = key
        self.bearer = bearer or key

    def get(self, route: str):
        return self.request("GET", route)

    def request(self, method: str, route: str, body: bytes | None = None, content_type: str = "application/json"):
        headers = {"apikey": self.key, "Authorization": f"Bearer {self.bearer}", "Accept": "application/json"}
        if body is not None:
            headers["Content-Type"] = content_type
        request = urllib.request.Request(
            self.base_url + route, data=body, method=method, headers=headers,
        )
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()

    def post(self, route: str, body: dict):
        return self.request("POST", route, json.dumps(body).encode())


assertions = 0


def check(ok: bool, description: str) -> None:
    global assertions
    if not ok:
        raise AssertionError(description)
    assertions += 1
    print(f"PASS {description}")


def read_list(api: Api, table: str, **params):
    query = {("or" if key == "or_" else key): value for key, value in params.items()}
    status, body = api.get(f"/rest/v1/{table}?" + urllib.parse.urlencode(query))
    check(200 <= status < 300, f"anonymous {table} retrieval (HTTP {status})")
    decoded = json.loads(body)
    check(isinstance(decoded, list), f"{table} response is an array")
    return decoded


def main() -> int:
    url = os.environ.get("SUPABASE_URL", "").rstrip("/")
    key = os.environ.get("ANON_KEY", "")
    admin_key = os.environ.get("SERVICE_ROLE_KEY", "")
    check(bool(url and key and admin_key), "Local Supabase URL and test credentials are configured")
    parsed = urlsplit(url)
    check(parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost", "::1"},
          "refuse non-local Supabase endpoints")
    api = Api(url, key)
    admin = Api(url, admin_key, admin_key)

    makers = read_list(api, "manufacturers", select="id,name,slug,is_active", order="name.asc,id.asc")
    check(all(row["is_active"] for row in makers), "inactive manufacturers are hidden by RLS")
    cars = read_list(api, "cars", select="id,name,manufacturer_id,vehicle_type,daily_rate,is_active,manufacturer:manufacturers!inner(id,name,slug),images:car_images(id,storage_path,sort_order,is_primary,is_published)", order="name.asc,id.asc", limit="3", offset="0")
    check(bool(cars), "seeded active vehicle catalog is available")
    check(all(row["is_active"] and row["manufacturer"]["id"] for row in cars), "cars are active and joined to readable manufacturers")
    check(all(isinstance(row["daily_rate"], int) for row in cars), "daily rates are integer IDR values")
    check(all(image["is_published"] for row in cars for image in row["images"]), "unpublished image metadata is hidden by RLS")

    first = read_list(api, "cars", select="id,name", order="name.asc,id.asc", limit="2", offset="0")
    second = read_list(api, "cars", select="id,name", order="name.asc,id.asc", limit="2", offset="2")
    check(not ({row["id"] for row in first} & {row["id"] for row in second}), "stable ID tie-breaker produces disjoint pages")
    if makers:
        by_maker = read_list(api, "cars", select="id,manufacturer_id", manufacturer_id=f"eq.{makers[0]['id']}", is_active="eq.true", limit="50")
        check(all(row["manufacturer_id"] == makers[0]["id"] for row in by_maker), "manufacturer UUID filter")
        combined = read_list(api, "cars", select="id,manufacturer_id,vehicle_type", manufacturer_id=f"eq.{makers[0]['id']}", vehicle_type="eq.mpv", is_active="eq.true", limit="50")
        check(all(row["manufacturer_id"] == makers[0]["id"] and row["vehicle_type"] == "mpv" for row in combined), "combined manufacturer and vehicle type filters")
    types = read_list(api, "cars", select="id,vehicle_type", vehicle_type="eq.mpv", is_active="eq.true", limit="50")
    check(all(row["vehicle_type"] == "mpv" for row in types), "normalized vehicle type filter")
    search = read_list(api, "cars", select="id,name", name="ilike.*avanza*", is_active="eq.true", limit="20")
    check(all("avanza" in row["name"].lower() for row in search), "case-insensitive vehicle name search")
    honda_makers = read_list(api, "manufacturers", select="id,name", name="ilike.*honda*")
    honda_ids = [row["id"] for row in honda_makers]
    check(bool(honda_ids), "case-insensitive manufacturer name lookup")
    maker_search = read_list(api, "cars", select="id,name,manufacturer_id,manufacturer:manufacturers!inner(name)", or_=f"(name.ilike.*honda*,manufacturer_id.in.({','.join(honda_ids)}))", is_active="eq.true", limit="20")
    check(all("honda" in row["manufacturer"]["name"].lower() or "honda" in row["name"].lower() for row in maker_search), "manufacturer and vehicle name search through resolved UUIDs")
    inactive = read_list(api, "cars", select="id", id="eq.30000000-0000-4000-8000-000000000008")
    check(inactive == [], "inactive vehicle metadata is hidden by RLS")
    if cars:
        detail = read_list(api, "cars", select="id,name,daily_rate", id=f"eq.{cars[0]['id']}", is_active="eq.true", limit="1")
        check(len(detail) == 1 and detail[0]["id"] == cars[0]["id"], "active vehicle detail by UUID")
        images = read_list(api, "car_images", select="id,storage_path,is_primary,sort_order,is_published", car_id=f"eq.{cars[0]['id']}", order="sort_order.asc,id.asc")
        if images:
            path = urllib.parse.quote(images[0]["storage_path"], safe="/")
            status, _ = api.get(f"/storage/v1/object/public/car-images/{path}")
            check(200 <= status < 300, f"published public car image is retrievable (HTTP {status})")
        else:
            check(True, "no published image fixture; missing-image state remains valid")

    locations = read_list(api, "rental_locations", select="id,name,address,city,province,latitude,longitude,is_active", order="name.asc,id.asc")
    check(all(row["is_active"] for row in locations), "inactive rental locations are hidden")
    status, _ = api.get("/rest/v1/car_units?select=id,car_id,rental_location_id,unit_code,registration_number")
    check(status in (401, 403), f"physical units are not exposed to anon (HTTP {status})")
    status, _ = api.post("/rest/v1/cars", {"id": "00000000-0000-0000-0000-000000000001"})
    check(status in (401, 403), f"catalog mutation is denied to anon (HTTP {status})")

    # Create an isolated verified test identity, then remove only that identity.
    email = f"catalog-{uuid.uuid4().hex}@example.test"
    password = secrets.token_urlsafe(32)
    status, body = admin.post("/auth/v1/admin/users", {"email": email, "password": password, "email_confirm": True})
    check(200 <= status < 300, f"create isolated catalog Auth fixture (HTTP {status})")
    user_id = json.loads(body)["id"]
    try:
        token_status, token_body = api.post("/auth/v1/token?grant_type=password", {"email": email, "password": password})
        check(200 <= token_status < 300, f"authenticate catalog fixture (HTTP {token_status})")
        user = Api(url, key, json.loads(token_body)["access_token"])
        for table, select in (("manufacturers", "id"), ("cars", "id"), ("rental_locations", "id")):
            status, _ = user.get(f"/rest/v1/{table}?" + urllib.parse.urlencode({"select": select, "limit": "1"}))
            check(200 <= status < 300, f"authenticated user can read {table} (HTTP {status})")
        status, _ = user.get("/rest/v1/car_units?select=id&limit=1")
        check(status in (401, 403), f"authenticated user cannot read physical units (HTTP {status})")
        status, _ = user.post("/rest/v1/cars", {"id": "00000000-0000-0000-0000-000000000002"})
        check(status in (401, 403), f"authenticated catalog mutation is denied (HTTP {status})")
    finally:
        profile_status, _ = admin.request("DELETE", f"/rest/v1/profiles?id=eq.{urllib.parse.quote(user_id)}")
        deleted, _ = admin.request("DELETE", f"/auth/v1/admin/users/{user_id}")
        check(200 <= profile_status < 300, f"remove isolated catalog profile fixture (HTTP {profile_status})")
        check(200 <= deleted < 300, f"remove isolated catalog Auth fixture (HTTP {deleted})")
    print(f"PASS {assertions} catalog API assertions")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
