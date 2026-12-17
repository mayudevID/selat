#!/usr/bin/env python3
"""Prove the installed cron job executes against a disposable local Supabase DB."""
from __future__ import annotations

import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from threading import Barrier

from booking_test_support import Harness

JOB = "selat-expire-pending-bookings"
CONTAINER = "supabase_db_selat-local"


def sql(statement: str) -> str:
    # The harness must already have verified disposable local-only configuration.
    # Fixed local container; never connect to an external database or print keys.
    return subprocess.run(
        ["docker", "exec", CONTAINER, "psql", "-U", "postgres", "-d", "postgres",
         "-v", "ON_ERROR_STOP=1", "-At", "-c", statement],
        check=True, capture_output=True, text=True, timeout=20,
    ).stdout.strip()


def set_active(active: bool) -> None:
    sql("select cron.alter_job(job_id := jobid, active := "
        + ("true" if active else "false")
        + f") from cron.job where jobname = '{JOB}'")
    assert sql(f"select active from cron.job where jobname = '{JOB}'") == ("t" if active else "f")


def snapshot(harness, api, *ids):
    return harness.rpc_data(api, "get_booking_lifecycle", {"p_booking_ids": list(ids)},
                            "owner lifecycle snapshot")


def create(harness, api, inventory, pickup, key):
    result = harness.create_request(api, inventory, pickup.isoformat(),
                                    (pickup + timedelta(days=1)).isoformat(), key, inventory.daily_rate)
    harness.check(result.get("ok") is True, f"create isolated {key} fixture")
    return result["booking"]


def main() -> int:
    harness = Harness()
    # Refuse to operate outside the CI fixture window. Existing suites need the
    # worker paused to test their explicit expiry and inline allocation semantics.
    if sql(f"select active from cron.job where jobname = '{JOB}'") != "f":
        raise RuntimeError("Pause only the named booking job on the disposable stack before this test.")
    try:
        owner_id, owner = harness.create_user("scheduled-owner")
        other_id, other = harness.create_user("scheduled-other")
        inventory = harness.create_inventory(units=1)
        pickup = datetime.now(timezone.utc).replace(microsecond=0) + timedelta(days=20)
        due = create(harness, owner, inventory, pickup, "cron-due")
        future = create(harness, owner, inventory, pickup + timedelta(days=2), "cron-future")
        confirmed = create(harness, owner, inventory, pickup + timedelta(days=4), "cron-confirmed")
        harness.expire_fixture(due, owner_id)
        changed = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{confirmed['booking_id']}"},
                                     {"status": "confirmed", "confirmed_at": datetime.now(timezone.utc).isoformat()})
        harness.require_http(changed, "confirm isolated lifecycle fixture")
        # A confirmed row may retain a historical hold deadline; the worker
        # must ignore it even when the deadline is due.
        created = datetime.fromisoformat(confirmed["created_at"].replace("Z", "+00:00"))
        changed = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{confirmed['booking_id']}"},
                                     {"expires_at": (created + timedelta(microseconds=1)).isoformat()})
        harness.require_http(changed, "set historical confirmed hold deadline")

        ids = [row["booking_id"] for row in (due, future, confirmed)]
        initial = snapshot(harness, owner, *ids)
        initial_rows = {row["booking_id"]: row for row in initial["bookings"]}
        harness.check(set(initial_rows) == set(ids), "snapshot returns every requested owned booking")
        harness.check(initial_rows[ids[0]]["status"] == "pending_payment",
                      "due hold still reports persisted pending status before scheduler")
        evaluated = datetime.fromisoformat(initial["evaluated_at"].replace("Z", "+00:00"))
        deadline = datetime.fromisoformat(initial_rows[ids[0]]["expires_at"].replace("Z", "+00:00"))
        harness.check(evaluated >= deadline, "server clock reports due hold without fabricating expiry")
        harness.check(snapshot(harness, other, *ids)["bookings"] == [],
                      "another authenticated user cannot see lifecycle metadata")
        rejected = harness.anon.rpc("get_booking_lifecycle", {"p_booking_ids": ids})
        harness.check(rejected.status in (401, 403, 404), "anonymous lifecycle access is denied")
        invalid = owner.rpc("get_booking_lifecycle", {"p_booking_ids": []})
        harness.check(invalid.status >= 400 and invalid.error_code() == "INVALID_LIFECYCLE_REQUEST",
                      "invalid lifecycle batch returns a stable typed error")

        # Prepare a separate live fixture for the later worker/cancellation race.
        race = create(harness, other, inventory, pickup + timedelta(days=6), "cron-race")
        run_before = int(sql(f"select coalesce(max(r.runid),0) from cron.job_run_details r join cron.job j using(jobid) where j.jobname = '{JOB}'"))
        set_active(True)
        stop_at = time.monotonic() + 100
        expired = False
        successful_run = False
        while time.monotonic() < stop_at:
            observed = snapshot(harness, owner, *ids)
            rows = {row["booking_id"]: row for row in observed["bookings"]}
            expired = rows[ids[0]]["status"] == "expired"
            successful_run = sql(f"select exists(select 1 from cron.job_run_details r join cron.job j using(jobid) where j.jobname = '{JOB}' and r.runid > {run_before} and r.status = 'succeeded')") == "t"
            if expired and successful_run:
                break
            time.sleep(2)
        harness.check(expired and successful_run,
                      "actual pg_cron run expires due reservation without an explicit worker or create call")
        harness.check(rows[ids[1]]["status"] == "pending_payment" and rows[ids[2]]["status"] == "confirmed",
                      "scheduled worker preserves live pending and confirmed bookings")
        history = harness.rpc_data(owner, "get_my_bookings", {"p_limit": 20, "p_offset": 0}, "owner history after cron")
        harness.check(any(row["booking_id"] == ids[0] and row["status"] == "expired" for row in history),
                      "owner history reflects scheduled expiration")
        create(harness, other, inventory, pickup, "cron-reallocated")
        harness.check(snapshot(harness, owner, ids[0])["bookings"][0]["status"] == "expired",
                      "reallocation leaves original terminal booking unchanged")

        # Isolate manual worker vs cancellation from subsequent scheduled ticks.
        set_active(False)
        harness.expire_fixture(race, other_id)
        barrier = Barrier(2)

        def worker():
            barrier.wait(timeout=15)
            return harness.admin.rpc("expire_pending_bookings", {"p_batch_size": 500})

        def cancel():
            barrier.wait(timeout=15)
            return other.rpc("cancel_booking", {"p_booking_id": race["booking_id"]})

        with ThreadPoolExecutor(max_workers=2) as pool:
            a, b = pool.submit(worker), pool.submit(cancel)
            worker_result, cancel_result = a.result(timeout=35), b.result(timeout=35)
        harness.require_http(worker_result, "concurrent trusted worker")
        harness.require_http(cancel_result, "concurrent owner cancellation envelope")
        harness.check(worker_result.json() in (0, 1), "worker race affects at most the isolated due row")
        harness.check(cancel_result.json().get("code") == "BOOKING_EXPIRED",
                      "due cancellation cannot turn expired reservation into cancelled")
        harness.check(snapshot(harness, other, race["booking_id"])["bookings"][0]["status"] == "expired",
                      "concurrent expiry/cancel reaches one terminal status")
        print(f"PASS scheduled booking lifecycle assertions: {harness.assertions}")
        return 0
    finally:
        try:
            harness.cleanup()
        finally:
            set_active(True)


if __name__ == "__main__":
    raise SystemExit(main())
