#!/usr/bin/env python3
"""End-to-end booking RPC tests against an isolated Local Supabase stack."""

from __future__ import annotations

import http.client
import json
from datetime import datetime, timedelta, timezone
from urllib.parse import urlsplit

from booking_test_support import Harness


def utc_text(value: datetime) -> str:
    return value.astimezone(timezone.utc).isoformat(timespec="microseconds")


def send_rpc_and_drop_response(api, name: str, payload: dict):
    """Send a local RPC request then close the client socket without reading its response."""
    endpoint = urlsplit(api.base_url)
    connection = http.client.HTTPConnection(endpoint.hostname, endpoint.port, timeout=20)
    route = (endpoint.path.rstrip("/") + f"/rest/v1/rpc/{name}") or f"/rest/v1/rpc/{name}"
    body = json.dumps(payload).encode("utf-8")
    connection.putrequest("POST", route)
    connection.putheader("apikey", api.key)
    connection.putheader("Authorization", f"Bearer {api.bearer}")
    connection.putheader("Content-Type", "application/json")
    connection.putheader("Content-Length", str(len(body)))
    connection.endheaders()
    connection.send(body)
    connection.close()


def main() -> int:
    harness = Harness()
    try:
        user_a_id, user_a = harness.create_user("api-a")
        _user_b_id, user_b = harness.create_user("api-b")
        inventory = harness.create_inventory(units=2)
        pickup = datetime.now(timezone.utc) + timedelta(days=10)
        returned = pickup + timedelta(hours=25)
        pickup_text, return_text = utc_text(pickup), utc_text(returned)
        request = harness.quote_payload(inventory, pickup_text, return_text)

        eligible = harness.rpc_data(user_a, "get_eligible_rental_locations",
                                    {"p_car_id": inventory.car_id}, "eligible-location RPC")
        location = harness.one_row(eligible, "eligible location")
        allowed_location_fields = {
            "location_id", "name", "address", "city", "province", "latitude", "longitude", "timezone",
        }
        harness.check(location["location_id"] == inventory.location_id,
                      "eligible location contains the chosen public location")
        harness.check(set(location) == allowed_location_fields,
                      "eligible-location response exposes public fields only")

        availability = harness.one_row(
            harness.rpc_data(user_a, "check_vehicle_availability", request, "availability RPC"),
            "availability",
        )
        harness.check(availability["is_available"] and availability["available_unit_count"] == 2,
                      "availability counts active units without exposing inventory identifiers")

        quote = harness.one_row(
            harness.rpc_data(user_a, "get_booking_quote", request, "booking quote RPC"),
            "booking quote",
        )
        harness.check(quote["rental_days"] == 2, "25 elapsed hours round up to two billable days")
        harness.check(quote["daily_rate"] == 450_000 and quote["rental_amount"] == 900_000
                      and quote["total_amount"] == 900_000 and quote["currency"] == "IDR",
                      "quote uses the server rate and integer IDR arithmetic")
        harness.check(quote["is_available"] is True and quote["location_timezone"] == "Asia/Jakarta",
                      "quote reports current availability and the location timezone")

        created = harness.create_request(user_a, inventory, pickup_text, return_text, "booking-api-same-key", 900_000)
        harness.check(created.get("ok") is True, "customer JWT creates a pending booking")
        booking = created["booking"]
        booking_id = booking["booking_id"]
        harness.check(booking["status"] == "pending_payment" and booking["total_amount"] == 900_000,
                      "booking stores the calculated price snapshot and pending status")
        harness.check(booking["booking_number"].startswith("SLT-")
                      and len(booking["booking_number"]) >= 17,
                      "server generates a readable booking number")
        harness.check("car_unit_id" not in booking and "unit_code" not in booking
                      and "registration_number" not in booking and "payment" not in booking,
                      "create response does not reveal physical inventory or fabricate payment")
        expires_at = datetime.fromisoformat(booking["expires_at"].replace("Z", "+00:00"))
        created_at = datetime.fromisoformat(booking["created_at"].replace("Z", "+00:00"))
        harness.check(expires_at <= pickup and expires_at <= created_at + timedelta(minutes=15, seconds=2),
                      "server hold is at most 15 minutes and never extends beyond pickup")

        replay = harness.create_request(user_a, inventory, pickup_text, return_text, "booking-api-same-key", 900_000)
        harness.check(replay.get("ok") is True and replay.get("replayed") is True
                      and replay["booking"]["booking_id"] == booking_id,
                      "same-key retry returns the existing booking without extending its hold")
        conflict = harness.create_request(user_a, inventory, pickup_text,
                                          utc_text(pickup + timedelta(hours=26)),
                                          "booking-api-same-key", 900_000)
        harness.check(conflict == {"ok": False, "code": "IDEMPOTENCY_CONFLICT"},
                      "same key with changed request parameters is rejected")

        other_owner = user_b.rpc("get_booking_details", {"p_booking_id": booking_id})
        harness.check(other_owner.status >= 400 and other_owner.error_code() == "BOOKING_NOT_FOUND",
                      "cross-user booking detail is indistinguishable from a missing booking")
        cross_cancel = harness.rpc_data(user_b, "cancel_booking", {"p_booking_id": booking_id},
                                        "cross-user cancellation business response")
        harness.check(cross_cancel.get("code") == "BOOKING_NOT_FOUND",
                      "cross-user cancellation does not change or reveal the booking")

        second_user_booking = harness.create_request(
            user_b, inventory, pickup_text, return_text, "booking-api-same-key", 900_000
        )
        harness.check(second_user_booking.get("ok") is True
                      and second_user_booking["booking"]["booking_id"] != booking_id,
                      "identical idempotency key is isolated by authenticated user")
        harness.check(second_user_booking["booking"]["booking_number"] != booking["booking_number"],
                      "separate bookings receive distinct server booking numbers")
        full = harness.one_row(
            harness.rpc_data(user_a, "check_vehicle_availability", request, "overlap availability RPC"),
            "full inventory availability",
        )
        harness.check(not full["is_available"] and full["available_unit_count"] == 0,
                      "overlapping pending reservations remove both units from availability")

        adjacent = dict(request)
        adjacent["p_pickup_at"] = return_text
        adjacent["p_return_at"] = utc_text(returned + timedelta(hours=1))
        adjacent_result = harness.one_row(
            harness.rpc_data(user_a, "check_vehicle_availability", adjacent, "adjacent availability RPC"),
            "adjacent availability",
        )
        harness.check(adjacent_result["is_available"] and adjacent_result["available_unit_count"] == 2,
                      "half-open intervals allow pickup exactly at the previous return time")

        history = harness.rpc_data(user_a, "get_my_bookings", {"p_limit": 10, "p_offset": 0}, "booking history RPC")
        own = next((row for row in history if row["booking_id"] == booking_id), None)
        harness.check(own is not None and own["car_id"] == inventory.car_id
                      and own["rental_location_id"] == inventory.location_id,
                      "booking history returns owner-visible catalog and location snapshots")
        harness.check(not ({"car_unit_id", "unit_code", "registration_number", "provider_transaction_id"} & set(own)),
                      "booking history omits internal fleet and payment-provider fields")
        detail = harness.one_row(
            harness.rpc_data(user_a, "get_booking_details", {"p_booking_id": booking_id}, "booking detail RPC"),
            "booking detail",
        )
        harness.check(detail["booking_id"] == booking_id, "booking detail resolves only the authenticated owner's record")

        direct_units = user_a.rest("GET", "car_units", {"select": "id", "limit": "1"})
        harness.check(direct_units.status in (401, 403), "authenticated user cannot query car_units directly")
        direct_unit_id = user_a.rest("GET", "bookings", {"select": "car_unit_id", "id": f"eq.{booking_id}"})
        harness.check(direct_unit_id.status in (401, 403), "authenticated user cannot read the allocated unit identifier")
        direct_insert = user_a.rest("POST", "bookings", body={"booking_number": "client-controlled"})
        harness.check(direct_insert.status in (401, 403), "authenticated user cannot insert bookings directly")
        anonymous = harness.anon.rpc("create_booking", {
            **request, "p_idempotency_key": "anonymous-booking", "p_expected_total_amount": 900_000,
        })
        harness.check(anonymous.status in (401, 403, 404), "anonymous RPC execution is denied")

        invalid_period = dict(request)
        invalid_period["p_return_at"] = pickup_text
        invalid_result = user_a.rpc("get_booking_quote", invalid_period)
        harness.check(invalid_result.status >= 400 and invalid_result.error_code() == "INVALID_RENTAL_PERIOD",
                      "quote returns the documented invalid-period error code")
        invalid_create = harness.create_request(
            user_a, inventory, pickup_text, pickup_text, "booking-api-invalid-period", 900_000
        )
        harness.check(invalid_create.get("code") == "INVALID_RENTAL_PERIOD",
                      "booking creation rejects an invalid period with the documented business code")

        # Releasing the first slot proves cancellation changes status atomically.
        cancelled = harness.rpc_data(user_a, "cancel_booking", {"p_booking_id": booking_id}, "owner cancellation RPC")
        harness.check(cancelled.get("ok") is True and cancelled["booking"]["status"] == "cancelled",
                      "owner cancellation atomically releases a pending unit")
        repeated_cancel = harness.rpc_data(user_a, "cancel_booking", {"p_booking_id": booking_id},
                                           "repeated cancellation RPC")
        harness.check(repeated_cancel.get("ok") is True and repeated_cancel.get("replayed") is True,
                      "repeated cancellation is idempotent")
        terminal_replay = harness.create_request(user_a, inventory, pickup_text, return_text,
                                                 "booking-api-same-key", 900_000)
        harness.check(terminal_replay.get("booking", {}).get("status") == "cancelled",
                      "terminal idempotency replay returns the original cancelled booking")
        harness.rpc_data(user_b, "cancel_booking",
                         {"p_booking_id": second_user_booking["booking"]["booking_id"]},
                         "second owner cancellation RPC")

        lost_response_pickup = datetime.now(timezone.utc) + timedelta(days=16)
        lost_response_return = lost_response_pickup + timedelta(days=1)
        lost_response_key = "booking-api-lost-response"
        lost_response_payload = harness.quote_payload(
            inventory, utc_text(lost_response_pickup), utc_text(lost_response_return)
        )
        lost_response_payload.update({
            "p_idempotency_key": lost_response_key,
            "p_expected_total_amount": inventory.daily_rate,
        })
        send_rpc_and_drop_response(user_a, "create_booking", lost_response_payload)
        recovered = user_a.rpc("create_booking", lost_response_payload)
        harness.require_http(recovered, "retry after a dropped booking response")
        recovered_result = recovered.json()
        harness.check(recovered_result.get("ok") is True,
                      "same-key retry recovers after the client drops the RPC response")
        stored_after_retry = harness.admin.rest("GET", "bookings", {
            "select": "id,status",
            "user_id": f"eq.{user_a_id}",
            "idempotency_key": f"eq.{lost_response_key}",
        })
        harness.require_http(stored_after_retry, "verify only the isolated lost-response key")
        harness.check(len(stored_after_retry.json()) == 1
                      and stored_after_retry.json()[0]["id"] == recovered_result["booking"]["booking_id"],
                      "dropped-response retry leaves exactly one matching booking record")

        # Exercise the service-only batch worker and inline expiry on test-owned rows.
        expiry_pickup = datetime.now(timezone.utc) + timedelta(days=35)
        expiry_return = expiry_pickup + timedelta(days=1)
        expiry_response = harness.create_request(user_a, inventory, utc_text(expiry_pickup),
                                                 utc_text(expiry_return), "booking-api-scheduler-expiry", 450_000)
        harness.check(expiry_response.get("ok") is True, "create isolated scheduler-expiration fixture")
        expiry_id = expiry_response["booking"]["booking_id"]
        expiry_created_at = datetime.fromisoformat(
            expiry_response["booking"]["created_at"].replace("Z", "+00:00")
        )
        scheduler_expiry = expiry_created_at + timedelta(microseconds=1)
        changed = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{expiry_id}"},
                                     {"expires_at": utc_text(scheduler_expiry)})
        harness.require_http(changed, "expire only the isolated scheduler fixture")
        expiry_count = harness.admin.rpc("expire_pending_bookings", {"p_batch_size": 100})
        harness.require_http(expiry_count, "service-role expiration RPC")
        harness.check(expiry_count.json() == 1, "trusted bounded expiration transitions one due pending booking")
        expired_detail = harness.one_row(
            harness.rpc_data(user_a, "get_booking_details", {"p_booking_id": expiry_id}, "expired detail RPC"),
            "expired booking detail",
        )
        harness.check(expired_detail["status"] == "expired", "expiration remains visible in owner history")
        expired_replay = harness.create_request(user_a, inventory, utc_text(expiry_pickup),
                                                utc_text(expiry_return), "booking-api-scheduler-expiry", 450_000)
        harness.check(expired_replay.get("replayed") is True
                      and expired_replay["booking"]["booking_id"] == expiry_id
                      and expired_replay["booking"]["status"] == "expired",
                      "retry after expiration returns the same terminal booking")

        inline_pickup = datetime.now(timezone.utc) + timedelta(days=45)
        inline_return = inline_pickup + timedelta(days=1)
        inline_old = harness.create_request(user_a, inventory, utc_text(inline_pickup), utc_text(inline_return),
                                            "booking-api-inline-expiry-old", 450_000)
        harness.check(inline_old.get("ok") is True, "create isolated inline-expiration fixture")
        inline_id = inline_old["booking"]["booking_id"]
        inline_created_at = datetime.fromisoformat(
            inline_old["booking"]["created_at"].replace("Z", "+00:00")
        )
        changed = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{inline_id}"},
                                     {"expires_at": utc_text(inline_created_at + timedelta(microseconds=1))})
        harness.require_http(changed, "expire only the isolated inline fixture")
        inline_new = harness.create_request(user_b, inventory, utc_text(inline_pickup), utc_text(inline_return),
                                            "booking-api-inline-expiry-new", 450_000)
        harness.check(inline_new.get("ok") is True,
                      "booking creation expires a due reservation before unit allocation")
        old_detail = harness.one_row(
            harness.rpc_data(user_a, "get_booking_details", {"p_booking_id": inline_id}, "inline expired detail RPC"),
            "inline-expired booking detail",
        )
        harness.check(old_detail["status"] == "expired", "inline expiration transition commits with new allocation")

        price_pickup = datetime.now(timezone.utc) + timedelta(days=55)
        price_return = price_pickup + timedelta(days=1)
        current_quote = harness.one_row(
            harness.rpc_data(user_a, "get_booking_quote",
                             harness.quote_payload(inventory, utc_text(price_pickup), utc_text(price_return)),
                             "price precondition quote RPC"),
            "price precondition quote",
        )
        changed = harness.admin.rest("PATCH", "cars", {"id": f"eq.{inventory.car_id}"}, {"daily_rate": 500_000})
        harness.require_http(changed, "change only the isolated fixture's car rate")
        price_changed = harness.create_request(user_a, inventory, utc_text(price_pickup), utc_text(price_return),
                                               "booking-api-price-changed",
                                               current_quote["total_amount"])
        harness.check(price_changed.get("code") == "PRICE_CHANGED"
                      and price_changed.get("current_total_amount") == 500_000,
                      "expected quote precondition rejects a silent rate change")
        harness.admin.rest("PATCH", "cars", {"id": f"eq.{inventory.car_id}"},
                           {"daily_rate": inventory.daily_rate})

        # A business-error JSON response must still commit inline expiration.
        commit_expiry_pickup = datetime.now(timezone.utc) + timedelta(days=75)
        commit_expiry_return = commit_expiry_pickup + timedelta(days=1)
        expired_reservation = harness.create_request(
            user_a, inventory, utc_text(commit_expiry_pickup), utc_text(commit_expiry_return),
            "booking-api-expire-on-error-old", inventory.daily_rate,
        )
        harness.check(expired_reservation.get("ok") is True,
                      "create isolated reservation for expiry-on-business-error scenario")
        active_reservation = harness.create_request(
            user_b, inventory, utc_text(commit_expiry_pickup), utc_text(commit_expiry_return),
            "booking-api-expire-on-error-active", inventory.daily_rate,
        )
        harness.check(active_reservation.get("ok") is True,
                      "create second unit reservation for expiry-on-business-error scenario")
        confirmed_id = active_reservation["booking"]["booking_id"]
        confirmed = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{confirmed_id}"}, {
            "status": "confirmed", "confirmed_at": utc_text(datetime.now(timezone.utc)),
        })
        harness.require_http(confirmed, "confirm only the isolated blocking fixture")
        expired_id = expired_reservation["booking"]["booking_id"]
        expired_created = datetime.fromisoformat(
            expired_reservation["booking"]["created_at"].replace("Z", "+00:00")
        )
        expired = harness.admin.rest("PATCH", "bookings", {"id": f"eq.{expired_id}"}, {
            "expires_at": utc_text(expired_created + timedelta(microseconds=1)),
        })
        harness.require_http(expired, "expire only the isolated reservation fixture")
        no_unit = harness.create_request(
            user_a, inventory, utc_text(commit_expiry_pickup), utc_text(commit_expiry_return),
            "booking-api-expire-on-error-new", inventory.daily_rate,
        )
        harness.check(no_unit.get("code") == "NO_AVAILABLE_UNIT",
                      "competing confirmed booking returns a typed no-unit business error")
        expired_detail = harness.one_row(
            harness.rpc_data(user_a, "get_booking_details", {"p_booking_id": expired_id},
                             "expiry-on-error owner read"),
            "expiry-on-error expired booking",
        )
        harness.check(expired_detail["status"] == "expired",
                      "inline expiry commits even when allocation returns NO_AVAILABLE_UNIT")

        direct_payment = user_a.rest("POST", "payments", body={"provider": "client", "amount": 1})
        harness.check(direct_payment.status in (401, 403), "authenticated user cannot create payment records")
        print(f"PASS booking API integration assertions: {harness.assertions}")
        return 0
    finally:
        harness.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())

