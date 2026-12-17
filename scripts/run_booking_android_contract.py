#!/usr/bin/env python3
"""Run the production Kotlin booking HTTP contract on disposable Supabase."""
from __future__ import annotations

import os
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path
from booking_test_support import Harness


def main() -> int:
    harness = Harness()
    try:
        owner, owner_api = harness.create_user("android-contract-a")
        other, other_api = harness.create_user("android-contract-b")
        inventory = harness.create_inventory(units=1)
        # The JVM receives customer credentials only, not administrative keys.
        env = {key: value for key, value in os.environ.items()
               if not any(fragment in key.upper() for fragment in ("SERVICE_ROLE", "SECRET_KEY", "DB_URL", "DB_PASSWORD"))}
        env.update({
            "SELAT_BOOKING_CONTRACT_TEST": "1",
            "SELAT_CONTRACT_URL": harness.url,
            "SELAT_CONTRACT_KEY": harness.anon_key,
            "SELAT_CONTRACT_OWNER_A": owner,
            "SELAT_CONTRACT_OWNER_B": other,
            "SELAT_CONTRACT_TOKEN_A": owner_api.bearer,
            "SELAT_CONTRACT_TOKEN_B": other_api.bearer,
            "SELAT_CONTRACT_CAR": inventory.car_id,
            "SELAT_CONTRACT_LOCATION": inventory.location_id,
        })
        suite = "com.ppm.selat.core.data.SupabaseBookingHttpIntegrationTest"
        subprocess.run(["./gradlew", "--no-daemon", ":core:testDebugUnitTest", "--tests", suite],
                       env=env, check=True, timeout=480)
        result = Path("core/build/test-results/testDebugUnitTest") / f"TEST-{suite}.xml"
        root = ET.parse(result).getroot()
        if any(int(root.attrib.get(key, 0)) for key in ("failures", "errors", "skipped")) or int(root.attrib.get("tests", 0)) != 1:
            raise AssertionError("Expected exactly one executed, successful real booking HTTP test.")
        print("PASS actual Kotlin booking HTTP integration: 1 executed test, no skips")
        return 0
    finally:
        harness.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())
