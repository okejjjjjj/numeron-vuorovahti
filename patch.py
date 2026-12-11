#!/usr/bin/env python3
# Numeron Vuorovahti - Huomioi listan arkipyhälyhennykset (7 h 39 min / arkipyhä) peruspalkan arviossa (patch.py)
#
# 1. ShiftAllowanceHelper.kt:
#    - Lisää vakion `ARKIPYHA_REDUCTION_MINUTES = 459` (7 h 39 min = 7,65 h SOTE-TES arkipyhälyhennys).
#    - Lisää `paidHolidayMinutes: Int = 0` -kentän `AllowanceEuroEstimate`-malliin ja
#      `computeEuroEstimate`-metodiin, jotta peruspalkka lasketaan kaavalla
#      `(summary.totalMinutes + paidHolidayMinutes) / 60.0 * hourly`.
# 2. ShiftSummaryCardsHelper.kt:
#    - Laskee jakson/kuukauden arkipyhävapaat (`collectWeekdayHolidays(context, rangeStart, rangeEnd)`)
#      ja lisää ne peruspalkan tunteihin (kun `summary.totalMinutes > 0`).
#    - Näyttää erittelyn suoraan bruttopalkkarivillä, esim. `Peruspalkka (99,5 + 15,3 h pyhä) + lisät`.
# 3. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidun rivitekstin `allowance_euro_gross_estimate_with_holidays` (EN/FI).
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


EN_STRINGS = [
    ("allowance_euro_gross_estimate_with_holidays", "Base (%1$s + %2$s h hol.) + allowances"),
]

FI_STRINGS = [
    ("allowance_euro_gross_estimate_with_holidays", "Peruspalkka (%1$s + %2$s h pyhä) + lisät"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ARKIPYHA_REDUCTION_MINUTES" in text and "paidHolidayMinutes" in text:
        print("  [OK - jo sovellettu] ShiftAllowanceHelper.kt")
        return False

    old_data_end = "    val appliedEntry: SalaryHistoryEntry? = null\n)"
    new_data_end = (
        "    val appliedEntry: SalaryHistoryEntry? = null,\n"
        "    val paidHolidayMinutes: Int = 0\n"
        ")"
    )
    if old_data_end not in text:
        print("  [VIRHE] AllowanceEuroEstimate-ankkuria ei löytynyt: ShiftAllowanceHelper.kt")
        return False
    text = text.replace(old_data_end, new_data_end, 1)

    old_const_anchor = "    private const val MAX_CACHED_YEARS = 32"
    new_const_anchor = (
        "    const val ARKIPYHA_REDUCTION_MINUTES = 459 // 7 h 39 min (SOTE-TES arkipyhälyhennys)\n"
        "    private const val MAX_CACHED_YEARS = 32"
    )
    if old_const_anchor not in text:
        print("  [VIRHE] MAX_CACHED_YEARS-ankkuria ei löytynyt: ShiftAllowanceHelper.kt")
        return False
    text = text.replace(old_const_anchor, new_const_anchor, 1)

    old_fn = """    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now()
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val basePay = (summary.totalMinutes / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow,
            appliedEntry = entry
        )
    }"""

    new_fn = """    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now(),
        paidHolidayMinutes: Int = 0
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val safeHolidayMinutes = paidHolidayMinutes.coerceAtLeast(0)
        val basePay = ((summary.totalMinutes + safeHolidayMinutes) / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow,
            appliedEntry = entry,
            paidHolidayMinutes = safeHolidayMinutes
        )
    }"""

    if old_fn not in text:
        print("  [VIRHE] computeEuroEstimate-lohkoa ei löytynyt: ShiftAllowanceHelper.kt")
        return False
    text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftAllowanceHelper.kt")
        return True
    return False


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "paidHolidayMinutes = paidHolidayMins" in text and "allowance_euro_gross_estimate_with_holidays" in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    old_call = "            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(context, summary, referenceDate)"
    new_call = """            val paidHolidayMins = if (summary.totalMinutes > 0 && rangeStart != null && rangeEnd != null) {
                collectWeekdayHolidays(context, rangeStart, rangeEnd).size * ShiftAllowanceHelper.ARKIPYHA_REDUCTION_MINUTES
            } else {
                0
            }
            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(
                context = context,
                summary = summary,
                referenceDate = referenceDate,
                paidHolidayMinutes = paidHolidayMins
            )"""
    if old_call not in text:
        print("  [VIRHE] computeEuroEstimate-kutsua ei löytynyt: ShiftSummaryCardsHelper.kt")
        return False
    text = text.replace(old_call, new_call, 1)

    old_line = """                val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(summary.totalMinutes, en)
                addEuroLine(
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr),
                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),
                    boldValue = false
                )"""
    new_line = """                val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(summary.totalMinutes, en)
                val grossLabel = if (euroEst.paidHolidayMinutes > 0) {
                    val holHoursStr = PeriodBalanceManager.formatHoursDecimal(euroEst.paidHolidayMinutes, en)
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate_with_holidays, totalHoursStr, holHoursStr)
                } else {
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr)
                }
                addEuroLine(
                    grossLabel,
                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),
                    boldValue = false
                )"""
    if old_line not in text:
        print("  [VIRHE] allowance_euro_gross_estimate-riviä ei löytynyt: ShiftSummaryCardsHelper.kt")
        return False
    text = text.replace(old_line, new_line, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("ShiftAllowanceHelper.kt", patch_allowance_helper),
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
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
