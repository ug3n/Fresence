import hashlib, json, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PACKS = ROOT / "../../ui/screens/src/commonMain/kotlin/app/fresence/ui/BuiltinPacks.kt"
OUT = Path(sys.argv[1]) / "art"
SHRINK_ABOVE = 400 * 1024
SHRUNK_WIDTH = 360
FETCH_WORKERS = 8


def pack_urls():
    src = PACKS.read_text()
    consts = dict(re.findall(r'private const val (\w+) = "([^"]+)"', src))
    def resolve(v):
        return re.sub(r"\$(\w+)", lambda m: consts[m.group(1)], v)
    return [resolve(consts[n]) for n in dict.fromkeys(re.findall(r"\bART_\w+", src)) if n in consts]


def shrink(path):
    webp = path.with_suffix(".webp")
    subprocess.run(["magick", str(path), "-coalesce", "-resize", f"{SHRUNK_WIDTH}x>", "-loop", "0", "-quality", "50", "-define", "webp:method=4", str(webp)], check=True)
    path.unlink()
    return webp


def fetch(url):
    ext = ".gif" if ".gif" in url.split("?")[0] else ".jpg"
    stem = hashlib.sha1(url.encode()).hexdigest()[:12]
    dest = next((p for p in OUT.glob(stem + ".*") if p.suffix != ".part"), None)
    if dest:
        return dest
    dest = OUT / (stem + ext)
    part = OUT / (stem + ".part")
    try:
        subprocess.run(["curl", "-fsSL", "-A", "Mozilla/5.0", "-o", str(part), url], check=True)
    except subprocess.CalledProcessError:
        part.unlink(missing_ok=True)
        print(f"art_fetch_failed url={url}", file=sys.stderr)
        return None
    part.rename(dest)
    return shrink(dest) if dest.stat().st_size > SHRINK_ABOVE else dest


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    urls = pack_urls()
    if not urls:
        sys.exit(f"art_urls_missing file={PACKS}")
    with ThreadPoolExecutor(FETCH_WORKERS) as pool:
        files = list(pool.map(fetch, urls))
    for stale in set(OUT.iterdir()) - set(files):
        stale.unlink()
    mapping = {url: f"art/{dest.name}" for url, dest in zip(urls, files) if dest}
    (OUT.parent / "art.json").write_text(json.dumps(mapping, indent=1))


main()
