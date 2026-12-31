"""The Windows 11 guest of tools/run/win as a device of tools/run/paths, instance W, with a packaged desktop D as its
other side. Rows that name it run under `PATHS_WINDOWS=1 tools/run/paths run w`; without the variable there is no W or D.

The guest runs what the real installer put there. It needs one `DEV_SERVER_PORT=18150 tools/run/win install` first:
wipe uninstalls, then runs the built installer again, and every start proves the cfg of each installed launcher points at
the stand. The guest has no local API, so there is no state verb.
"""
import os
import re
import time

# Not A, B or L: other runs on this machine hold those displays.
DESKTOP_DISPLAY = 44
LOG_TAIL = "4000"
APP = r"$env:LOCALAPPDATA\Programs\Fresence"
CFGS = APP + r"\desktop\app\Fresence*.cfg"
PROCESSES = "Get-Process Fresence, FresenceTray, fresence-helper -EA 0"
# The pointer outlives the app: left over a control of the next launch, its tooltip hides text from OCR.
BARE_WALLPAPER = (1100, 400)
# An agent of an earlier install keeps running in the guest and holds these two, so wipe cannot remove them.
FOREIGN_LEFTOVERS = {r"\AppData\Local\Programs\Fresence\fresencew.exe", r"\AppData\Local\fresence\fresence.log"}
LEFTOVERS = (rf"Get-ChildItem -Recurse -File -Force {APP}, $env:LOCALAPPDATA\fresence, $env:APPDATA\fresence -EA 0 | "
             "ForEach-Object FullName; cmdkey /list | Select-String fresence | ForEach-Object Line")
KEYS = {"Return": "ret", "Escape": "esc", "BackSpace": "backspace", "Tab": "tab", "space": "spc"}
CHARS = {" ": "spc", "-": "minus", ".": "dot"}
FFMPEG = r"C:\Users\Docker\ffmpeg.exe"
TRACKS = r"C:\Users\Docker\fresence-tracks"
PLAYER_PROCESS = "Microsoft.Media.Player"
PLAYER_OPENS_SECONDS = 8
PLAYER_MINIMIZE_BUTTON = (732, 48)
TIMESTAMP = re.compile(r"\d{4}-\d\d-\d\dT")
LEVEL = re.compile(r"(?m)^(\d{4}-\S+) (warn|error)\b")


class Windows:
    def __init__(self, sh, failed, root, port):
        self.sh, self.failed, self.root = sh, failed, root
        self.origin = f"http://10.0.2.2:{port}"
        self.env = {"DEV_SERVER_PORT": port}
        self.out = root / "unsynced/main-paths/windows"

    def tool(self, *args, check=True):
        return self.sh(self.root / "tools/run/win", *args, check=check, env=self.env)

    def guest(self, script):
        return self.tool("ssh", script).replace("\r", "")

    def prove_origin(self):
        options = self.guest(f"Get-ChildItem {CFGS} | ForEach-Object {{ $_.Name; "
                             "Select-String -Path $_ -Pattern 'fresence\\.(origin|devRelease)' | ForEach-Object Line }")
        lines = options.splitlines()
        cfgs = [line for line in lines if line.endswith(".cfg")]
        if "Fresence.cfg" not in cfgs or lines.count(f"java-options=-Dfresence.origin={self.origin}") != len(cfgs):
            raise self.failed(f"an installed launcher does not point at {self.origin}: {options.strip()!r}")
        self.out.mkdir(parents=True, exist_ok=True)
        (self.out / "origin.txt").write_text(options)

    def start(self, *link):
        self.prove_origin()
        self.tool("run")
        if link:
            self.open(link[0])

    def stop(self):
        self.tool("link", "--quit")
        self.guest(f"foreach ($i in 1..20) {{ if (-not ({PROCESSES})) {{ exit 0 }}; Start-Sleep -Milliseconds 500 }}; "
                   f"'fresence still ran 10 s after --quit' ; {PROCESSES} | Stop-Process -Force")

    def wipe(self):
        try:
            self.tool("wipe")
        except self.failed:
            pass
        self.require_clean()
        self.tool("update")
        self.tap(*BARE_WALLPAPER)

    def require_clean(self):
        left = [line for line in self.guest(LEFTOVERS).splitlines() if line.strip()]
        self.out.mkdir(parents=True, exist_ok=True)
        (self.out / "wipe-left.txt").write_text("".join(f"{line}\n" for line in left))
        ours = [line for line in left if not any(line.endswith(name) for name in FOREIGN_LEFTOVERS)]
        if ours:
            raise self.failed(f"wipe left {ours[:5]}")

    def open(self, link):
        self.tool("link", link)

    def shot(self, path):
        self.tool("shot", path)
        if not path.exists():
            raise self.failed("no screenshot from the guest")

    def tap(self, x, y):
        self.tool("click", str(x), str(y))

    def hold(self, x, y):
        self.drag(x, y, x, y)

    def drag(self, x1, y1, x2, y2):
        self.tool("drag", str(x1), str(y1), str(x2), str(y2))

    def scroll(self, x, y, clicks):
        self.tool("scroll", x, y, clicks, "v")

    def type(self, text):
        keys = []
        for char in text:
            if not (char.isascii() and char.isalnum()) and char not in CHARS:
                raise self.failed(f"no qemu key for {char!r}")
            keys.append(CHARS.get(char) or (f"shift-{char.lower()}" if char.isupper() else char))
        self.tool("key", *keys)

    def key(self, *keys):
        self.tool("key", *[KEYS.get(key, key.lower().replace("+", "-")) for key in keys])

    def clipboard(self):
        lines = self.tool("clip").strip().splitlines()
        return lines[-1] if lines else ""

    def dump_log(self):
        text = self.tool("logs", LOG_TAIL)
        # desktop.log is the captured output: only its lines without a timestamp are not in the core log already.
        raw = [line for line in self.guest(rf"Get-Content $env:LOCALAPPDATA\fresence\desktop.log -EA 0").splitlines()
               if line and not TIMESTAMP.match(line)]
        self.out.mkdir(parents=True, exist_ok=True)
        path = self.out / "app.log"
        # paths looks for the level at the start of a line, the core log puts its timestamp there.
        path.write_text(LEVEL.sub(r"\2 \1", text.replace("\r", "")) + "\n".join(raw))
        return path

    log = property(dump_log)
    core_log = property(dump_log)

    def state(self):
        raise self.failed("no local API on Windows")

    def dnd(self, mode):
        raise self.failed("do not disturb is not driven on Windows")

    def music(self, artist, title=""):
        if artist == "stop":
            self.guest(f"Stop-Process -Name {PLAYER_PROCESS} -Force -EA 0; exit 0")
            return
        if not (artist.isalnum() and title.isalnum()):
            raise self.failed(f"artist and title must be one plain word each: {artist!r} {title!r}")
        track = rf"{TRACKS}\{artist}-{title}.mp3"
        self.guest(f"New-Item -ItemType Directory -Force {TRACKS} | Out-Null; & {FFMPEG} -loglevel error -y "
                   f"-f lavfi -i anullsrc -t 600 -metadata artist={artist} -metadata title={title} {track}")
        self.tool("itrun", f'start "" "{track}"')
        # The player opens over the app: the taps and shots of the next steps are the app's.
        time.sleep(PLAYER_OPENS_SECONDS)
        self.tap(*PLAYER_MINIMIZE_BUTTON)


def devices(sh, failed, root, port, desktop):
    if os.environ.get("PATHS_WINDOWS") != "1":
        return {}
    return {"W": Windows(sh, failed, root, port), "D": desktop(DESKTOP_DISPLAY)}
