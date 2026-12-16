#!/usr/bin/env python3
"""Local Supabase Auth and profile API tests using isolated test identities."""

from __future__ import annotations

import json
import html
import os
import re
import secrets
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass
from urllib.parse import urlsplit

assertion_count = 0


@dataclass
class Response:
    status: int
    body: bytes


class Api:
    def __init__(self, base_url: str, api_key: str, bearer: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.bearer = bearer or api_key

    def request(self, method: str, route: str, body: dict | None = None) -> Response:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {
            "apikey": self.api_key,
            "Authorization": f"Bearer {self.bearer}",
        }
        if data is not None:
            headers["Content-Type"] = "application/json"
        if route.startswith("/rest/v1/"):
            headers["Accept"] = "application/json"
            headers["Prefer"] = "return=representation"
        request = urllib.request.Request(
            f"{self.base_url}{route}", data=data, headers=headers, method=method
        )
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return Response(response.status, response.read())
        except urllib.error.HTTPError as error:
            return Response(error.code, error.read())

    def request_without_redirect(self, url: str) -> Response:
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, request, file, code, message, headers, new_url):
                return None

        opener = urllib.request.build_opener(NoRedirect)
        request = urllib.request.Request(url, headers={"apikey": self.api_key}, method="GET")
        try:
            with opener.open(request, timeout=20) as response:
                return Response(response.status, response.read())
        except urllib.error.HTTPError as error:
            return Response(error.code, error.read())


def require(condition: bool, message: str) -> None:
    global assertion_count
    if not condition:
        raise AssertionError(message)
    assertion_count += 1
    print(f"PASS {message}")


def require_ok(response: Response, message: str) -> None:
    require(200 <= response.status < 300, f"{message} (HTTP {response.status})")


def create_user(
    base_url: str,
    anon_key: str,
    inbox_url: str,
    name: str,
    old_password: str,
    user_ids: list[str],
) -> tuple[str, str, str]:
    email = f"profile-{uuid.uuid4().hex}@example.test"
    result = Api(base_url, anon_key).request(
        "POST",
        "/auth/v1/signup",
        {"email": email, "password": old_password, "data": {"full_name": name}},
    )
    require_ok(result, f"{name} registers through the public Auth API")
    payload = json.loads(result.body)
    user_id = payload.get("user", {}).get("id") or payload.get("id")
    if user_id:
        user_ids.append(user_id)
    require(bool(user_id), f"{name} signup returns an Auth user ID")
    require(not payload.get("access_token"), f"{name} signup waits for email confirmation before creating a session")
    verify_email_link(inbox_url, email, base_url, anon_key, expected_type="signup")
    login = Api(base_url, anon_key).request(
        "POST", "/auth/v1/token?grant_type=password", {"email": email, "password": old_password}
    )
    require_ok(login, f"{name} can log in after public email verification")
    session = json.loads(login.body)
    require(session.get("user", {}).get("id") == user_id and session.get("access_token"),
            f"{name} authenticated session matches the verified identity")
    own_profile = Api(base_url, anon_key, session["access_token"]).request(
        "GET", f"/rest/v1/profiles?select=id&id=eq.{urllib.parse.quote(user_id)}"
    )
    require_ok(own_profile, f"{name} signup creates its profile")
    require(json.loads(own_profile.body) == [{"id": user_id}], f"{name} profile UUID matches Auth identity")
    return user_id, session["access_token"], email


def local_verification_url(url: str, base_url: str) -> str:
    candidate = urllib.parse.urlsplit(html.unescape(url))
    base = urllib.parse.urlsplit(base_url)
    if (candidate.scheme, candidate.hostname, candidate.port) != (base.scheme, base.hostname, base.port):
        raise AssertionError("verification URL does not point to the local Supabase API")
    if candidate.path != "/auth/v1/verify" or candidate.username or candidate.password:
        raise AssertionError("verification URL is not the expected local Auth endpoint")
    return urllib.parse.urlunsplit(candidate)


def read_test_email(inbox_url: str, recipient: str, purpose: str, expected_type: str) -> dict:
    parsed_inbox = urlsplit(inbox_url)
    if parsed_inbox.scheme not in ("http", "https") or parsed_inbox.hostname not in ("127.0.0.1", "localhost", "::1"):
        raise AssertionError("refuse non-local email testing service")
    search_url = inbox_url.rstrip("/") + "/api/v1/search?query=" + urllib.parse.quote("to:" + recipient)
    deadline = time.monotonic() + 30
    message = None
    while time.monotonic() < deadline:
        request = urllib.request.Request(search_url, headers={"Accept": "application/json"})
        with urllib.request.urlopen(request, timeout=10) as response:
            messages = json.loads(response.read())
        entries = messages.get("messages", [])
        for candidate in entries:
            message_id = candidate.get("ID") or candidate.get("id")
            if not message_id:
                continue
            detail_url = inbox_url.rstrip("/") + "/api/v1/message/" + urllib.parse.quote(str(message_id), safe="")
            with urllib.request.urlopen(detail_url, timeout=10) as response:
                detail = json.loads(response.read())
            if f"type={expected_type}" in html.unescape(json.dumps(detail)):
                message = detail
                break
        if message is not None:
            break
        time.sleep(0.5)
    require(message is not None, f"{purpose} email arrives for its unique test recipient")
    return message


