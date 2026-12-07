#!/usr/bin/env python3
# Numeron Vuorovahti - Alavalikkojen otsikoiden koon ja tyylin yhtenäistäminen (patch.py)
#
# Yhtenäistää kolmen kalenterin alavalikon otsikot vastaamaan muiden alavalikkojen
# pientä korostusväristä otsikkotyyliä (11.5sp, suuraakkoset, letterSpacing = 0.06f, lihavoitu):
# 1. NativeShiftsWeekListSheet.kt: "VKO XX • PVM–PVM" (isAllCaps = true, 11.5sp, letterSpacing = 0.06f)
# 2. NativeShiftsDialogs.kt: "JAKSO X/YYYY (PVM – PVM)" (isAllCaps = true, 11.5sp, letterSpacing = 0.06f)
# 3. ShiftSummaryCardsHelper.kt: "JOULUKUU 2026 • 16 VUOROA (122,3 H)" / "TOUKOKUU 2027 • 1 TOIVE"
#    (isAllCaps = true, 11.5sp, letterSpacing = 0.06f)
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


# 1. NativeShiftsWeekListSheet.kt
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    target_block = """    val headerTitleTv = TextView(context).apply {
        text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(null, Typeface.BOLD)
        isAllCaps = true
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
        UiStyleHelper.applyTabularNums(this)
    }"""

    for color_expr in ["accentColor", "primaryColor"]:
        old_block = f"""    val headerTitleTv = TextView(context).apply {{
        text = "${{initMonday.format(FMT_SHORT_DATE)}}–${{initSunday.format(FMT_DATE_SINGLE)}}"
        setTextColor({color_expr})
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(10))
        UiStyleHelper.applyTabularNums(this)
    }}"""
        if old_block in text:
            text = text.replace(old_block, target_block, 1)
            break

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: otsikko 11.5sp + suuraakkoset + letterSpacing 0.06f")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 2. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    target_block = """    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(12))
            UiStyleHelper.applyTabularNums(this)
        }
    )"""

    pattern = re.compile(
        r"""    root\.addView\(\n        TextView\(context\)\.apply \{\n            text = cardTitleText\n            setTextColor\(UiStyleHelper\.parseColorCached\(UiStyleHelper\.(?:accentHex|textPrimaryHex)\(context\)\)\)\n            setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 17\.5f\)\n            setTypeface\(null, Typeface\.BOLD\)\n            setPadding\(0, dp\([23]\), 0, dp\(12\)\)\n            UiStyleHelper\.applyTabularNums\(this\)\n        \}\n    \)"""
    )
    if pattern.search(text):
        text = pattern.sub(target_block, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: otsikko 11.5sp + suuraakkoset + letterSpacing 0.06f")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 3. ShiftSummaryCardsHelper.kt
def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    pattern = re.compile(
        r"""        root\.addView\(\n            TextView\(context\)\.apply \{\n                text = (subtitleText|"\$periodTitle  •  \$\{summary\.shiftCount\} \$word \(\$hoursStr h\)")\n                setTextColor\(UiStyleHelper\.parseColorCached\(UiStyleHelper\.(?:accentHex|textPrimaryHex)\(context\)\)\)\n                setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 16\.5f\)\n                setTypeface\(null, Typeface\.BOLD\)\n                setPadding\(0, UiStyleHelper\.dp\(context, [24]\), 0, UiStyleHelper\.dp\(context, 12\)\)\n                UiStyleHelper\.applyTabularNums\(this\)\n            \}\n        \)"""
    )

    def repl(m: re.Match) -> str:
        expr = m.group(1)
        return f"""        root.addView(
            TextView(context).apply {{
                text = {expr}
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }}
        )"""

    if pattern.search(text):
        text = pattern.sub(repl, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt: otsikko 11.5sp + suuraakkoset + letterSpacing 0.06f")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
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
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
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
