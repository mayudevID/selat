#!/usr/bin/env python3
"""Configuration helper tests; never contact Docker, database or the network."""
from contextlib import redirect_stdout
import hashlib
import hmac
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import configure_local_payment_reconciliation as cfg


class ConfigTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.env = Path(self.temp.name) / ".env"
        self.patch = patch.object(cfg, "ENV", self.env)
        self.patch.start()
        self.addCleanup(self.patch.stop)

    def test_prepare_generates_private_secret_without_replacing_other_keys(self):
        self.env.write_text("MIDTRANS_SERVER_KEY=fixture\nMIDTRANS_MERCHANT_ID=fixture\nPAYMENT_RECONCILE_SECRET=\n")
        value = cfg.env_secret(prepare=True)
        self.assertRegex(value, r"^[0-9a-f]{64}$")
        self.assertIn("MIDTRANS_SERVER_KEY=fixture\n", self.env.read_text())
        self.assertEqual(cfg.env_secret(), value)
        self.assertEqual(self.env.stat().st_mode & 0o777, 0o600)

    def test_duplicate_invalid_or_symlink_env_rejected(self):
        for text in ("PAYMENT_RECONCILE_SECRET=a\n", "PAYMENT_RECONCILE_SECRET=\nPAYMENT_RECONCILE_SECRET=\n"):
            self.env.write_text(text)
            with self.assertRaises(RuntimeError):
                cfg.env_secret(prepare=True)
        self.env.unlink()
        target = self.env.with_name("elsewhere")
        target.write_text("fixture")
        self.env.symlink_to(target)
        with self.assertRaises(RuntimeError):
            cfg.env_secret(prepare=True)

    def test_remote_docker_context_rejected_before_sql(self):
        with patch.dict(os.environ, {"DOCKER_HOST": "tcp://example.invalid:2376"}), patch.object(cfg, "sql") as sql:
            with self.assertRaises(RuntimeError):
                cfg.check_local()
            sql.assert_not_called()

    def test_enable_signed_probe_then_activates(self):
        value = "a" * 64
        self.env.write_text("PAYMENT_RECONCILE_SECRET=" + value + "\n")
        class Reply:
            def __enter__(self):
                return self
            def __exit__(self, *args):
                return False
            def read(self, limit):
                return json.dumps({"ok": True, "claimed": 0, "verified": 0, "not_found": 0,
                                   "unavailable": 0, "mismatch": 0, "unfinished": 0}).encode()
        class Opener:
            def open(self, request, timeout):
                self_test.assertEqual(request.full_url, cfg.LOCAL_URL)
                self_test.assertEqual(request.data, b"{}")
                headers = {key.lower(): val for key, val in request.header_items()}
                message = "selat-reconcile-v1:" + headers["x-selat-time"] + ":" + headers["x-selat-nonce"]
                self_test.assertEqual(headers["x-selat-signature"],
                                      hmac.new(bytes.fromhex(value), message.encode(), hashlib.sha256).hexdigest())
                return Reply()
        self_test = self
        with patch.object(cfg, "sql", return_value="t"), patch.object(cfg, "active") as active, \
                patch.object(cfg.urllib.request, "build_opener", return_value=Opener()), redirect_stdout(io.StringIO()) as output:
            cfg.enable()
            self.assertEqual([call.args for call in active.call_args_list], [(False,), (True,)])
            self.assertNotIn(value, output.getvalue())

    def test_enable_mismatched_configuration_remains_disabled(self):
        self.env.write_text("PAYMENT_RECONCILE_SECRET=" + "a" * 64 + "\n")
        with patch.object(cfg, "sql", return_value="f"), patch.object(cfg, "active") as active, \
                patch.object(cfg.urllib.request, "build_opener") as opener:
            with self.assertRaises(RuntimeError):
                cfg.enable()
            active.assert_called_once_with(False)
            opener.assert_not_called()


if __name__ == "__main__":
    unittest.main()
