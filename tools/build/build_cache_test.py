import http.client
import importlib.util
import os
import tempfile
import queue
import threading
import unittest
from pathlib import Path
from unittest import mock

spec = importlib.util.spec_from_file_location("build_cache", Path(__file__).resolve().parent / "offload.d" / "build-cache.py")
build_cache = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_cache)

KEY = "/cache/0123456789abcdef"
KEY_NAME = KEY.rsplit("/", 1)[1]


class FakeClock:
    def __init__(self):
        self.now = 0.0

    def __call__(self):
        return self.now


class AllowlistTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.config = Path(self.tmp.name) / "offload-ssh-config"
        self.config.write_text("Host joinedpc\n  HostName 192.168.1.9\n  Port 2222\nHost named\n  HostName box.lan\n")
        self.answers = {"192.168.1.9": {"192.168.1.9"}, "box.lan": {"192.168.1.20"}}
        self.lookups = []
        self.clock = FakeClock()
        self.allowlist = build_cache.Allowlist(str(self.config), self.resolve, self.clock)

    def resolve(self, name):
        self.lookups.append(name)
        return self.answers.get(name, set())

    def test_loopback_tailnet_and_ssh_config_hosts_are_allowed(self):
        for peer in ("127.0.0.1", "::1", "::ffff:127.0.0.1", "100.64.0.2", "100.64.0.1", "192.168.1.9", "192.168.1.20", "::ffff:192.168.1.9"):
            self.assertTrue(self.allowlist.allows(peer), peer)

    def test_any_other_peer_is_refused(self):
        for peer in ("192.168.1.10", "100.128.0.1", "8.8.8.8", "fe80::1", "garbage", ""):
            self.assertFalse(self.allowlist.allows(peer), peer)

    def test_no_config_allows_only_loopback_and_the_tailnet(self):
        allowlist = build_cache.Allowlist(None, self.resolve, self.clock)
        self.assertTrue(allowlist.allows("100.64.0.2"))
        self.assertFalse(allowlist.allows("192.168.1.9"))
        missing = build_cache.Allowlist(str(self.config) + ".gone", self.resolve, self.clock)
        self.assertFalse(missing.allows("192.168.1.9"))

    def test_names_resolve_at_most_once_a_minute(self):
        self.allowlist.allows("192.168.1.10")
        self.allowlist.allows("192.168.1.11")
        self.assertEqual(self.lookups, ["192.168.1.9", "box.lan"])
        self.answers["box.lan"] = {"192.168.1.21"}
        self.clock.now = build_cache.REFRESH_SECONDS - 1
        self.assertFalse(self.allowlist.allows("192.168.1.21"))
        self.clock.now = build_cache.REFRESH_SECONDS
        self.assertTrue(self.allowlist.allows("192.168.1.21"))
        self.assertFalse(self.allowlist.allows("192.168.1.20"))
        self.assertEqual(len(self.lookups), 4)


class FakePeerHandler(build_cache.Handler):
    def setup(self):
        super().setup()
        self.client_address = ("192.168.1.77", 40000)


class NodeFixture(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        build_cache.Handler.data_dir = self.tmp.name
        build_cache.Handler.allowlist = build_cache.Allowlist(None)
        self.addCleanup(setattr, build_cache.Handler, "allowlist", build_cache.Allowlist())

    def serve(self, handler):
        server = build_cache.Server("127.0.0.1", 0, handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server.server_address[1]

    def request(self, port, method, body=None, headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        self.addCleanup(connection.close)
        connection.request(method, KEY, body=body, headers=headers or {})
        response = connection.getresponse()
        return response.status, response.read(), response.getheader("Connection")


class NodeSocketTest(NodeFixture):
    def test_a_loopback_peer_writes_and_reads_an_entry(self):
        port = self.serve(build_cache.Handler)
        self.assertEqual(self.request(port, "PUT", b"entry")[0], 200)
        self.assertEqual(self.request(port, "GET")[:2], (200, b"entry"))

    def test_a_disallowed_peer_neither_reads_nor_writes_even_with_a_forwarded_for_header(self):
        Path(self.tmp.name, KEY.rsplit("/", 1)[1]).write_bytes(b"secret")
        port = self.serve(FakePeerHandler)
        spoof = {"X-Forwarded-For": "127.0.0.1", "X-Real-IP": "127.0.0.1"}
        self.assertEqual(self.request(port, "GET", headers=spoof), (403, b"", "close"))
        self.assertEqual(self.request(port, "PUT", b"poison", headers=spoof), (403, b"", "close"))
        self.assertEqual(sorted(os.listdir(self.tmp.name)), [KEY.rsplit("/", 1)[1]])
        self.assertEqual(Path(self.tmp.name, KEY.rsplit("/", 1)[1]).read_bytes(), b"secret")


class AccessLogTest(NodeFixture):
    def setUp(self):
        super().setUp()
        self.lines = queue.Queue()
        patcher = mock.patch.object(build_cache, "log", lambda event, **fields: self.lines.put((event, fields)))
        patcher.start()
        self.addCleanup(patcher.stop)

    def next_line(self):
        return self.lines.get(timeout=5)

    def test_a_get_hit_logs_the_key_status_size_and_peer(self):
        Path(self.tmp.name, KEY_NAME).write_bytes(b"entry")
        self.assertEqual(self.request(self.serve(build_cache.Handler), "GET")[:2], (200, b"entry"))
        self.assertEqual(self.next_line(), ("build_cache_get", {"key": KEY_NAME, "status": 200, "bytes": 5, "peer": "127.0.0.1"}))
        self.assertTrue(self.lines.empty())

    def test_a_get_miss_logs_status_404_and_no_bytes(self):
        self.assertEqual(self.request(self.serve(build_cache.Handler), "GET")[0], 404)
        self.assertEqual(self.next_line(), ("build_cache_get", {"key": KEY_NAME, "status": 404, "bytes": 0, "peer": "127.0.0.1"}))
        self.assertTrue(self.lines.empty())

    def test_a_put_logs_the_key_size_and_peer_once_stored(self):
        self.assertEqual(self.request(self.serve(build_cache.Handler), "PUT", b"entry!")[0], 200)
        self.assertEqual(self.next_line(), ("build_cache_put", {"key": KEY_NAME, "bytes": 6, "peer": "127.0.0.1"}))
        self.assertEqual(Path(self.tmp.name, KEY_NAME).read_bytes(), b"entry!")
        self.assertTrue(self.lines.empty())

    def test_a_refused_peer_logs_only_the_refusal(self):
        self.assertEqual(self.request(self.serve(FakePeerHandler), "GET")[0], 403)
        self.assertEqual(self.next_line(), ("build_cache_peer_refused", {"peer": "192.168.1.77", "method": "GET"}))
        self.assertTrue(self.lines.empty())


if __name__ == "__main__":
    unittest.main()
