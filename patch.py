#!/usr/bin/env python3
# Numeron Vuorovahti - Menneiden työvuorojen suunniteltu vs. toteutunut -vertailu (patch.py)
# - Näyttää menneille työvuoroille suunnitellun ja toteutuneen työajan sekä erotuksen
#   aina, kun ajat tai kesto poikkeavat toisistaan — VAIN kun saldoseuranta on käytössä.
# - NativeShiftsDialogs.kt:
#   * Yhden vuoron päivillä vertailuosio näytetään suoraan vuorokortin sisällä alaosassa
#   * Useamman vuoron päivillä vertailukortti näytetään vuorokorttien alla päivän yhteenvetona
#   * Karsii päällekkäisen "Saldovaikutus" / "Muuttunut alkuperäisestä" -palkin, kun vertailuosio näkyy
# - NativeShiftsWeekListSheet.kt:
#   * Näyttää saman tiiviin 2-rivisen vertailun viikkoluettelon menneiden päivien korteissa
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


# 1. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    helper_code = """internal fun normalizeShiftCompareTime(raw: String): String {
    val clean = raw.trim().replace('.', ':')
    val parts = clean.split(":")
    return if (parts.size == 2) {
        val h = parts[0].toIntOrNull()
        if (h != null) "$h:${parts[1]}" else clean
    } else {
        clean
    }
}

internal fun formatShiftDurationExact(minutes: Int, en: Boolean): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> if (en) "${h}h ${m}m" else "$h h $m min"
        h > 0 -> if (en) "${h}h" else "$h h"
        else -> if (en) "${m}m" else "$m min"
    }
}

internal fun hasPastPlannedVsActualDiff(
    date: LocalDate,
    shifts: List<CalendarDisplayShift>,
    dayBalance: DayBalanceInfo?
): Boolean {
    if (!date.isBefore(LocalDate.now())) return false
    if (dayBalance == null || dayBalance.isCreditedSick || dayBalance.isCreditedOtherAbsence) return false
    if (dayBalance.plannedMinutes <= 0 || dayBalance.actualMinutes <= 0 || shifts.isEmpty()) return false
    if (dayBalance.plannedStartText.isBlank() || dayBalance.plannedEndText.isBlank()) return false
    val actualStart = shifts.first().startText
    val actualEnd = shifts.last().endText
    val startChanged = normalizeShiftCompareTime(actualStart) != normalizeShiftCompareTime(dayBalance.plannedStartText)
    val endChanged = normalizeShiftCompareTime(actualEnd) != normalizeShiftCompareTime(dayBalance.plannedEndText)
    return startChanged || endChanged || dayBalance.actualMinutes != dayBalance.plannedMinutes
}

