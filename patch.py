#!/usr/bin/env python3
# Numeron Vuorovahti - Punaisten sävyjen rauhoitus kauttaaltaan kaikilla teemoilla (patch.py)
#
# Korvaa räikeät/hyökkäävät punaiset (#DC2626, #B91C1C, #EF4444, #FF0000 jne.)
# hillitymmillä, murretuilla punaisen sävyillä kaikissa Kotlin- ja XML-resurssitiedostoissa,
# jotta Ulos-napit, Tallenna/Poista-painikkeet, hylätyt toiveet ja arkipyhät sointuvat
# leimausmerkintöjen rauhalliseen tyyliin kaikilla teemoilla (tumma, AMOLED, vaalea).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

# Räikeä punainen -> rauhallinen murrettu punainen (case-insensitive)
COLOR_MAP = {
    "#FF0000": "#B84A4A",
    "#F44336": "#C45656",
    "#EF4444": "#C95B5B",
    "#E53935": "#B84A4A",
    "#DC2626": "#B84A4A",
    "#D32F2F": "#AD4343",
    "#C62828": "#9F3D3D",
    "#B91C1C": "#993A3A",
    "#991B1B": "#853232",
    # 8-numeroiset ARGB-muodot (#FFxxxxxx)
    "#FFFF0000": "#FFB84A4A",
    "#FFF44336": "#FFC45656",
    "#FFEF4444": "#FFC95B5B",
    "#FFE53935": "#FFB84A4A",
    "#FFDC2626": "#FFB84A4A",
    "#FFD32F2F": "#FFAD4343",
    "#FFC62828": "#FF9F3D3D",
    "#FFB91C1C": "#FF993A3A",
    "#FF991B1B": "#FF853232",
}

COLOR_PATTERN = re.compile(
    "|".join(re.escape(k) for k in sorted(COLOR_MAP.keys(), key=len, reverse=True)),
    re.IGNORECASE,
)


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def replace_reds(text: str) -> str:
    return COLOR_PATTERN.sub(lambda m: COLOR_MAP[m.group(0).upper()], text)


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    src_main = root / "app/src/main"
    targets = sorted(
        list((src_main / "java/fi/numeron/vuorovahti").glob("*.kt"))
        + list((src_main / "res").rglob("*.xml"))
    )

    changed = 0
    for path in targets:
        try:
            text, nl = read_text_keep_nl(path)
        except Exception:
            continue
        updated = replace_reds(text)
        if updated != text:
            write_text_keep_nl(path, updated, nl)
            rel = path.relative_to(root)
            print(f"  [PÄIVITETTY] {rel}")
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
