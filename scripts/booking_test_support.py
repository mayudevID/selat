#!/usr/bin/env python3
"""Shared isolated Local Supabase helpers for Phase 6A booking API tests."""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta
from urllib.parse import urlsplit


@dataclass
class Response:
    status: int
    body: bytes

    def json(self):
        return json.loads(self.body) if self.body else None

    def error_code(self) -> str | None:
        try:
            payload = self.json()
        except (ValueError, TypeError):
            return None
        if not isinstance(payload, dict):
            return None
        message = payload.get("message")
        if isinstance(message, str) and message.isupper() and "_" in message:
            return message
        return payload.get("code")


class Api:
    def __init__(self, base_url: str, key: str, bearer: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.key = key
        self.bearer = bearer or key

    def request(self, method: str, route: str, body=None) -> Response:
        encoded = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {
            "apikey": self.key,
            "Authorization": f"Bearer {self.bearer}",
            "Accept": "application/json",
        }
        if encoded is not None:
            headers["Content-Type"] = "application/json"
            headers["Prefer"] = "return=representation"
        req = urllib.request.Request(
            f"{self.base_url}{route}", data=encoded, headers=headers, method=method
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as response:
                return Response(response.status, response.read())
        except urllib.error.HTTPError as error:
            return Response(error.code, error.read())

    def rpc(self, name: str, payload: dict) -> Response:
        return self.request("POST", f"/rest/v1/rpc/{name}", payload)

    def rest(self, method: str, table: str, params: dict | None = None, body=None) -> Response:
        query = urllib.parse.urlencode(params or {}, doseq=True)
        route = f"/rest/v1/{table}" + (f"?{query}" if query else "")
        return self.request(method, route, body)


@dataclass
class Inventory:
    manufacturer_id: str
    location_id: str
    car_id: str
    unit_ids: list[str]
    daily_rate: int


class Harness:
    def __init__(self):
        if os.environ.get("SELAT_DISPOSABLE_SUPABASE") != "1":
            raise RuntimeError("Set SELAT_DISPOSABLE_SUPABASE=1 only for an isolated disposable stack.")
        self.url = os.environ.get("SUPABASE_URL", "").rstrip("/")
        self.anon_key = os.environ.get("SUPABASE_ANON_KEY") or os.environ.get("ANON_KEY") or os.environ.get("PUBLISHABLE_KEY", "")
        self.service_key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY") or os.environ.get("SERVICE_ROLE_KEY", "")
        parsed = urlsplit(self.url)
        if parsed.scheme != "http" or parsed.hostname not in {"127.0.0.1", "localhost", "::1"}:
            raise RuntimeError("Booking API tests refuse any non-local Supabase endpoint.")
        if not self.anon_key or not self.service_key:
            raise RuntimeError("Local Supabase anonymous and service-role keys are required.")
        self.anon = Api(self.url, self.anon_key)
        self.admin = Api(self.url, self.service_key, self.service_key)
        self.users: list[tuple[str, Api]] = []
        self.inventories: list[Inventory] = []
        self.assertions = 0

    def check(self, condition: bool, description: str):
        if not condition:
            raise AssertionError(description)
        self.assertions += 1
        print(f"PASS {description}")

    @staticmethod
    def require_http(response: Response, description: str):
        if not 200 <= response.status < 300:
            code = response.error_code()
            suffix = f" ({code})" if code else ""
            raise AssertionError(f"{description}: HTTP {response.status}{suffix}")

    def create_user(self, label: str) -> tuple[str, Api]:
        email = f"booking-{label}-{uuid.uuid4().hex}@example.test"
        password = uuid.uuid4().hex + "A!"
        created = self.admin.request("POST", "/auth/v1/admin/users", {
            "email": email, "password": password, "email_confirm": True,
        })
        self.require_http(created, f"create isolated {label} Auth identity")
        user_id = created.json()["id"]
        self.users.append((user_id, self.admin))
        login = self.anon.request("POST", "/auth/v1/token?grant_type=password", {
            "email": email, "password": password,
        })
        self.require_http(login, f"authenticate isolated {label} identity")
        token = login.json()["access_token"]
        api = Api(self.url, self.anon_key, token)
        profile = api.rest("GET", "profiles", {"select": "id", "id": f"eq.{user_id}"})
        self.require_http(profile, f"{label} Auth identity has a generated profile")
        self.check(profile.json() == [{"id": user_id}], f"{label} profile belongs to its authenticated JWT")
        self.users[-1] = (user_id, api)
        return user_id, api

    def create_inventory(self, *, units: int = 1, daily_rate: int = 450_000) -> Inventory:
        suffix = uuid.uuid4().hex
        manufacturer_id, location_id, car_id = (str(uuid.uuid4()) for _ in range(3))
        unit_ids = [str(uuid.uuid4()) for _ in range(units)]
        inventory = Inventory(manufacturer_id, location_id, car_id, unit_ids, daily_rate)
        self.inventories.append(inventory)
        fixtures = [
            ("manufacturers", {"id": manufacturer_id, "name": f"Booking test {suffix}",
                               "slug": f"booking-test-{suffix}", "is_active": True}),
            ("rental_locations", {"id": location_id, "name": f"Booking location {suffix}",
                                  "address": "1 Test Street", "city": "Jakarta", "province": "DKI Jakarta",
                                  "latitude": -6.2, "longitude": 106.8, "timezone": "Asia/Jakarta",
                                  "is_active": True}),
            ("cars", {"id": car_id, "manufacturer_id": manufacturer_id, "name": "Test MPV",
                      "slug": f"booking-test-car-{suffix}", "vehicle_type": "mpv",
                      "production_year": 2024, "transmission": "automatic", "fuel_type": "gasoline",
                      "seating_capacity": 7, "daily_rate": daily_rate, "is_active": True}),
        ]
        for table, payload in fixtures:
            response = self.admin.rest("POST", table, body=payload)
            self.require_http(response, f"create isolated {table} fixture")
        for index, unit_id in enumerate(unit_ids):
            response = self.admin.rest("POST", "car_units", body={
                "id": unit_id, "car_id": car_id, "rental_location_id": location_id,
                "unit_code": f"TEST-{suffix[:8]}-{index}", "operational_status": "active",
            })
            self.require_http(response, "create isolated physical unit")
        return inventory

    def rpc_data(self, api: Api, name: str, payload: dict, description: str):
        response = api.rpc(name, payload)
        self.require_http(response, description)
        return response.json()

    @staticmethod
    def quote_payload(inventory: Inventory, pickup: str, returned: str) -> dict:
        return {
            "p_car_id": inventory.car_id,
            "p_rental_location_id": inventory.location_id,
            "p_pickup_at": pickup,
            "p_return_at": returned,
        }

    def create_request(self, api: Api, inventory: Inventory, pickup: str, returned: str,
                       key: str, expected_amount: int | None = None) -> dict:
        payload = self.quote_payload(inventory, pickup, returned)
        payload.update({"p_idempotency_key": key, "p_expected_total_amount": expected_amount})
        return self.rpc_data(api, "create_booking", payload, "create_booking RPC response")

    @staticmethod
    def one_row(value, label: str):
        if not isinstance(value, list) or len(value) != 1:
            raise AssertionError(f"{label} expected one row, got {value!r}")
        return value[0]

    def expire_fixture(self, booking: dict, owner_id: str) -> None:
        """Shorten only a test-owned pending hold, preserving its immutable creation time."""
        if owner_id not in {user_id for user_id, _ in self.users}:
            raise AssertionError("Expiration fixture owner was not created by this harness")
        created_at = datetime.fromisoformat(booking["created_at"].replace("Z", "+00:00"))
        expires_at = created_at + timedelta(microseconds=1)
        result = self.admin.rest("PATCH", "bookings", {
            "id": f"eq.{booking['booking_id']}",
            "user_id": f"eq.{owner_id}",
            "status": "eq.pending_payment",
            "select": "id,created_at,expires_at,status",
        }, {"expires_at": expires_at.isoformat(timespec="microseconds")})
        self.require_http(result, "shorten only the isolated pending expiration fixture")
        row = self.one_row(result.json(), "expiration fixture update")
        stored_creation = datetime.fromisoformat(row["created_at"].replace("Z", "+00:00"))
        stored_expiry = datetime.fromisoformat(row["expires_at"].replace("Z", "+00:00"))
        self.check(row["id"] == booking["booking_id"] and row["status"] == "pending_payment"
                   and stored_creation == created_at and stored_expiry == expires_at
                   and stored_expiry > stored_creation,
                   "expiration fixture preserves creation time and a valid positive hold")

    def cleanup(self):
        # Every filter is scoped to identifiers created by this test run.
        errors = []
        user_ids = [user_id for user_id, _ in self.users]
        car_ids = [inventory.car_id for inventory in self.inventories]
        location_ids = [inventory.location_id for inventory in self.inventories]
        for user_id in user_ids:
            result = self.admin.rest("DELETE", "bookings", {"user_id": f"eq.{user_id}"})
            if result.status not in (200, 204):
                errors.append(f"booking cleanup HTTP {result.status}")
        for inventory in self.inventories:
            result = self.admin.rest("DELETE", "car_units", {"car_id": f"eq.{inventory.car_id}"})
            if result.status not in (200, 204):
                errors.append(f"unit cleanup HTTP {result.status}")
        for car_id in car_ids:
            result = self.admin.rest("DELETE", "car_images", {"car_id": f"eq.{car_id}"})
            if result.status not in (200, 204):
                errors.append(f"image metadata cleanup HTTP {result.status}")
            result = self.admin.rest("DELETE", "cars", {"id": f"eq.{car_id}"})
            if result.status not in (200, 204):
                errors.append(f"car cleanup HTTP {result.status}")
        for inventory in self.inventories:
            result = self.admin.rest("DELETE", "manufacturers", {"id": f"eq.{inventory.manufacturer_id}"})
            if result.status not in (200, 204):
                errors.append(f"manufacturer cleanup HTTP {result.status}")
        for location_id in location_ids:
            result = self.admin.rest("DELETE", "rental_locations", {"id": f"eq.{location_id}"})
            if result.status not in (200, 204):
                errors.append(f"location cleanup HTTP {result.status}")
        for user_id, _ in self.users:
            profile = self.admin.rest("DELETE", "profiles", {"id": f"eq.{user_id}"})
            if profile.status not in (200, 204):
                errors.append(f"profile cleanup HTTP {profile.status}")
            removed = self.admin.request("DELETE", f"/auth/v1/admin/users/{user_id}")
            if removed.status not in (200, 204):
                errors.append(f"Auth fixture cleanup HTTP {removed.status}")
        if errors:
            message = "Fixture cleanup failed: " + "; ".join(errors)
            if sys.exc_info()[0] is not None:
                print(f"WARNING {message}", file=sys.stderr)
            else:
                raise RuntimeError(message)

