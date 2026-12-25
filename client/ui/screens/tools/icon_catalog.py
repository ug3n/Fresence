# /// script
# dependencies = ["fonttools"]
# ///
"""Builds composeResources/files/icons.tsv: Material Symbols names present in the bundled font,
most popular first, one "name<TAB>tags" line each. Run: uv run client/ui/screens/tools/icon_catalog.py"""
import json
from collections import Counter
import urllib.request
from pathlib import Path

from fontTools.ttLib import TTFont

RESOURCES = Path(__file__).resolve().parents[1] / "src/commonMain/composeResources"
FONTS = Path(__file__).resolve().parents[3] / "ui/design/src/commonMain/composeResources/font"
MAX_TAGS = 10
COMMON_WORD_SHARE = 0.05
METADATA_URL = "https://fonts.google.com/metadata/icons?key=material_symbols&incomplete=true"


def font_ligatures(path: Path) -> set[str]:
    names = set()
    for lookup in TTFont(path)["GSUB"].table.LookupList.Lookup:
        for sub in lookup.SubTable:
            sub = getattr(sub, "ExtSubTable", sub)
            for ligatures in getattr(sub, "ligatures", {}).values():
                names.update(lig.LigGlyph for lig in ligatures)
    return names


def main() -> None:
    present = font_ligatures(FONTS / "material_symbols_rounded.ttf")
    raw = urllib.request.urlopen(METADATA_URL).read().decode().split("\n", 1)[1]
    icons = [i for i in json.loads(raw)["icons"] if i["name"] in present and "Material Symbols Rounded" not in i["unsupported_families"]]
    icons.sort(key=lambda i: (-i["popularity"], i["name"]))
    words_of = {i["name"]: {w for tag in i["tags"] for w in tag.lower().split()} - set(i["name"].split("_")) for i in icons}
    frequency = Counter(w for words in words_of.values() for w in words)
    noisy = {w for w, n in frequency.items() if n > len(icons) * COMMON_WORD_SHARE}
    lines = []
    for icon in icons:
        words = sorted(words_of[icon["name"]] - noisy, key=lambda w: (frequency[w], w))[:MAX_TAGS]
        lines.append(f'{icon["name"]}\t{" ".join(words)}')
    (RESOURCES / "files/icons.tsv").write_text("\n".join(lines) + "\n")


main()
