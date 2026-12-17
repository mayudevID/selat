#!/usr/bin/env python3
"""Isolated local payment handler integration; provider calls are mocked in Deno."""
from __future__ import annotations

import json
import os
import subprocess
from datetime import datetime, timedelta, timezone
from urllib.parse import urlsplit
from booking_test_support import Harness


def main():
    h = Harness()
    ids = []
    try:
        _, a = h.create_user("payment-owner")
        _, b = h.create_user("payment-other")
        inventory = h.create_inventory(units=1)
        for i in range(5):
            pickup = datetime.now(timezone.utc) + timedelta(days=20 + i * 2)
            result = h.create_request(a, inventory, pickup.isoformat(),
                (pickup + timedelta(days=1)).isoformat(), f"payment-fixture-{i}", inventory.daily_rate)
            h.check(result.get("ok") is True, "create isolated booking for payment contract")
            ids.append(result["booking"]["booking_id"])
        env = {**os.environ, "SELAT_PAYMENT_CONTRACT_TEST": "1",
               "SUPABASE_URL": h.url, "SUPABASE_ANON_KEY": h.anon_key,
               "SUPABASE_SERVICE_ROLE_KEY": h.service_key,
               "SELAT_PAYMENT_TOKEN_A": a.bearer, "SELAT_PAYMENT_TOKEN_B": b.bearer,
               "SELAT_PAYMENT_BOOKINGS": json.dumps(ids),
               "SELAT_PAYMENT_CAR": inventory.car_id,
               "SELAT_PAYMENT_LOCATION": inventory.location_id}
        host = urlsplit(h.url).netloc
        subprocess.run(["deno", "test", "--allow-env", "--allow-net=" + host,
            "supabase/functions/_shared/payment_integration_test.ts"], env=env, check=True, timeout=180)
        print("PASS isolated real database payment handler contract (provider mocked)")
        return 0
    finally:
        try:
            if ids:
                h.require_http(h.admin.rest("DELETE", "payments", {"booking_id": "in.(" + ",".join(ids) + ")"}),
                    "delete only isolated fixture payments before booking cleanup")
        finally:
            h.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())
