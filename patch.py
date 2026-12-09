#!/usr/bin/env python3
# Numeron Vuorovahti - Arkipyhävapaiden näyttö jakso- ja kuukausiyhteenvetokorteissa (patch.py)
#
# 1. ShiftSummaryCardsHelper.kt:
#    - Lisää collectWeekdayHolidays(context, rangeStart, rangeEnd) ja
#      formatWeekdayHolidaysLabel(context, holidays) -apurifunktiot, jotka poimivat
#      ma–pe-päiville osuvat Suomen arkipyhät (mukaan lukien joulu- ja juhannusaatto).
#    - Näyttää kuukausiyhteenvedon (showAllowanceBottomSheet) yläosassa arkipyhävapaat,
#      jos kuukaudella on ma–pe-arkipyhiä.
# 2. NativeShiftsDialogs.kt:
#    - Näyttää jaksoyhteenvedon (showPeriodSummaryDialog) ylimmässä osiossa heti
#      vuorojakauman alapuolella jakson arkipyhävapaat, jos niitä osuu listalle.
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


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun collectWeekdayHolidays(" not in text:
        anchor = "    private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE"
        helpers = """    private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE

    internal fun collectWeekdayHolidays(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): List<Pair<LocalDate, String>> {
        val result = mutableListOf<Pair<LocalDate, String>>()
        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            if (d.dayOfWeek.value in 1..5) {
                val name = FinnishHolidays.getHolidayName(context, d)
                if (!name.isNullOrBlank()) {
                    result.add(d to name)
                }
            }
            d = d.plusDays(1)
        }
        return result
    }

    internal fun formatWeekdayHolidaysLabel(
        context: Context,
        holidays: List<Pair<LocalDate, String>>
    ): String {
        if (holidays.isEmpty()) return ""
        val en = DemoModeHelper.isEnglish(context)
        val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val itemsText = holidays.joinToString(", ") { (date, name) ->
            val dow = weekdays[date.dayOfWeek.value - 1]
            "$dow ${date.format(FMT_SHORT_DATE)} $name"
        }
        val prefix = if (en) {
            if (holidays.size == 1) "Weekday holiday (1)" else "Weekday holidays (${holidays.size})"
        } else {
            if (holidays.size == 1) "Arkipyhävapaa (1)" else "Arkipyhävapaat (${holidays.size})"
        }
        return "$prefix: $itemsText"
    }"""
        if anchor in text:
            text = text.replace(anchor, helpers, 1)

    old_sheet_top = """        if (summary != null) {
            root.addView(
                buildAllowanceCardView(context, summary),"""

    new_sheet_top = """        val weekdayHolidays = collectWeekdayHolidays(context, rangeStart, rangeEnd)
        if (weekdayHolidays.isNotEmpty()) {
            val holidayBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 14f)
                setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 10))
            }
            holidayBox.addView(
                TextView(context).apply {
                    text = formatWeekdayHolidaysLabel(context, weekdayHolidays)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            root.addView(
                holidayBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        if (summary != null) {
            root.addView(
                buildAllowanceCardView(context, summary),"""

    if "val weekdayHolidays = collectWeekdayHolidays(context, rangeStart, rangeEnd)" not in text and old_sheet_top in text:
        text = text.replace(old_sheet_top, new_sheet_top, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def patch_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_anchor = """    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)"""
    new_block = """    val periodWeekdayHolidays = ShiftSummaryCardsHelper.collectWeekdayHolidays(context, periodStart, periodEnd)
    if (periodWeekdayHolidays.isNotEmpty()) {
        summaryBox.addView(
            TextView(context).apply {
                text = ShiftSummaryCardsHelper.formatWeekdayHolidaysLabel(context, periodWeekdayHolidays)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
        )
    }
    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)"""

    if "val periodWeekdayHolidays = ShiftSummaryCardsHelper.collectWeekdayHolidays(" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
        ("NativeShiftsDialogs.kt", patch_shifts_dialogs),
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
