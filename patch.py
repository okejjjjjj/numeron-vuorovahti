#!/usr/bin/env python3
# Numeron Vuorovahti - Piilota "Näytä kaikki" etusivun tiedotekortista, kun näkyvillä on vain 1 tiedote (patch.py)
#
# 1. NativeStampView.kt:
#    - Piilottaa btnAllBulletins-painikkeen (View.GONE), kun etusivulla näkyviä tiedotteita on <= 1
#    - Näyttää "Näytä kaikki (N)" / "Show all (N)" vain kun näkyviä tiedotteita on vähintään 2
# 2. res/values/strings.xml & res/values-fi/strings.xml:
#    - Poistaa käyttämättömäksi jääneen ui_3ae7f321-avaimen
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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

    old_init = """        btnAllBulletins = Button(context).apply {
            isAllCaps = false"""
    new_init = """        btnAllBulletins = Button(context).apply {
            visibility = View.GONE
            isAllCaps = false"""
    if "btnAllBulletins = Button(context).apply {\n            visibility = View.GONE" not in text and old_init in text:
        text = text.replace(old_init, new_init, 1)

    old_render = """        btnAllBulletins.text = if (items.size > 1) {
            if (en) "Show all (${items.size})" else "Näytä kaikki (${items.size})"
        } else {
            DemoModeHelper.str(context, R.string.ui_3ae7f321)
        }"""

    new_render = """        if (items.size > 1) {
            btnAllBulletins.text = if (en) "Show all (${items.size})" else "Näytä kaikki (${items.size})"
            btnAllBulletins.visibility = View.VISIBLE
        } else {
            btnAllBulletins.visibility = View.GONE
        }"""

    if old_render in text:
        text = text.replace(old_render, new_render, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: btnAllBulletins piilotettu kun tiedotteita on 1")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_strings_cleanup(root: Path) -> int:
    changed = 0
    for rel in ["app/src/main/res/values/strings.xml", "app/src/main/res/values-fi/strings.xml"]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        text = re.sub(r'^\s*<string\s+name="ui_3ae7f321"[^>]*>.*?</string>\s*\n', "", text, flags=re.MULTILINE)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: poistettu käyttämätön ui_3ae7f321")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    nsv = root / "app/src/main/java/fi/numeron/vuorovahti/NativeStampView.kt"
    if not nsv.exists():
        print("[VIRHE] NativeStampView.kt ei löytynyt.")
        return 1

    changed = 0
    if patch_native_stamp_view(nsv):
        changed += 1
    changed += patch_strings_cleanup(root)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
