#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa NativeStampView.kt käännösvirheet (borderHex & Regex-escape) (patch.py)
#
# 1. Korvaa `borderHex` -> `UiStyleHelper.borderHex(context)` rivillä shiftHeroDivider.background.
# 2. Korvaa virheellisen `\s`-escapen `Regex("\\s*[–—-]\\s*")`-muotoon (Kotlin-merkkijono).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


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


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_div = 'shiftHeroDivider.background = UiStyleHelper.roundedBg(context, borderHex, "#00000000", 99f, 0)'
    new_div = 'shiftHeroDivider.background = UiStyleHelper.roundedBg(context, UiStyleHelper.borderHex(context), "#00000000", 99f, 0)'
    if old_div in text:
        text = text.replace(old_div, new_div, 1)

    old_regex = r'state.shiftTimes.split(Regex("\s*[–—-]\s*"), limit = 2)'
    new_regex = r'state.shiftTimes.split(Regex("\\s*[–—-]\\s*"), limit = 2)'
    if old_regex in text:
        text = text.replace(old_regex, new_regex, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeStampView.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeStampView.kt")
        return 1

    changed = 1 if patch_native_stamp_view(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
