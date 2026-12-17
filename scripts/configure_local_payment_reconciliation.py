#!/usr/bin/env python3
"""Configure only the Selat local Docker stack. Never print or commit credentials."""
from __future__ import annotations

import argparse
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
ENV = ROOT / "supabase/functions/.env"
JOB = "selat-reconcile-payments"
DB = "supabase_db_selat-local"
KONG = "supabase_kong_selat-local"
INTERNAL_URL = f"http://{KONG}:8000/functions/v1/payment-reconcile"
LOCAL_URL = "http://127.0.0.1:54321/functions/v1/payment-reconcile"
SECRET_NAME = "PAYMENT_RECONCILE_SECRET"


def docker(*args, stdin=None):
    result = subprocess.run(["docker", *args], input=stdin, text=True,
                            capture_output=True, timeout=30)
    if result.returncode:
        raise RuntimeError("Local Docker/SQL operation failed. Check container state and migration (do not share raw secret logs).")
    return result.stdout.strip()


def sql(statement: str) -> str:
    return docker("exec", "-i", DB, "psql", "-U", "postgres", "-d", "postgres",
                  "-X", "-qAt", "-v", "ON_ERROR_STOP=1", stdin=statement)


def check_local():
    if os.environ.get("DOCKER_HOST") or os.environ.get("DOCKER_CONTEXT"):
        raise RuntimeError("Unset DOCKER_HOST and DOCKER_CONTEXT; use a local Docker context.")
    host = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    if not host.startswith("unix://"):
        raise RuntimeError("Only a local Unix-socket Docker context is permitted.")
    for container in (DB, KONG):
        if docker("inspect", "--format", "{{.State.Running}}", container) != "true":
            raise RuntimeError("Start the existing Selat Local Supabase stack first.")
    if sql(f"select count(*) from cron.job where jobname='{JOB}';") != "1":
        raise RuntimeError("Apply Phase 7C migration locally first; do not reset the database.")


def env_secret(prepare=False):
    if not ENV.is_file() or ENV.is_symlink():
        raise RuntimeError("Create supabase/functions/.env from .env.example and fill sandbox merchant credentials first.")
    lines = ENV.read_text(encoding="utf-8").splitlines()
    keys = [i for i, line in enumerate(lines) if re.match(r"^\s*(?:export\s+)?" + SECRET_NAME + r"\s*=", line)]
    if len(keys) > 1:
        raise RuntimeError("Remove duplicate PAYMENT_RECONCILE_SECRET definitions from the local .env.")
    value = lines[keys[0]].split("=", 1)[1].strip() if keys else ""
    if value and not re.fullmatch(r"[0-9a-f]{64}", value):
        raise RuntimeError("PAYMENT_RECONCILE_SECRET must be an unquoted 64-character lowercase hex value.")
    if not value:
        if not prepare:
            raise RuntimeError("Run prepare first.")
        value = secrets.token_hex(32)
        line = SECRET_NAME + "=" + value
        if keys:
            lines[keys[0]] = line
        else:
            lines.append(line)
        # Preserve the other local merchant configuration and replace atomically.
        fd, temporary = tempfile.mkstemp(prefix=".env.", dir=ENV.parent)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as handle:
                handle.write("\n".join(lines) + "\n")
            os.replace(temporary, ENV)
        finally:
            if os.path.exists(temporary):
                os.unlink(temporary)
    ENV.chmod(0o600)
    return value


def active(flag):
    sql(f"select cron.alter_job(job_id:=jobid,active:={'true' if flag else 'false'}) from cron.job where jobname='{JOB}';")
    actual = sql(f"select active from cron.job where jobname='{JOB}';")
    if actual != ("t" if flag else "f"):
        raise RuntimeError("Scheduler active flag could not be verified.")


def prepare():
    active(False)
    value = env_secret(prepare=True)
    # Strictly validated hex and fixed URL; stdin avoids command arguments or
    # shell history. Local database administrators remain trusted.
    sql(f"""begin;
do $setup$
declare v_id uuid;
begin
  select id into v_id from vault.secrets where name='selat_payment_reconcile_url';
  if v_id is null then
    perform vault.create_secret('{INTERNAL_URL}','selat_payment_reconcile_url');
  else
    perform vault.update_secret(v_id,'{INTERNAL_URL}');
  end if;
  select id into v_id from vault.secrets where name='selat_payment_reconcile_secret';
  if v_id is null then
    perform vault.create_secret('{value}','selat_payment_reconcile_secret');
  else
    perform vault.update_secret(v_id,'{value}');
  end if;
end;
$setup$;
commit;
""")
    print("Local Vault and .env configured. Scheduler remains paused.")
    print("Start/restart supabase functions serve --env-file supabase/functions/.env, then run enable.")


def enable():
    active(False)
    value = env_secret()
    matches = sql(f"""select exists(select 1 from vault.decrypted_secrets
where name='selat_payment_reconcile_secret' and decrypted_secret='{value}')
and exists(select 1 from vault.decrypted_secrets
where name='selat_payment_reconcile_url' and decrypted_secret='{INTERNAL_URL}');""")
    if matches != "t":
        raise RuntimeError("Vault and .env differ. Run prepare and restart the Edge runtime.")
    timestamp = str(int(time.time()))
    nonce = str(uuid.uuid4())
    message = f"selat-reconcile-v1:{timestamp}:{nonce}".encode()
    signature = hmac.new(bytes.fromhex(value), message, hashlib.sha256).hexdigest()
    request = urllib.request.Request(LOCAL_URL, data=b"{}", method="POST", headers={
        "Content-Type": "application/json", "X-Selat-Time": timestamp,
        "X-Selat-Nonce": nonce, "X-Selat-Signature": signature,
    })
    # No proxy and no redirect: the only target is the local Edge gateway.
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, req, fp, code, msg, headers, newurl):
            return None
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    try:
        with opener.open(request, timeout=55) as response:
            result = json.loads(response.read(16384))
    except (OSError, ValueError, urllib.error.HTTPError):
        raise RuntimeError("Signed local worker smoke request failed; scheduler remains paused.") from None
    if not isinstance(result, dict) or result.get("ok") is not True or any(result.get(key, -1) != 0 for key in ("unavailable", "mismatch", "unfinished")):
        raise RuntimeError("Worker did not report a clean run; check sandbox configuration and reconciliation queue. Scheduler remains paused.")
    active(True)
    print("Signed worker smoke request passed; scheduler enabled.")
    print("Verify the next actual cron/pg_net execution in the operations checklist.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "enable", "disable"))
    args = parser.parse_args()
    try:
        check_local()
        if args.action == "prepare":
            prepare()
        elif args.action == "enable":
            enable()
        else:
            active(False)
            print("Local payment reconciliation scheduler paused.")
    except (RuntimeError, OSError, subprocess.TimeoutExpired) as error:
        # Never print subprocess arguments, SQL text or raw response bodies.
        if isinstance(error, RuntimeError):
            print(str(error))
        else:
            print("Local configuration operation failed. Check the environment; no credentials were printed.")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
