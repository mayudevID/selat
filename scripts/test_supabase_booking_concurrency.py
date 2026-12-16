#!/usr/bin/env python3
"""Concurrent booking allocation/idempotency tests using simultaneous HTTP requests."""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from threading import Barrier

from booking_test_support import Api, Harness, Inventory


def utc_text(value: datetime) -> str:
    return value.astimezone(timezone.utc).isoformat(timespec="microseconds")


def request_booking(api: Api, inventory: Inventory, pickup: str, returned: str, key: str,
                    barrier: Barrier | None = None) -> dict:
    if barrier is not None:
        barrier.wait(timeout=20)
    payload = {
        "p_car_id": inventory.car_id,
        "p_rental_location_id": inventory.location_id,
        "p_pickup_at": pickup,
        "p_return_at": returned,
        "p_idempotency_key": key,
        "p_expected_total_amount": inventory.daily_rate,
    }
    response = api.rpc("create_booking", payload)
    if not 200 <= response.status < 300:
        return {"ok": False, "code": response.error_code(), "http_status": response.status}
    value = response.json()
    return value if isinstance(value, dict) else {"ok": False, "code": "INVALID_RESPONSE"}


def retry_contention(api: Api, inventory: Inventory, pickup: str, returned: str, key: str,
                     result: dict) -> dict:
    for _ in range(3):
        if result.get("code") != "BOOKING_CONTENTION":
            return result
        result = request_booking(api, inventory, pickup, returned, key)
    return result


def concurrent_requests(items: list[tuple[Api, Inventory, str, str, str]]) -> list[dict]:
    barrier = Barrier(len(items))
    with ThreadPoolExecutor(max_workers=len(items)) as pool:
        futures = [
            pool.submit(request_booking, api, inventory, pickup, returned, key, barrier)
            for api, inventory, pickup, returned, key in items
        ]
        return [future.result(timeout=45) for future in futures]


def active_rows(harness: Harness, inventory: Inventory) -> list[dict]:
    unit_filter = "in.(" + ",".join(inventory.unit_ids) + ")"
    response = harness.admin.rest("GET", "bookings", {
        "select": "id,car_unit_id,user_id,status,pickup_at,return_at,idempotency_key",
        "car_unit_id": unit_filter,
        "status": "in.(pending_payment,confirmed,in_progress)",
    })
    harness.require_http(response, "inspect only isolated inventory bookings as trusted test setup")
    return response.json()


def check_single_unit_race(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=1)
    pickup, returned = utc_text(base), utc_text(base + timedelta(days=1))
    results = concurrent_requests([
        (users[0][1], inventory, pickup, returned, f"single-{round_index}-a"),
        (users[1][1], inventory, pickup, returned, f"single-{round_index}-b"),
    ])
    successes = [r for r in results if r.get("ok") is True]
    harness.check(len(successes) == 1, f"round {round_index}: one-unit overlapping race has exactly one initial winner")
    accepted_failure_codes = {"BOOKING_CONTENTION", "NO_AVAILABLE_UNIT", "AVAILABILITY_CHANGED"}
    harness.check(all(r.get("ok") is True or r.get("code") in accepted_failure_codes for r in results),
                  f"round {round_index}: one-unit loser receives only a typed retry/availability result")
    retried = [
        retry_contention(api, inventory, pickup, returned, key, result)
        for (api, _, _, _, key), result in zip([
            (users[0][1], inventory, pickup, returned, f"single-{round_index}-a"),
            (users[1][1], inventory, pickup, returned, f"single-{round_index}-b"),
        ], results)
    ]
    harness.check(sum(r.get("ok") is True for r in retried) == 1,
                  f"round {round_index}: bounded retry cannot create a second overlapping reservation")
    rows = active_rows(harness, inventory)
    harness.check(len(rows) == 1, f"round {round_index}: database contains one active booking for one unit")