def find_verification_link(detail: dict, base_url: str, expected_type: str) -> str:
    body = json.dumps(detail)
    links = re.findall(r"https?://[^\s\"'<>]+", html.unescape(body))
    verify_url = None
    for link in links:
        try:
            local = local_verification_url(link.rstrip(".,);"), base_url)
        except (AssertionError, ValueError):
            continue
        query = urllib.parse.parse_qs(urlsplit(local).query)
        if query.get("type") == [expected_type] and query.get("token"):
            verify_url = local
            break
    if verify_url is None:
        raise AssertionError(f"{expected_type} email has no valid local confirmation link")
    return verify_url


def verify_email_link(
    inbox_url: str, recipient: str, base_url: str, anon_key: str, *, expected_type: str
) -> None:
    detail = read_test_email(inbox_url, recipient, expected_type, expected_type)
    verify_url = find_verification_link(detail, base_url, expected_type)
    result = Api(base_url, anon_key).request_without_redirect(verify_url)
    require(result.status in (200, 302, 303, 307, 308), f"{expected_type} email confirmation link is accepted by local Auth")


def cleanup(base_url: str, service_key: str, user_ids: list[str]) -> None:
    admin = Api(base_url, service_key, service_key)
    errors: list[str] = []
    for user_id in user_ids:
        profile = admin.request(
            "DELETE", f"/rest/v1/profiles?id=eq.{urllib.parse.quote(user_id)}"
        )
        if not 200 <= profile.status < 300:
            errors.append(f"profile fixture cleanup returned HTTP {profile.status}")
        deleted = admin.request("DELETE", f"/auth/v1/admin/users/{user_id}")
        if not 200 <= deleted.status < 300:
            errors.append(f"Auth fixture cleanup returned HTTP {deleted.status}")
    if errors:
        raise RuntimeError("; ".join(errors))


