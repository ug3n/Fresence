#!/usr/bin/env python3
# Stand-in for api.airvisual.com/v2/nearest_city, for tools/run/desktop with DEV_DESKTOP_IQAIR=1.
# Every request rereads the reading file, so the tile follows an edit of it; the key "bad" is rejected.
# Reading file: {"city": "Berlin", "aqius": 42, "mainus": "p2"}, or {"fail": "call_limit_reached"}.
# Usage: fake-iqair.py <listen port> <reading file>
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

DEFAULT_READING = {"city": "Berlin", "aqius": 42, "mainus": "p2"}


def reading():
    path = Path(sys.argv[2])
    if not path.exists():
        path.write_text(json.dumps(DEFAULT_READING) + "\n")
    return json.loads(path.read_text())


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        key = parse_qs(url.query).get("key", [""])[0]
        now = reading()
        if url.path != "/v2/nearest_city":
            self.answer(404, {"status": "fail", "data": {"message": "not_found"}})
        elif key == "bad":
            self.answer(401, {"status": "fail", "data": {"message": "incorrect_api_key"}})
        elif "fail" in now:
            self.answer(429 if now["fail"] == "call_limit_reached" else 500, {"status": "fail", "data": {"message": now["fail"]}})
        else:
            pollution = {"aqius": now["aqius"], "mainus": now.get("mainus", "p2")}
            self.answer(200, {"status": "success", "data": {"city": now["city"], "current": {"pollution": pollution}}})

    def answer(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, fmt, *args):
        print(f"fake_iqair_request {fmt % args}", flush=True)


ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Handler).serve_forever()