def check_multiple_unit_race(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=2)
    pickup, returned = utc_text(base + timedelta(days=2)), utc_text(base + timedelta(days=3))
    items = [
        (users[0][1], inventory, pickup, returned, f"multi-{round_index}-a"),
        (users[1][1], inventory, pickup, returned, f"multi-{round_index}-b"),
    ]
    first = concurrent_requests(items)
    final = [
        retry_contention(item[0], inventory, pickup, returned, item[4], result)
        for item, result in zip(items, first)
    ]
    harness.check(all(r.get("ok") is True for r in final),
                  f"round {round_index}: two-unit race succeeds after bounded contention retry")
    rows = active_rows(harness, inventory)
    harness.check(len(rows) == 2 and len({r["car_unit_id"] for r in rows}) == 2,
                  f"round {round_index}: concurrent bookings allocate two distinct units")


def check_duplicate_idempotency(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=2)
    pickup, returned, key = utc_text(base + timedelta(days=4)), utc_text(base + timedelta(days=5)), f"same-{round_index}"
    items = [(users[0][1], inventory, pickup, returned, key) for _ in range(4)]
    first = concurrent_requests(items)
    final = [retry_contention(users[0][1], inventory, pickup, returned, key, result) for result in first]
    ids = {r.get("booking", {}).get("booking_id") for r in final if r.get("ok") is True}
    harness.check(len(ids) == 1 and all(r.get("ok") is True for r in final),
                  f"round {round_index}: concurrent identical requests resolve to one booking ID")
    rows = active_rows(harness, inventory)
    harness.check(len(rows) == 1, f"round {round_index}: duplicate idempotent requests allocate exactly one unit")


def check_conflicting_idempotency(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=2)
    first_period = (utc_text(base + timedelta(days=6)), utc_text(base + timedelta(days=7)))
    second_period = (utc_text(base + timedelta(days=7)), utc_text(base + timedelta(days=8)))
    key = f"conflict-{round_index}"
    items = [
        (users[0][1], inventory, *first_period, key),
        (users[0][1], inventory, *second_period, key),
    ]
    first = concurrent_requests(items)
    final = [
        retry_contention(item[0], inventory, item[2], item[3], item[4], result)
        for item, result in zip(items, first)
    ]
    harness.check(sum(r.get("ok") is True for r in final) == 1
                  and sum(r.get("code") == "IDEMPOTENCY_CONFLICT" for r in final) == 1,
                  f"round {round_index}: conflicting concurrent payloads have one winner and one conflict")
    rows = active_rows(harness, inventory)
    harness.check(len(rows) == 1, f"round {round_index}: conflicting key never creates a second booking")


def check_expired_reallocation(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=1)
    pickup, returned = utc_text(base + timedelta(days=9)), utc_text(base + timedelta(days=10))
    old = request_booking(users[0][1], inventory, pickup, returned, f"expired-old-{round_index}")
    harness.check(old.get("ok") is True, f"round {round_index}: create pending expiration fixture")
    created_at = datetime.fromisoformat(old["booking"]["created_at"].replace("Z", "+00:00"))
    expired_at = utc_text(created_at + timedelta(microseconds=1))
    patched = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{old['booking']['booking_id']}",
                                                       "user_id": f"eq.{users[0][0]}"},
                                 {"expires_at": expired_at})
    harness.require_http(patched, "expire only the isolated pending test booking")
    items = [
        (users[1][1], inventory, pickup, returned, f"expired-new-{round_index}-b"),
        (users[2][1], inventory, pickup, returned, f"expired-new-{round_index}-c"),
    ]
    first = concurrent_requests(items)
    final = [
        retry_contention(item[0], inventory, pickup, returned, item[4], result)
        for item, result in zip(items, first)
    ]
    harness.check(sum(r.get("ok") is True for r in final) == 1,
                  f"round {round_index}: expired reservation reallocation permits only one winner")
    harness.check(all(r.get("ok") is True or r.get("code") in {"BOOKING_CONTENTION", "NO_AVAILABLE_UNIT"}
                      for r in final),
                  f"round {round_index}: expiry race returns only typed retry/availability errors")
    owner_detail = harness.rpc_data(users[0][1], "get_booking_details",
                                    {"p_booking_id": old["booking"]["booking_id"]},
                                    "expired-reservation owner read")
    harness.check(owner_detail[0]["status"] == "expired",
                  f"round {round_index}: inline expiration transitions the old reservation")
    harness.check(len(active_rows(harness, inventory)) == 1,
                  f"round {round_index}: expiration race leaves one active overlapping reservation")