def main() -> int:
    base_url = os.environ.get("SUPABASE_URL", "").rstrip("/")
    anon_key = os.environ.get("ANON_KEY", "")
    service_key = os.environ.get("SERVICE_ROLE_KEY", "")
    inbox_url = os.environ.get("MAILPIT_URL", "")
    require(bool(base_url and anon_key and service_key and inbox_url), "local Supabase and email testing credentials are present")

    parsed = urlsplit(base_url)
    require(
        parsed.scheme in ("http", "https") and parsed.hostname in ("127.0.0.1", "localhost", "::1"),
        "refuse non-local Supabase endpoints",
    )

    initial_password = secrets.token_urlsafe(24)
    updated_password = secrets.token_urlsafe(24)
    user_ids: list[str] = []
    failure: BaseException | None = None
    try:
        user_a_id, user_a_token, user_a_email = create_user(
            base_url, anon_key, inbox_url, "User A", initial_password, user_ids
        )
        user_b_id, user_b_token, user_b_email = create_user(
            base_url, anon_key, inbox_url, "User B", secrets.token_urlsafe(24), user_ids
        )

        user_a = Api(base_url, anon_key, user_a_token)
        user_b = Api(base_url, anon_key, user_b_token)
        wrong_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": secrets.token_urlsafe(24)},
        )
        require(not 200 <= wrong_login.status < 300, "invalid password is rejected")

        profile_a = user_a.request(
            "GET",
            f"/rest/v1/profiles?select=id,full_name,phone,birth_date,birth_place,occupation,address,avatar_path&id=eq.{user_a_id}",
        )
        require_ok(profile_a, "authenticated user reads own profile")
        decoded_a = json.loads(profile_a.body)
        require(
            len(decoded_a) == 1 and decoded_a[0]["id"] == user_a_id,
            "Auth trigger creates a profile owned by the new Auth UUID",
        )
        require("email" not in decoded_a[0], "profile response does not duplicate Auth email")

        cross_read = user_a.request(
            "GET", f"/rest/v1/profiles?select=id&id=eq.{user_b_id}"
        )
        require_ok(cross_read, "cross-user profile read query completes")
        require(json.loads(cross_read.body) == [], "RLS hides another user's profile")
        profile_b = user_b.request(
            "GET", f"/rest/v1/profiles?select=id,full_name&id=eq.{user_b_id}"
        )
        require_ok(profile_b, "User B reads own profile")
        require(
            len(json.loads(profile_b.body)) == 1,
            "User B profile remains available to its owner",
        )

        update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_a_id}",
            {"full_name": "User A Updated", "phone": "+628123456789"},
        )
        require_ok(update, "user updates allowed profile fields")
        updated_rows = json.loads(update.body)
        require(
            len(updated_rows) == 1
            and updated_rows[0]["full_name"] == "User A Updated"
            and updated_rows[0]["phone"] == "+628123456789",
            "profile update returns the row owned by the active user",
        )

        cross_update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_b_id}",
            {"full_name": "Changed by A"},
        )
        require_ok(cross_update, "cross-user profile update query completes")
        require(json.loads(cross_update.body) == [], "RLS prevents cross-user profile update")

        protected_update = user_a.request(
            "PATCH",
            f"/rest/v1/profiles?id=eq.{user_a_id}",
            {"id": user_b_id},
        )
        require(
            not 200 <= protected_update.status < 300,
            "profile ownership field cannot be changed by the user",
        )

        changed = user_a.request("PUT", "/auth/v1/user", {"password": updated_password})
        require_ok(changed, "authenticated user updates password through Auth API")
        old_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": initial_password},
        )
        require(not 200 <= old_login.status < 300, "old password is rejected after password update")
        new_login = Api(base_url, anon_key).request(
            "POST",
            "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": updated_password},
        )
        require_ok(new_login, "new password signs in through Auth API")
        new_session = json.loads(new_login.body)
        require(new_session.get("user", {}).get("id") == user_a_id, "password update preserves account identity")

        # Local SMTP testing remains isolated to the unique mailbox. The recovery token is
        # sent to Auth's verification endpoint without following its redirect to site_url.
        recovery_request = Api(base_url, anon_key).request(
            "POST", "/auth/v1/recover", {"email": user_a_email}
        )
        require_ok(recovery_request, "password recovery request is accepted by public Auth API")
        recovery_mail = read_test_email(inbox_url, user_a_email, "password recovery", "recovery")
        recovery_url = find_verification_link(recovery_mail, base_url, "recovery")
        recovery_token = urllib.parse.parse_qs(urlsplit(recovery_url).query).get("token", [None])[0]
        require(bool(recovery_token), "password recovery email contains a local one-time verification token")
        recovery_session_result = Api(base_url, anon_key).request(
            "POST", "/auth/v1/verify", {"type": "recovery", "token_hash": recovery_token}
        )
        require_ok(recovery_session_result, "password recovery token creates its supported Auth session")
        recovery_session = json.loads(recovery_session_result.body)
        require(recovery_session.get("user", {}).get("id") == user_a_id and recovery_session.get("access_token"),
                "password recovery session retains the original identity")
        recovery_password = secrets.token_urlsafe(24)
        recovered = Api(base_url, anon_key, recovery_session["access_token"]).request(
            "PUT", "/auth/v1/user", {"password": recovery_password}
        )
        require_ok(recovered, "password can be updated using the recovery session")
        recovery_login = Api(base_url, anon_key).request(
            "POST", "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": recovery_password},
        )
        require_ok(recovery_login, "new recovery password can be used for login")
        require(json.loads(recovery_login.body).get("user", {}).get("id") == user_a_id,
                "password recovery preserves account identity")

        new_email = f"profile-change-{uuid.uuid4().hex}@example.test"
        recovery_user = Api(base_url, anon_key, json.loads(recovery_login.body)["access_token"])
        change_email = recovery_user.request("PUT", "/auth/v1/user", {"email": new_email})
        require_ok(change_email, "authenticated user requests an email change")
        old_identity = Api(base_url, anon_key).request(
            "POST", "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": recovery_password},
        )
        require_ok(old_identity, "old email remains the identity before email confirmation")

        old_change_mail = read_test_email(inbox_url, user_a_email, "old-address email-change confirmation", "email_change")
        new_change_mail = read_test_email(inbox_url, new_email, "new-address email-change confirmation", "email_change")
        old_change_url = find_verification_link(old_change_mail, base_url, "email_change")
        new_change_url = find_verification_link(new_change_mail, base_url, "email_change")
        first_confirmation = Api(base_url, anon_key).request_without_redirect(old_change_url)
        require(first_confirmation.status in (200, 302, 303, 307, 308),
                "old-address email-change confirmation link is accepted by local Auth")
        after_first_confirmation = Api(base_url, anon_key).request(
            "POST", "/auth/v1/token?grant_type=password",
            {"email": user_a_email, "password": recovery_password},
        )
        require_ok(after_first_confirmation,
                   "first email-change confirmation keeps the current verified identity and session valid")
        require(json.loads(after_first_confirmation.body).get("user", {}).get("id") == user_a_id,
                "first email-change confirmation preserves the account UUID")
        second_confirmation = Api(base_url, anon_key).request_without_redirect(new_change_url)
        require(second_confirmation.status in (200, 302, 303, 307, 308),
                "new-address email-change confirmation link is accepted by local Auth")
        changed_identity = Api(base_url, anon_key).request(
            "POST", "/auth/v1/token?grant_type=password",
            {"email": new_email, "password": recovery_password},
        )
        require_ok(changed_identity, "confirmed new email becomes the Auth identity")
        require(json.loads(changed_identity.body).get("user", {}).get("id") == user_a_id,
                "email change preserves the profile UUID")
    except BaseException as error:
        failure = error
    finally:
        try:
            cleanup(base_url, service_key, user_ids)
        except BaseException as cleanup_error:
            if failure is None:
                failure = cleanup_error
            else:
                print(f"CLEANUP ERROR: {cleanup_error}", file=sys.stderr)

    if failure is not None:
        print(f"FAIL {failure}", file=sys.stderr)
        return 1
    print(f"PASS Auth/Profile API integration assertions: {assertion_count}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
