"""Kills a stand-in relay behind real TLS and checks what reaches a stand-in FCM. No contact with the real ones."""
import contextlib
import http.server
import io
import json
import os
import pathlib
import ssl
import subprocess
import tempfile
import threading
import time
import unittest
import urllib.parse
from unittest.mock import patch

import check_relay_health
import watch_relay


def serve(handler, context=None, port=0):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", port), handler)
    if context:
        server.socket = context.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


class RelayWatch(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.folder.cleanup)
        cls.path = pathlib.Path(cls.folder.name)
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=127.0.0.1", "-addext",
                        "subjectAltName=IP:127.0.0.1", "-keyout", cls.path / "key.pem", "-out", cls.path / "cert.pem"],
                       check=True, capture_output=True)
        cls.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        cls.context.load_cert_chain(cls.path / "cert.pem", cls.path / "key.pem")

    def setUp(self):
        self.pushed, self.age, self.relay, self.fcm_status = [], 1, None, 200
        self.state = self.path / "state.json"
        self.state.unlink(missing_ok=True)
        test = self

        class Relay(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                body = json.dumps({"version": 1, "generated": int((time.time() - test.age) * 1000), "sources": {}}).encode()
                self.send_response(200)
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *_):
                pass

        class Google(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"])).decode()
                if self.path == "/token":
                    test.assertion = urllib.parse.parse_qs(body)["assertion"][0]
                    self.send_response(200)
                    self.end_headers()
                    self.wfile.write(b'{"access_token": "T"}')
                    return
                test.assertEqual("Bearer T", self.headers["Authorization"])
                self.send_response(test.fcm_status)
                self.end_headers()
                if test.fcm_status == 200:
                    test.pushed.append(json.loads(body)["message"])

            def log_message(self, *_):
                pass

        self.handler = Relay
        google = serve(Google)
        self.addCleanup(google.server_close)
        self.addCleanup(google.shutdown)
        base = f"http://127.0.0.1:{google.server_port}"
        account = {"client_email": "relay@example.test", "private_key": (self.path / "key.pem").read_text()}
        self.start()
        self.addCleanup(self.stop)
        for change in (patch.object(watch_relay, "URL", base + "/send"), patch.object(watch_relay, "TOKEN_URL", base + "/token"),
                       patch.object(check_relay_health, "CERT", self.path / "cert.pem"),
                       patch.object(check_relay_health, "HOST", f"127.0.0.1:{self.port}"),
                       patch.dict(os.environ, {"FCM_SERVICE_ACCOUNT": json.dumps(account), "no_proxy": "127.0.0.1"})):
            change.start()
            self.addCleanup(change.stop)
        os.environ.pop("GITHUB_OUTPUT", None)

    def start(self):
        self.relay = serve(self.handler, self.context, getattr(self, "port", 0))
        self.port = self.relay.server_port

    def stop(self):
        if self.relay:
            self.relay.shutdown()
            self.relay.server_close()
            self.relay = None

    def run_once(self, during=lambda second: None):
        """One scheduled run on a clock of its own; [during] is called at each pause with the seconds slept so far."""
        slept = [0]

        def sleep(seconds):
            slept[0] += seconds
            during(slept[0])
        watch = watch_relay.watch
        self.out = io.StringIO()
        with patch.object(watch_relay, "watch", lambda state: watch(state, sleep=sleep)), contextlib.redirect_stdout(self.out):
            return watch_relay.main(self.state)

    def test_a_dead_server_is_told_once_and_its_return_once(self):
        self.assertEqual(0, self.run_once())
        self.assertEqual([], self.pushed)
        self.stop()
        self.assertEqual(1, self.run_once(), "the run fails, so GitHub mails the owner")
        self.assertEqual([{"kind": "relay_refresh", "server": "down"}], [m["data"] for m in self.pushed])
        self.assertEqual("high", self.pushed[0]["android"]["priority"])
        self.assertEqual("alerts-civil-khmelnytskyi-v1", self.pushed[0]["topic"])
        for _ in range(3):
            self.assertEqual(0, self.run_once(), "the same outage: no second mail")
        self.assertEqual(1, len(self.pushed), "and no second push")
        self.start()
        self.assertEqual(0, self.run_once())
        self.assertEqual("up", self.pushed[1]["data"]["server"])
        self.assertEqual("normal", self.pushed[1]["android"]["priority"])
        self.assertEqual(0, self.run_once())
        self.assertEqual(2, len(self.pushed))

    def test_a_server_that_answers_with_an_old_heartbeat_is_down(self):
        self.age = 600
        self.assertEqual(1, self.run_once())
        self.assertEqual("down", self.pushed[0]["data"]["server"])

    def test_a_short_break_is_not_told(self):
        self.stop()
        self.assertEqual(0, self.run_once(lambda second: self.start() if second == 240 else None))
        self.assertEqual([], self.pushed)
        self.assertFalse(self.state.exists())

    def test_going_down_again_within_the_hour_is_not_told_twice(self):
        self.stop()
        self.run_once()
        self.start()
        self.run_once()
        self.stop()
        self.assertEqual(0, self.run_once())
        self.assertEqual(["down", "up"], [m["data"]["server"] for m in self.pushed])

    def test_without_the_secret_the_failed_run_still_tells(self):
        os.environ["FCM_SERVICE_ACCOUNT"] = ""
        self.stop()
        self.assertEqual([1, 0, 0], [self.run_once() for _ in range(3)])
        self.assertEqual([], self.pushed)

    def test_a_push_fcm_refused_goes_out_with_the_next_run(self):
        self.fcm_status = 503
        self.stop()
        self.assertEqual(1, self.run_once())
        self.fcm_status = 200
        self.assertEqual(0, self.run_once())
        self.assertEqual(1, len(self.pushed))

    def test_the_token_request_is_signed_and_the_log_holds_no_secret(self):
        self.stop()
        self.run_once()
        head, claims, signature = self.assertion.split(".")
        (self.path / "sig").write_bytes(watch_relay.base64.urlsafe_b64decode(signature + "=="))
        public = subprocess.run(["openssl", "rsa", "-in", self.path / "key.pem", "-pubout", "-out", self.path / "pub.pem"], capture_output=True)
        self.assertEqual(0, public.returncode)
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", self.path / "pub.pem", "-signature", self.path / "sig"],
                       input=f"{head}.{claims}".encode(), check=True, capture_output=True)
        log = self.out.getvalue()
        for secret in ("127.0.0.1", "relay@example.test", "PRIVATE", self.assertion):
            self.assertNotIn(secret, log)


if __name__ == "__main__":
    unittest.main()
