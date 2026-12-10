#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe 3: Käyttämättömien resurssien siivous & "NumeronPrefs"-keskitys (patch.py)
#
# 1. Poistaa 9 käyttämätöntä merkkijonoresurssia tiedostoista:
#    - app/src/main/res/values/strings.xml
#    - app/src/main/res/values-fi/strings.xml
#    (ui_53ac5bd8, ui_62f690b8, ui_68f7d08c, ui_f64895e6, ui_1d904340,
#     ui_e910d5f3, ui_1caa24d7, ui_e97111fd, ui_6b731233)
# 2. Keskittää kaikki kovakoodatut "NumeronPrefs"-merkkijonot viittaamaan yhteiseen
#    ShiftDomainUtils.PREFS_NAME -vakioon kaikissa muissa .kt-tiedostoissa
#    (paitsi itse ShiftDomainUtils.kt:n vakiomäärittelyssä).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


UNUSED_STRINGS = [
    "ui_53ac5bd8",
    "ui_62f690b8",
    "ui_68f7d08c",
    "ui_f64895e6",
    "ui_1d904340",
    "ui_e910d5f3",
    "ui_1caa24d7",
    "ui_e97111fd",
    "ui_6b731233",
]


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


def patch_strings_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for name in UNUSED_STRINGS:
        pattern = re.compile(rf'^[ \t]*<string name="{re.escape(name)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
        text = pattern.sub("", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_prefs_name(path: Path) -> bool:
    if path.name == "ShiftDomainUtils.kt":
        return False
    text, nl = read_text_keep_nl(path)
    if '"NumeronPrefs"' not in text:
        return False
    new_text = text.replace('"NumeronPrefs"', "ShiftDomainUtils.PREFS_NAME")
    if new_text != text:
        write_text_keep_nl(path, new_text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0

    for rel in ["app/src/main/res/values/strings.xml", "app/src/main/res/values-fi/strings.xml"]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for kt in sorted(pkg.glob("*.kt")):
        if patch_prefs_name(kt):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