def check_cancellation_race(harness: Harness, users, round_index: int, base: datetime):
    inventory = harness.create_inventory(units=1)
    pickup, returned = utc_text(base + timedelta(days=12)), utc_text(base + timedelta(days=13))
    owner_booking = request_booking(users[0][1], inventory, pickup, returned, f"cancel-owner-{round_index}")
    harness.check(owner_booking.get("ok") is True, f"round {round_index}: create pending cancellation fixture")
    booking_id = owner_booking["booking"]["booking_id"]

    def cancel_after_barrier():
        barrier.wait(timeout=20)
        response = users[0][1].rpc("cancel_booking", {"p_booking_id": booking_id})
        return response.json() if 200 <= response.status < 300 else {
            "ok": False, "code": response.error_code(), "http_status": response.status,
        }

    barrier = Barrier(2)
    competitor_call = lambda: request_booking(
        users[1][1], inventory, pickup, returned, f"cancel-competitor-{round_index}", barrier
    )
    with ThreadPoolExecutor(max_workers=2) as pool:
        cancel_future = pool.submit(cancel_after_barrier)
        create_future = pool.submit(competitor_call)
        cancel_result, create_result = cancel_future.result(timeout=45), create_future.result(timeout=45)

    if cancel_result.get("code") == "BOOKING_CONTENTION":
        cancel_result = users[0][1].rpc("cancel_booking", {"p_booking_id": booking_id}).json()
    create_result = retry_contention(users[1][1], inventory, pickup, returned,
                                     f"cancel-competitor-{round_index}", create_result)
    if create_result.get("code") == "NO_AVAILABLE_UNIT":
        # Cancellation may have committed after the competitor's first read.
        create_result = request_booking(users[1][1], inventory, pickup, returned,
                                        f"cancel-competitor-{round_index}")
    detail_response = users[0][1].rpc("get_booking_details", {"p_booking_id": booking_id})
    harness.require_http(detail_response, "owner reads cancellation-race result")
    owner_detail = detail_response.json()[0]
    harness.check(cancel_result.get("ok") is True and owner_detail["status"] == "cancelled",
                  f"round {round_index}: cancellation race preserves an owner cancellation")
    harness.check(create_result.get("ok") is True,
                  f"round {round_index}: competing request succeeds after cancellation ordering")
    rows = active_rows(harness, inventory)
    harness.check(len(rows) == 1 and rows[0]["user_id"] == users[1][0],
                  f"round {round_index}: cancellation race leaves one valid active reservation")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rounds", type=int, default=3)
    args = parser.parse_args()
    if args.rounds < 1 or args.rounds > 10:
        parser.error("--rounds must be between 1 and 10")

    harness = Harness()
    try:
        users = [harness.create_user(f"concurrency-{index}") for index in range(3)]
        for round_index in range(1, args.rounds + 1):
            base = datetime.now(timezone.utc) + timedelta(days=25)
            check_single_unit_race(harness, users, round_index, base)
            check_multiple_unit_race(harness, users, round_index, base)
            check_duplicate_idempotency(harness, users, round_index, base)
            check_conflicting_idempotency(harness, users, round_index, base)
            check_expired_reallocation(harness, users, round_index, base)
            check_cancellation_race(harness, users, round_index, base)
        print(f"PASS concurrent booking integration assertions: {harness.assertions}")
        print(f"PASS simultaneous scenarios repeated {args.rounds} times")
        return 0
    finally:
        harness.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())

