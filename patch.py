#!/usr/bin/env python3
# Numeron Vuorovahti - Turhan toiston poisto jakso- ja viikkodialogien otsikoista + korostusväri otsikoihin (patch.py)
#
# 1. NativeShiftsWeekListSheet.kt:
#    - Poistaa turhan "VIIKKOLUETTELO (MA–SU)" -yläotsikon (R.string.ui_24b39b86)
#    - Asettaa jäljelle jäävän "Vko XX • pvm–pvm" -otsikon korostusvärille (accentColor)
# 2. NativeShiftsDialogs.kt:
#    - Poistaa turhan "3 VIIKON JAKSO" -yläotsikon (R.string.ui_8e6557bb)
#    - Asettaa jäljelle jäävän "Jakso X/YYYY (pvm – pvm)" -otsikon korostusvärille (accentHex)
# 3. values-fi/strings.xml & values/strings.xml:
#    - Lyhentää viikkonavigointinapit: "← Edellinen" / "Seuraava →" (EN: "← Previous" / "Next →")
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


def replace_string_value(text: str, key: str, new_value: str) -> str:
    return re.sub(
        rf'(<string name="{re.escape(key)}">)[^<]*(</string>)',
        lambda m: f"{m.group(1)}{new_value}{m.group(2)}",
        text,
        count=1,
    )


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_top = """    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_24b39b86)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    val initMonday = initialDate.with(DayOfWeek.MONDAY)"""
    if old_top in text:
        text = text.replace(old_top, "    val initMonday = initialDate.with(DayOfWeek.MONDAY)", 1)

    old_title = """    val headerTitleTv = TextView(context).apply {
        text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"
        setTextColor(primaryColor)"""
    new_title = """    val headerTitleTv = TextView(context).apply {
        text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"
        setTextColor(accentColor)"""
    if old_title in text:
        text = text.replace(old_title, new_title, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: yläotsikko poistettu & otsikko korostusvärillä")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_8e6557bb)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(12))
            UiStyleHelper.applyTabularNums(this)
        }
    )"""

    prev_patched_block = """    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(12))
            UiStyleHelper.applyTabularNums(this)
        }
    )"""

    new_block = """    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(12))
            UiStyleHelper.applyTabularNums(this)
        }
    )"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)
    elif prev_patched_block in text:
        text = text.replace(prev_patched_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: yläotsikko poistettu & otsikko korostusvärillä")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if is_fi:
        text = replace_string_value(text, "ui_448458fe", "← Edellinen")
        text = replace_string_value(text, "ui_ccadf1b8", "Seuraava →")
    else:
        text = replace_string_value(text, "ui_448458fe", "← Previous")
        text = replace_string_value(text, "ui_ccadf1b8", "Next →")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: lyhennetty viikkonavigointinapit")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
