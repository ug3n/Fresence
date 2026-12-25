"""Gradle HttpBuildCache node: GET and PUT of /cache/<hex key> over Tailscale and the LAN.

Usage: build-cache.py <bind address>[,<bind address>...] [port] [data dir] [--allow-ssh-config <offload ssh config>].
There is no auth: a peer that is not loopback, on the tailnet or a HostName of the ssh config gets 403 and a closed connection.
Every GET and every stored PUT logs one JSON line (build_cache_get with status, build_cache_put) with key, bytes and peer.
Entries are evicted oldest-read-first past FRESENCE_BUILD_CACHE_GB (default 40).
"""

import argparse
import ipaddress
import json
import os
import re
import shutil
import socket
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

KEY = re.compile(r"^/cache/([0-9a-f]{16,128})$")
MAX_ENTRY = 1 << 30
LIMIT = int(float(os.environ.get("FRESENCE_BUILD_CACHE_GB", "40")) * (1 << 30))
EVICT_SECONDS = 600
REFRESH_SECONDS = 60
ALWAYS_ALLOWED = [ipaddress.ip_network(net) for net in ("127.0.0.0/8", "::1/128", "100.64.0.0/10")]


def log(event, **fields):
    print(json.dumps({"event": event} | fields), file=sys.stderr, flush=True)


def resolve(name):
    try:
        return {info[4][0] for info in socket.getaddrinfo(name, None)}
    except OSError as error:
        log("build_cache_host_unresolved", host=name, error=str(error))
        return set()


class Allowlist:
    def __init__(self, ssh_config=None, resolver=resolve, clock=time.monotonic):
        self.ssh_config = ssh_config
        self.resolver = resolver
        self.clock = clock
        self.lock = threading.Lock()
        self.hosts = set()
        self.resolved_at = None

    def host_names(self):
        if not self.ssh_config:
            return []
        try:
            with open(self.ssh_config) as config:
                return [line.split()[1] for line in config if len(line.split()) > 1 and line.split()[0].lower() == "hostname"]
        except OSError as error:
            log("build_cache_ssh_config_unreadable", path=self.ssh_config, error=str(error))
            return []

    def refreshed(self):
        with self.lock:
            if self.resolved_at is None or self.clock() - self.resolved_at >= REFRESH_SECONDS:
                self.hosts = {ip for name in self.host_names() for ip in self.resolver(name)}
                self.resolved_at = self.clock()
            return self.hosts

    def allows(self, peer):
        try:
            address = ipaddress.ip_address(peer.split("%")[0])
        except ValueError:
            return False
        if address.version == 6 and address.ipv4_mapped:
            address = address.ipv4_mapped
        return any(address in net for net in ALWAYS_ALLOWED) or str(address) in self.refreshed()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    data_dir = ""
    allowlist = Allowlist()

    def log_message(self, *args):
        pass

    def refused(self):
        if self.allowlist.allows(self.client_address[0]):
            return False
        log("build_cache_peer_refused", peer=self.client_address[0], method=self.command)
        self.reply(403, close=True)
        return True

    def key(self):
        return self.path.rsplit("/", 1)[-1]

    def path_for(self):
        match = KEY.match(self.path)
        return os.path.join(self.data_dir, match.group(1)) if match else None

    def reply(self, status, close=False):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        if close:
            self.send_header("Connection", "close")
            self.close_connection = True
        self.end_headers()

    def do_GET(self):
        if self.refused():
            return
        path = self.path_for()
        try:
            source = open(path, "rb") if path else None
        except OSError:
            source = None
        if source is None:
            log("build_cache_get", key=self.key(), status=404, bytes=0, peer=self.client_address[0])
            return self.reply(404)
        with source:
            size = os.fstat(source.fileno()).st_size
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.gradle.build-cache-entry")
            self.send_header("Content-Length", str(size))
            self.end_headers()
            shutil.copyfileobj(source, self.wfile, 1 << 20)
        os.utime(path)
        log("build_cache_get", key=self.key(), status=200, bytes=size, peer=self.client_address[0])

    def do_PUT(self):
        if self.refused():
            return
        path = self.path_for()
        if path is None:
            return self.reply(400, close=True)
        size = int(self.headers.get("Content-Length", "-1"))
        if size < 0 or size > MAX_ENTRY:
            return self.reply(413, close=True)
        fd, temp = tempfile.mkstemp(dir=self.data_dir, prefix=".part-")
        try:
            with os.fdopen(fd, "wb") as out:
                left = size
                while left:
                    chunk = self.rfile.read(min(left, 1 << 20))
                    if not chunk:
                        raise ConnectionError("short body")
                    out.write(chunk)
                    left -= len(chunk)
            os.replace(temp, path)
            log("build_cache_put", key=self.key(), bytes=size, peer=self.client_address[0])
        except Exception:
            if os.path.exists(temp):
                os.unlink(temp)
            self.close_connection = True
            return
        self.reply(200)


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, address, port, handler=Handler):
        self.address_family = socket.AF_INET6 if ":" in address else socket.AF_INET
        super().__init__((address, port), handler)


def evict(data_dir):
    while True:
        entries = []
        for name in os.listdir(data_dir):
            path = os.path.join(data_dir, name)
            try:
                info = os.stat(path)
            except OSError:
                continue
            if name.startswith(".part-"):
                if time.time() - info.st_mtime > 3600:
                    os.unlink(path)
                continue
            entries.append((info.st_mtime, info.st_size, path))
        total = sum(size for _, size, _ in entries)
        for _, size, path in sorted(entries):
            if total <= LIMIT:
                break
            os.unlink(path)
            total -= size
        time.sleep(EVICT_SECONDS)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("addresses")
    parser.add_argument("port", nargs="?", type=int, default=5071)
    parser.add_argument("data_dir", nargs="?", default=os.path.expanduser("~/.local/share/fresence-build-cache"))
    parser.add_argument("--allow-ssh-config")
    args = parser.parse_args()
    Handler.data_dir = args.data_dir
    Handler.allowlist = Allowlist(args.allow_ssh_config)
    os.makedirs(Handler.data_dir, exist_ok=True)
    servers = [Server(address, args.port) for address in args.addresses.split(",")]
    threading.Thread(target=evict, args=(Handler.data_dir,), daemon=True).start()
    for server in servers[1:]:
        threading.Thread(target=server.serve_forever, daemon=True).start()
    servers[0].serve_forever()


if __name__ == "__main__":
    main()
