#!/usr/bin/env python3
# Numeron Vuorovahti - Asetussivujen järjestyksen selkeytys (patch.py)
#
# 1. SettingsConnectionTabBuilder.kt (Yhteys):
#    - Järjestys: Kirjautuminen ja yhteys -> Ulkoasu -> Numeronin tiedotteet -> Tila ja aikataulut
#    - Siirtää "Poista kaikki tietoni sovelluksesta" -painikkeen erilleen sivun alareunaan
# 2. SettingsCalendarTabBuilder.kt (Kalenteri):
#    - Järjestys: Kalenteritoiminnot -> Jaksot, saldo ja korostukset -> Vuorovärit ja tyyli -> Kalenterisynkronointi
# 3. SettingsAboutTabBuilder.kt (Tietoja):
#    - Järjestys: Tietoja ja tietoturva -> Tue sovelluksen kehitystä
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


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_del_add = """        authCard.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )"""

    if old_del_add in text:
        text = text.replace(old_del_add, "", 1)

    old_ret = "        return SettingsConnectionTabResult("
    new_ret = """        secConn.removeAllViews()
        secConn.addView(authCard)
        secConn.addView(themeCard)
        secConn.addView(bulletinsSettingsCard)
        secConn.addView(statusCard)
        secConn.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
                bottomMargin = dp(12)
            }
        )

        return SettingsConnectionTabResult("""

    if "secConn.removeAllViews()" not in text and old_ret in text:
        text = text.replace(old_ret, new_ret, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsConnectionTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
    return False


def patch_calendar_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ret = "        return SettingsCalendarTabResult("
    new_ret = """        secCal.removeAllViews()
        secCal.addView(calActionsCard)
        secCal.addView(displayCard)
        secCal.addView(colorsCard)
        secCal.addView(calCard)

        return SettingsCalendarTabResult("""

    if "secCal.removeAllViews()" not in text and old_ret in text:
        text = text.replace(old_ret, new_ret, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsCalendarTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsCalendarTabBuilder.kt")
    return False


def patch_about_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ret = "        return SettingsAboutTabResult("
    new_ret = """        secAbout.removeAllViews()
        secAbout.addView(aboutCard)
        secAbout.addView(supportCard)

        return SettingsAboutTabResult("""

    if "secAbout.removeAllViews()" not in text and old_ret in text:
        text = text.replace(old_ret, new_ret, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsAboutTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsAboutTabBuilder.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SettingsConnectionTabBuilder.kt", patch_connection_tab),
        ("SettingsCalendarTabBuilder.kt", patch_calendar_tab),
        ("SettingsAboutTabBuilder.kt", patch_about_tab),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
