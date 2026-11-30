#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Järjestelmän mukainen oletusteema ensiasennuksella:
- UiStyleHelper.kt:
  * Vaihtaa getThemeMode()-metodin oletusarvon THEME_DARK -> THEME_SYSTEM,
    kun käyttäjä ei ole vielä tallentanut teemavalintaa (AMOLED-asetus säilyy päivityksissä)
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedoston muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    old = 'return if (prefs.getBoolean("amoled_black_theme", false)) THEME_AMOLED else THEME_DARK'
    new = 'return if (prefs.getBoolean("amoled_black_theme", false)) THEME_AMOLED else THEME_SYSTEM'

    if new in text:
        print("  [OK - jo sovellettu] UiStyleHelper.getThemeMode käyttää jo THEME_SYSTEM-oletusta")
        return False
    if old in text:
        write_text_keep_nl(path, text.replace(old, new, 1), nl)
        print("  [PÄIVITETTY] UiStyleHelper.getThemeMode: oletusteema THEME_DARK -> THEME_SYSTEM")
        return True

    print("  [VAROITUS - kohdetta ei löytynyt] UiStyleHelper.getThemeMode")
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    ui_path = find_file("UiStyleHelper.kt")
    if ui_path is None:
        print("[VIRHE] UiStyleHelper.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {ui_path}")
    ui_changed = patch_ui_style_helper(ui_path)
    if ui_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=ui_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
