"""The Android emulator or a phone as a device of tools/run/paths, instance P, with a packaged desktop L as its other side.
Rows that name it run under
`ANDROID_SERIAL=emulator-5564 tools/run/android hold -- tools/run/paths run <row>`; without ANDROID_SERIAL there is no P or L.

The app is the githubDev APK (release code, R8, debug signature) with the app id app.fresence.dev.paths and the stand as
its server; a phone reaches it through the relay on DEV_PHONE_RELAY_PORT (the server port + 1), which the install starts
and leaves running. An app that is missing, or was not installed by this checkout for this server, is built and
installed; uninstall it to take new code. Only a phone behind the relay has it launched by the install, so elsewhere an
install registers no account. Shots are full size (OCR misses button labels on smaller ones); row coordinates are
written for a 1080 wide screen and scaled to the real one. state is the accessibility tree: it stands in for the local
API, which a phone does not have.
"""
import json
import os
import re
import shlex
import signal
import subprocess
from functools import cached_property
from pathlib import Path

APP_ID = "app.fresence.dev.paths"
ROW_WIDTH = 1080
# Not A or B: a desktop-only run of another checkout holds those displays.
DESKTOP_DISPLAY = 43
ACTIVITY = f"{APP_ID}/app.fresence.FresenceActivity"
KEYS = {"Return": "ENTER", "Escape": "BACK", "BackSpace": "DEL"}
LOG_LEVELS = {"W": "warn", "E": "error", "F": "error"}
APP_TAGS = ("fresence", "AndroidRuntime")
LOG_LINE = re.compile(r"^(?P<time>\S+ \S+)\s+\d+\s+\d+ (?P<level>\w) (?P<rest>.*)$")


