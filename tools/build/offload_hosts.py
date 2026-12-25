"""Offload hosts that join through the board.

An invitation opens a listener on the LAN address; the person opens the link, runs tools/build/offload.d/join.ps1 and the script
registers the machine with the token, which makes it a host at once. The link never expires, every "Add host" shows the same one.
The listener serves only that page, the scripts and the public key.
tools/build/offload.sh reads the result: every Host block of the ssh config is a host.
"""

import hashlib
import http.server
import json
import os
import pathlib
import re
import secrets
import shlex
import socket
import socketserver
import subprocess
import sys
import threading
import time

SETUP = pathlib.Path(__file__).resolve().parent / "offload.d"
INVITE_PORT = int(os.environ.get("FRESENCE_OFFLOAD_INVITE_PORT", 8791))
REQUEST_TIMEOUT_S = 10
LISTEN_RETRY_S = 2
# ssh appends 17 characters to a ControlPath and a unix socket path is limited to 104.
CONTROL_DIR = os.environ.get("XDG_RUNTIME_DIR") or "/tmp"
CONTROL_PERSIST_S = 120
NAME_MAX = 20
# A joined PC belongs to someone who switches it off; tools/build/offload.sh (host_opportunistic) reads the same line.
OPPORTUNISTIC_MARK = "# opportunistic"
OPPORTUNISTIC_LINE = re.compile(rf"(?m)^[ \t]*{OPPORTUNISTIC_MARK}[ \t]*$")
USER = re.compile(r"[a-z_][a-z0-9_-]*")
HOST_KEY = re.compile(r"ssh-ed25519 [A-Za-z0-9+/=]+")
BASE_PLACEHOLDER = "@BASE@"
TEXT_TEMPLATES = ("join.ps1", "join-mac.sh", "join-linux.sh", "join.html")
CHECKED_TEMPLATES = ("join.ps1", "join-mac.sh", "join-linux.sh")
# join.ps1 and join-linux.sh check every other file they fetch against these, so the hash shown on the board covers all of them.
CHECKED = {
    "@SHA_TOGGLE@": "toggle.ps1", "@SHA_UNINSTALL@": "uninstall.ps1", "@SHA_HOST_SETUP@": "host-setup.sh", "@SHA_KEY@": "key.pub",
    "@SHA_TRAY@": "tray.ps1", "@SHA_ICON_OFF@": "tray-off.ico", "@SHA_ICON_IDLE@": "tray-idle.ico", "@SHA_ICON_WORKING@": "tray-working.ico",
    "@SHA_STATS@": "stats.sh", "@SHA_TRAY_LINUX@": "tray-linux.py",
    "@SHA_SVG_OFF@": "tray-off.svg", "@SHA_SVG_IDLE@": "tray-idle.svg", "@SHA_SVG_WORKING@": "tray-working.svg",
}
# `fresence-offload update` on a Linux host takes join-linux.sh only with this signature by the offload key.
SIGNED = {"join-linux.sh.sig": "join-linux.sh"}
SIGNATURE_NAMESPACE = "fresence-offload-update"
SERVED = {
    "join.ps1": "attachment", "toggle.ps1": "attachment", "uninstall.ps1": "attachment", "tray.ps1": "attachment",
    "tray-off.ico": "attachment", "tray-idle.ico": "attachment", "tray-working.ico": "attachment",
    "host-setup.sh": "inline", "stats.sh": "inline", "key.pub": "inline", "join-mac.sh": "inline",
    "join-linux.sh": "attachment", "tray-linux.py": "inline",
    "tray-off.svg": "attachment", "tray-idle.svg": "attachment", "tray-working.svg": "attachment",
}
DIAG_TIMEOUT_S = 45
CONNECT_TIMEOUT_S = 3
LOG_MAX_BYTES = 1_000_000


def lan_address():
    if address := os.environ.get("FRESENCE_OFFLOAD_LAN_IP"):
        return address
    return source_address("192.0.2.1")


def source_address(destination):
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        probe.connect((destination, 9))
        return probe.getsockname()[0]


def opportunistic_names(config_text):
    return {block.split()[1] for block in re.split(r"(?m)^(?=Host )", config_text) if block.startswith("Host ") and OPPORTUNISTIC_LINE.search(block)}


def offload_dir():
    script = '. "$ROOT/tools/build/offload.sh" && printf %s "$OFFLOAD_DIR"'
    env = {**os.environ, "ROOT": str(SETUP.parents[2])}
    return subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True, check=True).stdout


