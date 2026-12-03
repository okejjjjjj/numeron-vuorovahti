#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Numeroi 3 viikon työvuorolistat enemmistöpäiväsäännöllä (nollautuu vuosittain listalle 1)
# - Yhtenäistää kalenterin jakson väliotsikon ja jaksokortin otsikon muotoon "Lista <nro>/<vuosi> (<pvm>)"
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

HELPER_BLOCK = """    private data class PeriodNumbering(
        val number: Int,
        val year: Int
    ) {
        val numberText: String get() = number.toString()
    }

    private fun majorityYearOfPeriod(periodStart: LocalDate): Int {
        var countStartYear = 0
        val startYear = periodStart.year
        for (offset in 0 until PERIOD_DAYS.toInt()) {
            if (periodStart.plusDays(offset.toLong()).year == startYear) {
                countStartYear++
            }
        }
        return if (countStartYear * 2 >= PERIOD_DAYS.toInt()) startYear else startYear + 1
    }

    private fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {
        val k = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, periodStart), PERIOD_DAYS)
        val targetYear = majorityYearOfPeriod(periodStart)
        var firstKInYear = k
        while (majorityYearOfPeriod(anchorMonday.plusDays((firstKInYear - 1L) * PERIOD_DAYS)) == targetYear) {
            firstKInYear--
        }
        val num = ((k - firstKInYear) + 1L).coerceAtLeast(1L).toInt()
        return PeriodNumbering(
            number = num,
            year = targetYear
        )
    }
"""
ANCHOR_INSERT_TARGET = "    private fun resolvePeriodAnchorMonday(): LocalDate {"
TARGET_BAR_UNPATCHED = """                val labelPrefix = if (en) "Period" else "Työvuorolista"
                val rangeText = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
                val pTv = TextView(context).apply {
                    text = "$labelPrefix $rangeText\""""
TARGET_BAR_PREV = """                val pNum = resolvePeriodNumbering(periodStart, periodEnd, anchorMonday)
                val shortRange = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
                val listHeaderText = if (en) {
                    "List ${pNum.numberText}/${pNum.year} ($shortRange)"
                } else {
                    "Lista ${pNum.numberText}/${pNum.year} ($shortRange)"
                }
                val pTv = TextView(context).apply {
                    text = listHeaderText"""
NEW_BAR_BLOCK = """                val pNum = resolvePeriodNumbering(periodStart, periodEnd, anchorMonday)
                val shortRange = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
                val listHeaderText = if (en) {
                    "List ${pNum.number}/${pNum.year} ($shortRange)"
                } else {
                    "Lista ${pNum.number}/${pNum.year} ($shortRange)"
                }
                val pTv = TextView(context).apply {
                    text = listHeaderText"""
TARGET_SHEET_UNPATCHED = """        root.addView(
            TextView(context).apply {
                text = if (en) "3-WEEK SHIFT PERIOD" else "3 VIIKON TYÖVUOROLISTA"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""
TARGET_SHEET_PREV = """        val pNum = resolvePeriodNumbering(periodStart, periodEnd, resolvePeriodAnchorMonday())
        val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
        val cardTitleText = if (en) {
            "List ${pNum.numberText}/${pNum.year} ($fullRange)"
        } else {
            "Lista ${pNum.numberText}/${pNum.year} ($fullRange)"
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "3-WEEK SHIFT PERIOD" else "3 VIIKON TYÖVUOROLISTA"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = cardTitleText
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""
NEW_SHEET_BLOCK = """        val pNum = resolvePeriodNumbering(periodStart, periodEnd, resolvePeriodAnchorMonday())
        val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
        val cardTitleText = if (en) {
            "List ${pNum.number}/${pNum.year} ($fullRange)"
        } else {
            "Lista ${pNum.number}/${pNum.year} ($fullRange)"
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "3-WEEK SHIFT PERIOD" else "3 VIIKON TYÖVUOROLISTA"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = cardTitleText
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""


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
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun majorityYearOfPeriod(" not in text and ANCHOR_INSERT_TARGET in text:
        text = text.replace(ANCHOR_INSERT_TARGET, HELPER_BLOCK + "\n" + ANCHOR_INSERT_TARGET, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty majorityYearOfPeriod- ja resolvePeriodNumbering-logiikka")
    elif "private fun majorityYearOfPeriod(" in text:
        print("  [OK - jo sovellettu] NativeShiftsView: majorityYearOfPeriod-logiikka")

    if NEW_BAR_BLOCK in text:
        print("  [OK - jo sovellettu] NativeShiftsView: väliotsikko 'Lista <nro>/<vuosi> (<pvm>)'")
    elif TARGET_BAR_PREV in text:
        text = text.replace(TARGET_BAR_PREV, NEW_BAR_BLOCK, 1)
        print("  [PÄIVITETTY] NativeShiftsView: väliotsikko päivitetty enemmistövuosilogiikkaan")
    elif TARGET_BAR_UNPATCHED in text:
        text = text.replace(TARGET_BAR_UNPATCHED, NEW_BAR_BLOCK, 1)
        print("  [PÄIVITETTY] NativeShiftsView: väliotsikko muutettu muotoon 'Lista <nro>/<vuosi> (<pvm>)'")
    else:
        print("  [VAROITUS - väliotsikon kohtaa ei löytynyt] NativeShiftsView")

    if NEW_SHEET_BLOCK in text:
        print("  [OK - jo sovellettu] NativeShiftsView: kortin otsikko 'Lista <nro>/<vuosi> (<pvm>)'")
    elif TARGET_SHEET_PREV in text:
        text = text.replace(TARGET_SHEET_PREV, NEW_SHEET_BLOCK, 1)
        print("  [PÄIVITETTY] NativeShiftsView: kortin otsikko päivitetty enemmistövuosilogiikkaan")
    elif TARGET_SHEET_UNPATCHED in text:
        text = text.replace(TARGET_SHEET_UNPATCHED, NEW_SHEET_BLOCK, 1)
        print("  [PÄIVITETTY] NativeShiftsView: kortin otsikko muutettu muotoon 'Lista <nro>/<vuosi> (<pvm>)'")
    else:
        print("  [VAROITUS - kortin otsikon kohtaa ei löytynyt] NativeShiftsView")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_p = find_file("NativeShiftsView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_shifts_view(nsv_p):
        changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