class Android:
    def __init__(self, serial, sh, failed, root, port):
        self.sh, self.failed, self.root = sh, failed, root
        remote = os.environ.get("DEV_SERVER_ORIGIN")
        self.origin = remote or f"http://10.0.2.2:{port}"
        relay_port = os.environ.get("DEV_PHONE_RELAY_PORT") or str(int(port) + 1)
        self.proxy = "" if remote or serial.startswith("emulator-") else f"127.0.0.1:{relay_port}"
        self.env = {"ANDROID_SERIAL": serial, "APP_ID": APP_ID, "DEV_SERVER_PORT": port,
                    "DEV_SERVER_PROJECT": "fresence-paths", "DEV_PHONE_RELAY_PORT": relay_port}
        self.apk = root / "unsynced/app/build/androidApp/outputs/apk/github/dev/androidApp-github-dev.apk"
        self.out = root / "unsynced/android/paths"
        self.marker = self.out / f"installed-{serial}"
        self.relay_pid = root / "unsynced/android/relay.pid"
        self.since = None
        self.cut = False

    def tool(self, *args, check=True):
        return self.sh(self.root / "tools/run/android", *args, check=check, env=self.env)

    def adb(self, *args, check=True):
        return self.tool("adb", *args, check=check)

    def shell(self, *args, check=True):
        return self.adb("shell", shlex.join(args), check=check)

    def installed(self):
        return f"package:{APP_ID}\n" in self.shell("pm", "list", "packages", APP_ID)

    @cached_property
    def scale(self):
        return int(re.findall(r"size: (\d+)x", self.shell("wm", "size"))[-1]) / ROW_WIDTH

    def install(self):
        self.sh(self.root / "tools/build/gradle", "-q", ":androidApp:assembleGithubDev", "-PreleaseVersionName=99.0.0",
                f"-PdevIdSuffix={APP_ID.removeprefix('app.fresence.dev')}", f"-PserverOrigin={self.origin}",
                f"-PdevProxy={self.proxy}", env=self.env)
        config = self.root / "unsynced/app/build/androidApp/generated/source/buildConfig/github/dev/app/fresence/BuildConfig.java"
        text = config.read_text() if config.exists() else ""
        wanted = (f'SERVER_ORIGIN = "{self.origin}"', f'APPLICATION_ID = "{APP_ID}"', f'DEV_PROXY = "{self.proxy}"')
        if not all(line in text for line in wanted):
            raise self.failed(f"the built APK is not {APP_ID} for {self.origin}, not installing it")
        if self.proxy:
            # Starts the relay, and launches the app, which registers an account.
            self.tool("install", self.apk)
        else:
            # Over an installed app the package-replaced receiver would start it.
            if self.installed():
                self.shell("pm", "uninstall", APP_ID)
            self.adb("install", self.apk)
        self.out.mkdir(parents=True, exist_ok=True)
        self.marker.write_text(self.install_stamp())

    def install_stamp(self):
        updated = re.search(r"lastUpdateTime=(.+)", self.shell("dumpsys", "package", APP_ID))
        return f"{self.origin} {self.proxy} {updated[1] if updated else ''}\n"

    # An app left by a run against another server would register its accounts there.
    def current(self):
        return self.installed() and self.marker.exists() and self.marker.read_text() == self.install_stamp()

    def start(self, *link):
        if not self.current():
            self.install()
        self.mark_log()
        if link:
            self.open(link[0])
        else:
            self.shell("am", "start", "-W", "-n", ACTIVITY)

    def stop(self):
        self.shell("am", "force-stop", APP_ID)

    def wipe(self):
        # An install may launch the app, so it comes before the clear for the next start to be the first one.
        if not self.current():
            self.install()
        self.shell("pm", "clear", APP_ID)
        self.net("on")
        # Notification access outlives the clear, and a fresh app has none.
        self.shell("cmd", "notification", "disallow_listener",
                   f"{APP_ID}/app.fresence.platform.collect.MediaNotificationListenerService")
        self.since = None

    def net(self, state):
        # Over a wireless adb link this would cut the harness itself.
        if state == "off" and (":" in self.env["ANDROID_SERIAL"] or "_adb-tls-connect" in self.env["ANDROID_SERIAL"]):
            raise self.failed("net off needs the emulator or a USB phone")
        if state == "off":
            self.cut = True
            self.freeze_relay(signal.SIGSTOP)
        for radio in ("wifi", "data"):
            self.shell("svc", radio, {"on": "enable", "off": "disable"}[state])
        if state == "on":
            self.freeze_relay(signal.SIGCONT)
            self.cut = False

    def kill(self):
        self.shell("am", "stop-app", APP_ID)

    # adb reverse carries the relay over USB, past the radios. A stopped relay is a silent loss: the connections stay
    # open and no byte moves, so only the server's silence timeout ends the stream.
    def freeze_relay(self, sig):
        if not self.proxy:
            return
        pid = int(self.relay_pid.read_text()) if self.relay_pid.exists() else 0
        cmdline = Path(f"/proc/{pid}/cmdline")
        if pid and cmdline.exists() and b"connect-relay.py" in cmdline.read_bytes():
            os.kill(pid, sig)
        elif sig == signal.SIGSTOP:
            raise self.failed("no relay of this checkout to cut; uninstall the app so the install starts one")

    def release(self):
        if self.cut:
            self.net("on")

    def open(self, link):
        # By component: the manifest claims https links of production and fresence:, not the stand's http ones.
        # A fresence: link goes through the manifest's filter; -p keeps another installed build out of it.
        target = ["-p", APP_ID] if link.startswith("fresence:") else ["-n", ACTIVITY]
        self.shell("am", "start", "-a", "android.intent.action.VIEW", "-d", link, *target)

    def shot(self, path):
        png = subprocess.run([self.root / "tools/run/android", "adb", "exec-out", "screencap", "-p"], cwd=self.root,
                             env={**os.environ, **self.env}, capture_output=True, timeout=60, check=False).stdout
        if not png.startswith(b"\x89PNG"):
            raise self.failed("no screenshot from the emulator")
        path.write_bytes(png)

    def tap(self, x, y):
        self.shell("input", "tap", str(x), str(y))

    def hold(self, x, y):
        self.shell("input", "swipe", str(x), str(y), str(x), str(y), "900")

    def drag(self, x1, y1, x2, y2):
        self.shell("input", "swipe", x1, y1, x2, y2, "600")

    def dnd(self, mode):
        self.shell("cmd", "notification", "set_dnd", mode)

    # The stub player of `tools/run/android music` sets the artist only, its titles are "Track N": the next track is
    # another artist. That command also grants notification access, so a row asks for it in the app first.
    def music(self, artist, title=""):
        self.tool("music", artist, *([] if artist == "stop" else ["--every", "3600"]))

    def type(self, text):
        self.shell("input", "text", text.replace(" ", "%s"))

    def key(self, *keys):
        for key in keys:
            self.shell("input", "keyevent", f"KEYCODE_{KEYS.get(key, key.upper())}")

    def clipboard(self):
        return self.ui("--clipboard").strip()

    def ui(self, *args):
        return self.sh("uv", "run", "--quiet", "--script", self.root / "tools/run/android-ui.py", *args, env=self.env)

    def state(self):
        return json.dumps(self.ui().splitlines(), ensure_ascii=False)

    def mark_log(self):
        if not self.since:
            self.since = self.shell("date", "+%m-%d %H:%M:%S.000").strip()

    def dump_log(self):
        self.mark_log()
        uid = re.search(rf"package:{re.escape(APP_ID)} uid:(\d+)", self.shell("pm", "list", "packages", "-U", APP_ID))
        raw = self.adb("logcat", "-d", "-v", "threadtime", f"--uid={uid[1]}", "-T", self.since) if uid else ""
        lines = []
        for line in raw.splitlines():
            if match := LOG_LINE.match(line):
                level = LOG_LEVELS.get(match["level"]) if match["rest"].startswith(APP_TAGS) else None
                lines.append(f"{level} {match['time']} {match['rest']}" if level else line)
            else:
                lines.append(line)
        self.out.mkdir(parents=True, exist_ok=True)
        path = self.out / "app.log"
        path.write_text("\n".join(lines) + "\n")
        return path

    log = property(dump_log)
    core_log = property(dump_log)


def devices(sh, failed, root, port, desktop):
    serial = os.environ.get("ANDROID_SERIAL", "")
    if not serial:
        return {}
    return {"P": Android(serial, sh, failed, root, port), "L": desktop(DESKTOP_DISPLAY)}