def write_atomic(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(text)
    os.replace(temporary, path)


class Hosts:
    def __init__(self, state_dir, primary):
        self.dir = pathlib.Path(state_dir)
        self.primary = primary
        self.config = self.dir / "offload-ssh-config"
        self.known = self.dir / "offload_known_hosts"
        self.key = self.dir / "offload_key"
        self.logs = self.dir / "offload-logs"
        self.waiting = self.dir / "offload-pending.json"
        self.invites = self.dir / "offload-invites.json"
        self.lock = threading.RLock()
        self.server = None
        self.address = None
        try:
            saved = json.loads(self.invites.read_text())
        except (OSError, ValueError):
            saved = []
        # An older file maps token to expiry; its links stay valid, the newest first.
        if isinstance(saved, dict):
            saved = sorted(saved, key=saved.get, reverse=True)
        self.tokens = [t for t in saved if isinstance(t, str)] if isinstance(saved, list) else []

    # The port can still be held for a moment by the board being replaced, so a failed bind is retried until it holds.
    def serve(self):
        if not self.tokens:
            return
        try:
            self.listen()
        except OSError as error:
            print(f"offload_invite_listen_failed port={INVITE_PORT} error={error!r}", file=sys.stderr, flush=True)
            threading.Thread(target=self.listen_until_bound, daemon=True).start()

    def listen_until_bound(self):
        while True:
            time.sleep(LISTEN_RETRY_S)
            try:
                return self.listen()
            except OSError:
                pass

    def public_key(self):
        if not self.key.exists():
            self.dir.mkdir(parents=True, exist_ok=True)
            subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "fresence-offload", "-f", str(self.key)], check=True)
        return self.key.with_suffix(".pub").read_text()

    def blocks(self):
        text = self.config.read_text() if self.config.exists() else ""
        return [b for b in re.split(r"(?m)^(?=Host )", text) if b.strip()]

    @staticmethod
    def fields(block):
        return {line.split()[0]: line.split(None, 1)[1].strip().strip('"') for line in block.splitlines() if len(line.split(None, 1)) == 2}

    def hosts(self):
        with self.lock:
            found = []
            for block in self.blocks():
                fields = self.fields(block)
                found.append({"name": fields["Host"], "address": fields.get("HostName"), "user": fields.get("User"), "port": fields.get("Port"),
                              "opportunistic": OPPORTUNISTIC_LINE.search(block) is not None})
            return found

    def opportunistic(self):
        with self.lock:
            return opportunistic_names(self.config.read_text() if self.config.exists() else "")

    def known_lines(self):
        return self.known.read_text().splitlines() if self.known.exists() else []

    def add(self, name, address, user, port, host_key):
        block = (f"Host {name}\n  {OPPORTUNISTIC_MARK}\n  HostName {address}\n  User {user}\n  Port {port}\n  IdentityFile \"{self.key}\"\n  IdentitiesOnly yes\n"
                 f"  BatchMode yes\n  ConnectTimeout {CONNECT_TIMEOUT_S}\n  ProxyCommand python3 \"{SETUP / 'mss-proxy.py'}\" %h %p {CONNECT_TIMEOUT_S}\n  ServerAliveInterval 30\n  ServerAliveCountMax 4\n"
                 f"  StrictHostKeyChecking yes\n  UserKnownHostsFile \"{self.known}\"\n"
                 f"  ControlMaster auto\n  ControlPath {CONTROL_DIR}/fresence-offload-%C\n  ControlPersist {CONTROL_PERSIST_S}\n")
        with self.lock:
            entry = f"[{address}]:{port}"
            known = [line for line in self.known_lines() if not line.startswith(entry + " ")]
            write_atomic(self.known, "\n".join(known + [f"{entry} {host_key}"]) + "\n")
            kept = [b for b in self.blocks() if b.split()[1] != name and self.endpoint(b) != (address, str(port))]
            write_atomic(self.config, "".join(kept) + block)

    def endpoint(self, block):
        fields = self.fields(block)
        return fields["HostName"], fields["Port"]

    def remove(self, name):
        with self.lock:
            blocks = self.blocks()
            gone = [b for b in blocks if b.split()[1] == name]
            if not gone:
                return False
            kept = [b for b in blocks if b.split()[1] != name]
            write_atomic(self.config, "".join(kept))
            address, port = self.endpoint(gone[0])
            if not any(self.endpoint(b) == (address, port) for b in kept):
                write_atomic(self.known, "\n".join(line for line in self.known_lines() if not line.startswith(f"[{address}]:{port} ")) + "\n")
            return True

    def save_join_log(self, token, address, body):
        if token not in self.tokens or len(body) > LOG_MAX_BYTES:
            return False
        self.logs.mkdir(parents=True, exist_ok=True)
        (self.logs / f"join-{address}-{int(time.time())}.log").write_bytes(body)
        return True

    def diagnose(self, name):
        if name not in [h["name"] for h in self.hosts()]:
            return None
        command = ["ssh", "-F", str(self.config), name, f"bash -s -- {shlex.quote(offload_dir())}"]
        try:
            run = subprocess.run(command, input=(SETUP / "diag.sh").read_text(), capture_output=True, text=True, timeout=DIAG_TIMEOUT_S)
            report = run.stdout + run.stderr
        except subprocess.TimeoutExpired:
            report = f"{name} did not answer in {DIAG_TIMEOUT_S} s\n"
        self.logs.mkdir(parents=True, exist_ok=True)
        (self.logs / f"{name}.txt").write_text(report)
        uploaded = sorted(self.logs.glob("join-*.log"), reverse=True)
        return report + "\n=== join logs uploaded by the script\n" + "\n".join(str(p) for p in uploaded) + "\n"

    def slug(self, name):
        slug = re.sub(r"[^a-z0-9-]+", "-", name.lower()).strip("-")[:NAME_MAX] or "pc"
        return slug + "-pc" if slug == self.primary else slug

    def free_name(self, name, address):
        taken = {h["name"]: h["address"] for h in self.hosts()}
        candidate, number = name, 1
        while taken.get(candidate, address) != address:
            number += 1
            candidate = f"{name}-{number}"
        return candidate

    def register(self, token, address, body):
        with self.lock:
            if token not in self.tokens:
                return None
            try:
                data = json.loads(body)
                user, port, host_key = data["user"], int(data["port"]), data["hostKey"]
                name = self.slug(str(data["name"]))
            except (ValueError, KeyError, TypeError):
                return None
            if not (USER.fullmatch(user) and HOST_KEY.fullmatch(host_key) and 0 < port < 65536):
                return None
            name = self.free_name(name, address)
            self.add(name, address, user, port, host_key)
            return name

    # The board restarts itself on every edit in dev/board, so links live in a file and the listener comes back with it.
    def listen(self):
        with self.lock:
            if self.server:
                return
            self.address = lan_address()
            server = socketserver.ThreadingTCPServer((self.address, INVITE_PORT), self.handler(), bind_and_activate=False)
            server.allow_reuse_address = True
            server.daemon_threads = True
            try:
                server.server_bind()
                server.server_activate()
            except OSError:
                server.server_close()
                raise
            self.server = server
            threading.Thread(target=server.serve_forever, daemon=True).start()

    def invite(self):
        with self.lock:
            self.public_key()
            self.listen()
            if not self.tokens:
                self.tokens.append(secrets.token_urlsafe(16))
                write_atomic(self.invites, json.dumps(self.tokens))
            return self.link(self.tokens[0])

    def active(self):
        with self.lock:
            if not self.tokens or not self.address:
                return None
            token = self.tokens[0]
            base = self.link(token).rstrip("/")
            return {"link": self.link(token),
                    "sha256": hashlib.sha256(self.served("join.ps1", base)).hexdigest(),
                    "sha256Linux": hashlib.sha256(self.served("join-linux.sh", base)).hexdigest()}

    def link(self, token):
        return f"http://{self.address}:{INVITE_PORT}/j/{token}/"

    def digest(self, name):
        data = self.public_key().encode() if name == "key.pub" else (SETUP / name).read_bytes()
        return hashlib.sha256(data).hexdigest()

    def served(self, file, base):
        if file == "key.pub":
            return self.public_key().encode()
        data = (SETUP / file).read_bytes()
        if file not in TEXT_TEMPLATES:
            return data
        text = data.decode()
        if file in CHECKED_TEMPLATES:
            for placeholder, name in CHECKED.items():
                text = text.replace(placeholder, self.digest(name))
        return text.replace(BASE_PLACEHOLDER, base).encode()

    def signature(self, file, base):
        self.public_key()
        result = subprocess.run(["ssh-keygen", "-q", "-Y", "sign", "-f", str(self.key), "-n", SIGNATURE_NAMESPACE],
                                input=self.served(file, base), capture_output=True, check=True)
        return result.stdout

    def handler(self):
        hosts = self

        class Handler(http.server.BaseHTTPRequestHandler):
            timeout = REQUEST_TIMEOUT_S

            def route(self):
                match = re.fullmatch(r"/j/([\w-]+)/([\w.-]*)", self.path)
                if not match or match[1] not in hosts.tokens:
                    return None, None
                return match[1], match[2]

            def reply(self, body, content_type, disposition=None, status=200):
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                self.send_header("Content-Length", str(len(body)))
                if disposition:
                    self.send_header("Content-Disposition", disposition)
                self.end_headers()
                self.wfile.write(body)

            def refuse(self):
                self.reply(b"refused", "text/plain", status=403)

            def do_GET(self):
                token, file = self.route()
                if token is None:
                    return self.reply(b"unknown link", "text/plain", status=404)
                base = hosts.link(token).rstrip("/")
                if file == "":
                    return self.reply(hosts.served("join.html", base), "text/html; charset=utf-8")
                if file in SERVED:
                    return self.reply(hosts.served(file, base), "text/plain; charset=utf-8", f'{SERVED[file]}; filename="{file}"')
                if file in SIGNED:
                    return self.reply(hosts.signature(SIGNED[file], base), "text/plain; charset=utf-8")
                self.reply(b"not found", "text/plain", status=404)

            def do_POST(self):
                token, file = self.route()
                try:
                    length = int(self.headers.get("Content-Length", ""))
                except ValueError:
                    length = -1
                if token is None or not 0 <= length <= LOG_MAX_BYTES:
                    return self.refuse()
                body = self.rfile.read(length)
                if file == "log" and hosts.save_join_log(token, self.client_address[0], body):
                    return self.reply(b"ok", "text/plain")
                if file == "register" and (name := hosts.register(token, self.client_address[0], body)):
                    return self.reply(json.dumps({"name": name}).encode(), "application/json")
                self.refuse()

            def log_message(self, *args):
                pass

        return Handler