"""
    anchor_fn = "internal fun NativeShiftsView.showDayDetailsDialog("
    if "internal fun hasPastPlannedVsActualDiff(" not in text and anchor_fn in text:
        text = text.replace(anchor_fn, helper_code + anchor_fn, 1)

    # Compute showPastComparison right before `if (dayBalance != null)`
    old_bal_if = "    if (dayBalance != null) {"
    new_bal_if = """    val balanceTrackingOn = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
    val effectiveDayBalance = if (balanceTrackingOn) dayBalance else null
    val dayShiftsList = dayData?.shifts.orEmpty()
    val showPastComparison = hasPastPlannedVsActualDiff(date, dayShiftsList, effectiveDayBalance)

    if (effectiveDayBalance != null) {
        val dayBalance = effectiveDayBalance"""

    if "val showPastComparison = hasPastPlannedVsActualDiff(" not in text and old_bal_if in text:
        text = text.replace(old_bal_if, new_bal_if, 1)

    # Suppress redundant CHANGED banner & Saldovaikutus banner when showPastComparison is active
    # Case A: post-shift-diff-patch structure (hasScheduleChangeBanner)
    old_post_banner = """            val hasScheduleChangeBanner = dayBalance.changeKind != DayShiftChangeKind.NONE
            if (hasScheduleChangeBanner) {"""
    new_post_banner = """            val hasScheduleChangeBanner = dayBalance.changeKind != DayShiftChangeKind.NONE &&
                !(showPastComparison && dayBalance.changeKind == DayShiftChangeKind.CHANGED)
            if (hasScheduleChangeBanner) {"""
    if old_post_banner in text:
        text = text.replace(old_post_banner, new_post_banner, 1)

    old_post_diff = "            if (dayBalance.diffMinutes != 0) {"
    new_post_diff = "            if (dayBalance.diffMinutes != 0 && !showPastComparison) {"
    if old_post_diff in text:
        text = text.replace(old_post_diff, new_post_diff, 1)

    # Case B: base structure (no hasScheduleChangeBanner)
    old_base_diff = "        } else if (dayBalance.diffMinutes != 0) {"
    new_base_diff = "        } else if (dayBalance.diffMinutes != 0 && !showPastComparison) {"
    if "val hasScheduleChangeBanner =" not in text and old_base_diff in text:
        text = text.replace(old_base_diff, new_base_diff, 1)

    # Add planned vs actual comparison inside single-shift card or below multi-shift cards
    old_shift_card_end = """        contentBox.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }"""

    new_shift_card_end = """        if (showPastComparison && dayShiftsList.size == 1 && effectiveDayBalance != null) {
            val diffMin = effectiveDayBalance.actualMinutes - effectiveDayBalance.plannedMinutes
            val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
            val plannedDur = formatShiftDurationExact(effectiveDayBalance.plannedMinutes, en)
            val actualDur = formatShiftDurationExact(effectiveDayBalance.actualMinutes, en)
            val diffColorHex = when {
                diffMin > 0 -> UiStyleHelper.positiveTextHex(context)
                diffMin < 0 -> UiStyleHelper.negativeTextHex(context)
                else -> UiStyleHelper.textSoftHex(context)
            }
            card.addView(
                View(context).apply {
                    setBackgroundColor(Color.parseColor(UiStyleHelper.hairlineHex(context)))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = dp(9)
                    bottomMargin = dp(8)
                }
            )
            card.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Planned: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                    } else {
                        "Suunniteltu: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                    }
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            card.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Actual: ${shift.startText}–${shift.endText} ($actualDur) • $diffStr"
                    } else {
                        "Toteutunut: ${shift.startText}–${shift.endText} ($actualDur) • $diffStr"
                    }
                    setTextColor(Color.parseColor(diffColorHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        contentBox.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    if (showPastComparison && dayShiftsList.size > 1 && effectiveDayBalance != null) {
        val diffMin = effectiveDayBalance.actualMinutes - effectiveDayBalance.plannedMinutes
        val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
        val plannedDur = formatShiftDurationExact(effectiveDayBalance.plannedMinutes, en)
        val actualDur = formatShiftDurationExact(effectiveDayBalance.actualMinutes, en)
        val (cBg, cBd, cFg) = when {
            diffMin > 0 -> UiStyleHelper.positiveColors(context)
            diffMin < 0 -> UiStyleHelper.negativeColors(context)
            else -> UiStyleHelper.infoColors(context)
        }
        val summaryCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cBg, 12f, cBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        summaryCard.addView(
            TextView(context).apply {
                text = if (en) {
                    "Planned: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                } else {
                    "Suunniteltu: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                }
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        summaryCard.addView(
            TextView(context).apply {
                text = if (en) {
                    "Actual: ${dayShiftsList.first().startText}–${dayShiftsList.last().endText} ($actualDur) • $diffStr"
                } else {
                    "Toteutunut: ${dayShiftsList.first().startText}–${dayShiftsList.last().endText} ($actualDur) • $diffStr"
                }
                setTextColor(Color.parseColor(cFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        contentBox.addView(
            summaryCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }"""

    if "if (showPastComparison && dayShiftsList.size == 1" not in text and old_shift_card_end in text:
        text = text.replace(old_shift_card_end, new_shift_card_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: menneiden vuorojen suunniteltu vs. toteutunut -vertailu")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 2. NativeShiftsWeekListSheet.kt
def patch_native_shifts_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Ensure balanceEnabled & entryDayBalance exist even if base zip without previous shift-diff patch
    if "val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()" not in text:
        old_setup = """        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)"""
        new_setup = """        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
        val anchorMonday = resolvePeriodAnchorMonday()
        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
        val availableMonths = combinedMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()"""
        if old_setup in text:
            text = text.replace(old_setup, new_setup, 1)

    if "val entryDayBalance = if (balanceEnabled)" not in text:
        old_day_hdr = """            dayCard.addView(dayHeaderRow)

            var dayHasContent = false"""
        new_day_hdr = """            dayCard.addView(dayHeaderRow)

            val entryPeriod = resolvePeriodRange(entry.date, anchorMonday)
            val entryDayBalance = if (balanceEnabled) {
                periodBalanceCache.getOrPut(entryPeriod.start) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = entryPeriod.start,
                        periodEnd = entryPeriod.end,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths
                    )
                }?.dayDetails?.get(entry.date)
            } else {
                null
            }

            var dayHasContent = false"""
        if old_day_hdr in text:
            text = text.replace(old_day_hdr, new_day_hdr, 1)

    past_week_block = """            val showPastWeekComparison = balanceEnabled &&
                hasPastPlannedVsActualDiff(entry.date, entry.shifts, entryDayBalance)
            if (showPastWeekComparison && entryDayBalance != null) {
                dayHasContent = true
                val diffMin = entryDayBalance.actualMinutes - entryDayBalance.plannedMinutes
                val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
                val plannedDur = formatShiftDurationExact(entryDayBalance.plannedMinutes, en)
                val actualDur = formatShiftDurationExact(entryDayBalance.actualMinutes, en)
                val (cBg, cBd, cFg) = when {
                    diffMin > 0 -> UiStyleHelper.positiveColors(context)
                    diffMin < 0 -> UiStyleHelper.negativeColors(context)
                    else -> UiStyleHelper.infoColors(context)
                }
                val cmpBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                }
                cmpBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Planned: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        } else {
                            "Suunniteltu: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        }
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                cmpBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Actual: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        } else {
                            "Toteutunut: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        }
                        setTextColor(Color.parseColor(cFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(1), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                dayCard.addView(
                    cmpBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }"""

    # Case A: post-shift-diff-patch structure (has `if (entryDayBalance != null && !entryDayBalance.isCreditedSick && entryDayBalance.changeKind != DayShiftChangeKind.NONE)`)
    old_ch_cond = """            if (entryDayBalance != null &&
                !entryDayBalance.isCreditedSick &&
                entryDayBalance.changeKind != DayShiftChangeKind.NONE
            ) {"""
    new_ch_cond = (
        past_week_block
        + "\n\n"
        + """            if (entryDayBalance != null &&
                !entryDayBalance.isCreditedSick &&
                entryDayBalance.changeKind != DayShiftChangeKind.NONE &&
                !(showPastWeekComparison && entryDayBalance.changeKind == DayShiftChangeKind.CHANGED)
            ) {"""
    )

    if "val showPastWeekComparison = balanceEnabled &&" not in text:
        if old_ch_cond in text:
            text = text.replace(old_ch_cond, new_ch_cond, 1)
        else:
            # Case B: base zip without previous shift-diff patch
            old_after_shifts = """                dayCard.addView(
                    TextView(context).apply {
                        text = detailLine
                        setTextColor(fgCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = if (isOtherLocList) wrapOtherLocationDrawable(context, baseListBg, 8f) else baseListBg
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }"""
            if old_after_shifts in text:
                text = text.replace(old_after_shifts, old_after_shifts + "\n\n" + past_week_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: menneiden vuorojen suunniteltu vs. toteutunut -vertailu")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("NativeShiftsWeekListSheet.kt", patch_native_shifts_week_list),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
