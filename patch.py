#!/usr/bin/env python3
# Numeron Vuorovahti - Alkuperäisestä listasta muuttuneiden ja siirtyneiden vuorojen näyttö (patch.py)
# - PeriodBalanceManager.kt:
#   * Lisää DayShiftChangeKind (NONE, CHANGED, REMOVED, ADDED) sekä muutoskentät DayBalanceInfo-tietomalliin
#   * Tunnistaa merkittävät saman päivän vuoromuutokset (esim. aamu -> ilta, >= 30 min aikaero tai kestoero),
#     suodattaen normaalit menneiden päivien leimausheitot (< 30 min ja sama vuoroluokka)
#   * Tunnistaa alkuperäisestä listasta poistuneet (REMOVED, ei poissaoloa) ja lisätyt (ADDED) vuorot
#   * Parittaa jakson sisällä samanpituiset / saman kellonajan poistuneen ja lisätyn vuoron (Mahdollisesti siirtynyt)
# - NativeShiftsView.kt:
#   * Yhdistää kalenterisolun vuoropalkin ~- (muuttunut) ja +- (lisätty) -merkinnät alkuperäiseen listaan
#   * Näyttää vapautuneen päivän solussa haalean yliviivatun alkuperäisen vuoroajan (REMOVED)
# - NativeShiftsDialogs.kt:
#   * Näyttää päiväkortissa selkeän muutostiedotteen alkuperäisestä listasta (muuttunut, poistunut, lisätty)
#     sekä mahdollisen siirtovihjeen toiselle päivälle, myös kun päivän tuntisaldo ei muutu (esim. 8 h aamu -> 8 h ilta)
# - NativeShiftsWeekListSheet.kt:
#   * Näyttää saman muutostiedon tiiviinä rivinä myös viikkoluettelon päiväkorteissa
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. PeriodBalanceManager.kt
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.temporal.ChronoUnit")

    old_model = """data class DayBalanceInfo(
    val date: LocalDate,
    val plannedMinutes: Int,
    val plannedStartText: String,
    val plannedEndText: String,
    val actualMinutes: Int,
    val effectiveMinutes: Int,
    val diffMinutes: Int,
    val isCreditedSick: Boolean,
    val isCreditedOtherAbsence: Boolean
)"""

    new_model = """enum class DayShiftChangeKind {
    NONE,
    CHANGED,
    REMOVED,
    ADDED
}

data class DayBalanceInfo(
    val date: LocalDate,
    val plannedMinutes: Int,
    val plannedStartText: String,
    val plannedEndText: String,
    val actualMinutes: Int,
    val effectiveMinutes: Int,
    val diffMinutes: Int,
    val isCreditedSick: Boolean,
    val isCreditedOtherAbsence: Boolean,
    val changeKind: DayShiftChangeKind = DayShiftChangeKind.NONE,
    val actualStartText: String = "",
    val actualEndText: String = "",
    val relatedMoveDate: LocalDate? = null,
    val relatedMoveTimes: String = ""
)"""

    if "enum class DayShiftChangeKind" not in text and old_model in text:
        text = text.replace(old_model, new_model, 1)

    old_day_loop_end = """            if (plannedMin > 0 || actualMin > 0 || isCreditedSick || isCreditedOther) {
                dayDetails[d] = DayBalanceInfo(
                    date = d,
                    plannedMinutes = plannedMin,
                    plannedStartText = plannedEntry?.startText.orEmpty(),
                    plannedEndText = plannedEntry?.endText.orEmpty(),
                    actualMinutes = actualMin,
                    effectiveMinutes = effectiveMin,
                    diffMinutes = diff,
                    isCreditedSick = isCreditedSick,
                    isCreditedOtherAbsence = isCreditedOther
                )
            }
            d = d.plusDays(1)
        }"""

    new_day_loop_end = """            val actualStartText = shifts.firstOrNull()?.startText.orEmpty()
            val actualEndText = shifts.lastOrNull()?.endText.orEmpty()
            val hasAnyAbsence = hasSick || hasOtherAbsence
            val changeKind = when {
                isCreditedSick || isCreditedOther -> DayShiftChangeKind.NONE
                plannedMin > 0 && actualMin == 0 && !hasAnyAbsence -> DayShiftChangeKind.REMOVED
                plannedMin == 0 && actualMin > 0 -> DayShiftChangeKind.ADDED
                plannedMin > 0 && actualMin > 0 && plannedEntry != null &&
                    isSignificantShiftChange(plannedEntry, shifts, actualMin) -> DayShiftChangeKind.CHANGED
                else -> DayShiftChangeKind.NONE
            }

            if (plannedMin > 0 || actualMin > 0 || isCreditedSick || isCreditedOther) {
                dayDetails[d] = DayBalanceInfo(
                    date = d,
                    plannedMinutes = plannedMin,
                    plannedStartText = plannedEntry?.startText.orEmpty(),
                    plannedEndText = plannedEntry?.endText.orEmpty(),
                    actualMinutes = actualMin,
                    effectiveMinutes = effectiveMin,
                    diffMinutes = diff,
                    isCreditedSick = isCreditedSick,
                    isCreditedOtherAbsence = isCreditedOther,
                    changeKind = changeKind,
                    actualStartText = actualStartText,
                    actualEndText = actualEndText
                )
            }
            d = d.plusDays(1)
        }

        pairPossibleMovedShifts(dayDetails)"""

    if "pairPossibleMovedShifts(dayDetails)" not in text and old_day_loop_end in text:
        text = text.replace(old_day_loop_end, new_day_loop_end, 1)

    old_parse_end = "    private fun parsePlannedEndDateTime(date: LocalDate, entry: PlannedDayBaseline?): LocalDateTime? {"
    helper_fns = """    private fun parseTimeMinutes(raw: String): Int? {
        val clean = raw.trim().replace('.', ':')
        if (clean.isEmpty()) return null
        return try {
            val t = LocalTime.parse(clean, FMT_TIME_H_MM)
            t.hour * 60 + t.minute
        } catch (_: Exception) {
            null
        }
    }

    private fun circularMinuteDiff(a: Int, b: Int): Int {
        val raw = abs(a - b)
        return minOf(raw, 24 * 60 - raw)
    }

    private fun isSignificantShiftChange(
        plannedEntry: PlannedDayBaseline,
        shifts: List<CalendarDisplayShift>,
        actualMin: Int
    ): Boolean {
        if (shifts.isEmpty()) return false
        if (abs(actualMin - plannedEntry.minutes) >= 30) return true
        val pStart = parseTimeMinutes(plannedEntry.startText) ?: return false
        val pEnd = parseTimeMinutes(plannedEntry.endText) ?: return false
        val aStart = shifts.first().startMinutes
        val aEnd = shifts.last().endMinutes
        val pCat = ShiftDomainUtils.classifyShift(pStart, pEnd)
        val aCat = ShiftDomainUtils.classifyShift(aStart, aEnd)
        if (pCat != aCat) return true
        return circularMinuteDiff(pStart, aStart) >= 30 || circularMinuteDiff(pEnd, aEnd) >= 30
    }

    private fun pairPossibleMovedShifts(dayDetails: MutableMap<LocalDate, DayBalanceInfo>) {
        val removed = dayDetails.values.filter { it.changeKind == DayShiftChangeKind.REMOVED }
        val added = dayDetails.values.filter { it.changeKind == DayShiftChangeKind.ADDED }
        if (removed.isEmpty() || added.isEmpty()) return

        data class MoveCandidate(
            val removedDate: LocalDate,
            val addedDate: LocalDate,
            val priority: Int,
            val dayDistance: Int
        )

        val candidates = mutableListOf<MoveCandidate>()
        for (r in removed) {
            for (a in added) {
                val dist = abs(ChronoUnit.DAYS.between(r.date, a.date)).toInt()
                val exactTimes = r.plannedStartText.isNotEmpty() &&
                    r.plannedStartText == a.actualStartText &&
                    r.plannedEndText == a.actualEndText
                val sameDuration = abs(r.plannedMinutes - a.actualMinutes) <= 15
                val priority = when {
                    exactTimes -> 0
                    sameDuration && dist <= 7 -> 1
                    removed.size == 1 && added.size == 1 -> 2
                    else -> continue
                }
                candidates.add(MoveCandidate(r.date, a.date, priority, dist))
            }
        }
        if (candidates.isEmpty()) return

        candidates.sortWith(compareBy<MoveCandidate> { it.priority }.thenBy { it.dayDistance })
        val usedRemoved = HashSet<LocalDate>()
        val usedAdded = HashSet<LocalDate>()
        for (cand in candidates) {
            if (cand.removedDate in usedRemoved || cand.addedDate in usedAdded) continue
            val rInfo = dayDetails[cand.removedDate] ?: continue
            val aInfo = dayDetails[cand.addedDate] ?: continue
            val addedTimes = if (aInfo.actualStartText.isNotEmpty() && aInfo.actualEndText.isNotEmpty()) {
                "${aInfo.actualStartText}–${aInfo.actualEndText}"
            } else {
                ""
            }
            val removedTimes = if (rInfo.plannedStartText.isNotEmpty() && rInfo.plannedEndText.isNotEmpty()) {
                "${rInfo.plannedStartText}–${rInfo.plannedEndText}"
            } else {
                ""
            }
            dayDetails[cand.removedDate] = rInfo.copy(
                relatedMoveDate = cand.addedDate,
                relatedMoveTimes = addedTimes
            )
            dayDetails[cand.addedDate] = aInfo.copy(
                relatedMoveDate = cand.removedDate,
                relatedMoveTimes = removedTimes
            )
            usedRemoved.add(cand.removedDate)
            usedAdded.add(cand.addedDate)
        }
    }

"""
    if "private fun pairPossibleMovedShifts(" not in text and old_parse_end in text:
        text = text.replace(old_parse_end, helper_fns + old_parse_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: vuoromuutosten tunnistus ja mahdollisten siirtojen paritus")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 2. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.graphics.Paint")

    old_colors = "        val cardHex = UiStyleHelper.cardHex(context)"
    new_colors = (
        "        val cardHex = UiStyleHelper.cardHex(context)\n"
        "        val cardAltHex = UiStyleHelper.cardAltHex(context)"
    )
    if "val cardAltHex = UiStyleHelper.cardAltHex(context)" not in text and old_colors in text:
        text = text.replace(old_colors, new_colors, 1)

    old_shift_badge = """                // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
                dayData?.shifts?.forEach { shift ->
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)
                    val isModifiedShift = date in movedOrModifiedDates
                    val timeLines = "${shift.startText}\\n${shift.endText}"
                    val label = when {
                        isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"
                        isOtherLoc -> "↗ $timeLines"
                        isModifiedShift -> "~ $timeLines"
                        else -> timeLines
                    }"""

    new_shift_badge = """                // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
                dayData?.shifts?.forEach { shift ->
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)
                    val isAddedFromPlan = dayBalance?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = dayBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                        date in movedOrModifiedDates
                    val timeLines = "${shift.startText}\\n${shift.endText}"
                    val label = when {
                        isOtherLoc && isAddedFromPlan -> "↗ + $timeLines"
                        isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"
                        isOtherLoc -> "↗ $timeLines"
                        isAddedFromPlan -> "+ $timeLines"
                        isModifiedShift -> "~ $timeLines"
                        else -> timeLines
                    }"""

    if "val isAddedFromPlan = dayBalance?.changeKind == DayShiftChangeKind.ADDED" not in text and old_shift_badge in text:
        text = text.replace(old_shift_badge, new_shift_badge, 1)

    old_after_shifts = """                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 2. POISSAOLOT (hyvitetty sairausloma / tilavaraukset yhtenäisille lomapalkeille / yksittäispäivät)"""

    new_after_shifts = """                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 1b. ALKUPERÄISESTÄ LISTASTA POISTUNUT / SIIRTYNYT VUORO (haalea yliviivattu alkuperäinen aika)
                if (dayData?.shifts.isNullOrEmpty() &&
                    dayData?.absences.isNullOrEmpty() &&
                    dayBalance?.changeKind == DayShiftChangeKind.REMOVED &&
                    dayBalance.plannedStartText.isNotEmpty()
                ) {
                    val removedBadge = TextView(context).apply {
                        text = "${dayBalance.plannedStartText}\\n${dayBalance.plannedEndText}"
                        setTextColor(textMutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        setTypeface(null, Typeface.NORMAL)
                        paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = UiStyleHelper.hairlineBg(context, cardAltHex, 6f)
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha * 0.78f
                    }
                    cell.addView(
                        removedBadge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 2. POISSAOLOT (hyvitetty sairausloma / tilavaraukset yhtenäisille lomapalkeille / yksittäispäivät)"""

    if "dayBalance?.changeKind == DayShiftChangeKind.REMOVED" not in text and old_after_shifts in text:
        text = text.replace(old_after_shifts, new_after_shifts, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: kalenterisolujen ~ / + -merkit ja yliviivattu poistunut vuoro")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 3. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE")

    old_bal_block = """        } else if (dayBalance.diffMinutes != 0) {
            val diffStr = PeriodBalanceManager.formatSignedExact(dayBalance.diffMinutes, en)
            val planInfo = if (dayBalance.plannedMinutes > 0 && dayBalance.plannedStartText.isNotEmpty()) {
                if (en) " (plan ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                else " (alkup. ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
            } else if (dayBalance.plannedMinutes == 0) {
                if (en) " (added shift)" else " (lisävuoro)"
            } else {
                ""
            }
            val isPos = dayBalance.diffMinutes > 0
            contentBox.addView(
                TextView(context).apply {
                    val (bBg, bBd, bFg) = if (isPos) UiStyleHelper.positiveColors(context) else UiStyleHelper.negativeColors(context)
                    text = (if (en) "Balance impact: " else "Saldovaikutus: ") + diffStr + planInfo
                    setTextColor(Color.parseColor(bFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, bBg, 12f, bBd)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }"""

    new_bal_block = """        } else {
            val hasScheduleChangeBanner = dayBalance.changeKind != DayShiftChangeKind.NONE
            if (hasScheduleChangeBanner) {
                val relDate = dayBalance.relatedMoveDate
                val relDateLabel = if (relDate != null) {
                    val relDow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[relDate.dayOfWeek.value - 1]
                    val relDayStr = relDate.format(FMT_SHORT_DATE)
                    val relTimesPart = if (dayBalance.relatedMoveTimes.isNotEmpty()) " (${dayBalance.relatedMoveTimes})" else ""
                    "$relDow $relDayStr$relTimesPart"
                } else {
                    ""
                }
                val changeMsg = when (dayBalance.changeKind) {
                    DayShiftChangeKind.CHANGED -> {
                        if (dayBalance.plannedStartText.isNotEmpty() && dayBalance.actualStartText.isNotEmpty()) {
                            val oldRange = "${dayBalance.plannedStartText}–${dayBalance.plannedEndText}"
                            val newRange = "${dayBalance.actualStartText}–${dayBalance.actualEndText}"
                            if (en) "Changed from original: $oldRange → $newRange"
                            else "Muuttunut alkuperäisestä: $oldRange → $newRange"
                        } else {
                            if (en) "Shift changed from original schedule" else "Vuoro muuttunut alkuperäisestä listasta"
                        }
                    }
                    DayShiftChangeKind.REMOVED -> {
                        val oldRange = if (dayBalance.plannedStartText.isNotEmpty()) {
                            " (${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                        } else {
                            ""
                        }
                        val mainLine = if (en) "Original shift removed$oldRange" else "Alkuperäinen vuoro poistunut$oldRange"
                        if (relDateLabel.isNotEmpty()) {
                            val hintLine = if (en) "Possibly moved → $relDateLabel" else "Mahdollisesti siirtynyt → $relDateLabel"
                            "$mainLine\\n$hintLine"
                        } else {
                            mainLine
                        }
                    }
                    DayShiftChangeKind.ADDED -> {
                        val mainLine = if (en) "Added shift (originally off)" else "Lisätty vuoro (alkup. vapaa)"
                        if (relDateLabel.isNotEmpty()) {
                            val hintLine = if (en) "Possibly moved ← $relDateLabel" else "Mahdollisesti siirtynyt ← $relDateLabel"
                            "$mainLine\\n$hintLine"
                        } else {
                            mainLine
                        }
                    }
                    DayShiftChangeKind.NONE -> ""
                }
                if (changeMsg.isNotEmpty()) {
                    val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                    contentBox.addView(
                        TextView(context).apply {
                            text = changeMsg
                            setTextColor(Color.parseColor(iFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)
                            setPadding(dp(12), dp(9), dp(12), dp(9))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(8)
                        }
                    )
                }
            }
            if (dayBalance.diffMinutes != 0) {
                val diffStr = PeriodBalanceManager.formatSignedExact(dayBalance.diffMinutes, en)
                val planInfo = if (hasScheduleChangeBanner) {
                    ""
                } else if (dayBalance.plannedMinutes > 0 && dayBalance.plannedStartText.isNotEmpty()) {
                    if (en) " (plan ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                    else " (alkup. ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                } else if (dayBalance.plannedMinutes == 0) {
                    if (en) " (added shift)" else " (lisävuoro)"
                } else {
                    ""
                }
                val isPos = dayBalance.diffMinutes > 0
                contentBox.addView(
                    TextView(context).apply {
                        val (bBg, bBd, bFg) = if (isPos) UiStyleHelper.positiveColors(context) else UiStyleHelper.negativeColors(context)
                        text = (if (en) "Balance impact: " else "Saldovaikutus: ") + diffStr + planInfo
                        setTextColor(Color.parseColor(bFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, bBg, 12f, bBd)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
        }"""

    if "val hasScheduleChangeBanner = dayBalance.changeKind != DayShiftChangeKind.NONE" not in text and old_bal_block in text:
        text = text.replace(old_bal_block, new_bal_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: päiväkortin muutostiedote ja mahdollinen siirtovihje")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 4. NativeShiftsWeekListSheet.kt
def patch_native_shifts_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_render_setup = """        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)"""

    new_render_setup = """        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
        val anchorMonday = resolvePeriodAnchorMonday()
        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
        val availableMonths = combinedMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()"""

    if "val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()" not in text and old_render_setup in text:
        text = text.replace(old_render_setup, new_render_setup, 1)

    old_day_content = """            dayCard.addView(dayHeaderRow)

            var dayHasContent = false"""

    new_day_content = """            dayCard.addView(dayHeaderRow)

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

    if "val entryDayBalance = if (balanceEnabled)" not in text and old_day_content in text:
        text = text.replace(old_day_content, new_day_content, 1)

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

    new_after_shifts = """                dayCard.addView(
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
            }

            if (entryDayBalance != null &&
                !entryDayBalance.isCreditedSick &&
                entryDayBalance.changeKind != DayShiftChangeKind.NONE
            ) {
                val relDate = entryDayBalance.relatedMoveDate
                val relLabel = if (relDate != null) {
                    val relDow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[relDate.dayOfWeek.value - 1]
                    "$relDow ${relDate.format(FMT_SHORT_DATE)}"
                } else {
                    ""
                }
                val chNote = when (entryDayBalance.changeKind) {
                    DayShiftChangeKind.CHANGED -> if (en) {
                        "Changed from original: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    } else {
                        "Muuttunut alkuperäisestä: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    }
                    DayShiftChangeKind.REMOVED -> {
                        val base = if (en) {
                            "Original shift removed (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        } else {
                            "Alkuperäinen vuoro poistunut (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        }
                        if (relLabel.isNotEmpty()) "$base • → $relLabel" else base
                    }
                    DayShiftChangeKind.ADDED -> {
                        val base = if (en) "Added shift (originally off)" else "Lisätty vuoro (alkup. vapaa)"
                        if (relLabel.isNotEmpty()) "$base • ← $relLabel" else base
                    }
                    DayShiftChangeKind.NONE -> ""
                }
                if (chNote.isNotEmpty()) {
                    dayHasContent = true
                    val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                    dayCard.addView(
                        TextView(context).apply {
                            text = chNote
                            setTextColor(Color.parseColor(iFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                            setPadding(dp(10), dp(5), dp(10), dp(5))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }
            }"""

    if "entryDayBalance.changeKind != DayShiftChangeKind.NONE" not in text and old_after_shifts in text:
        text = text.replace(old_after_shifts, new_after_shifts, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: muutostiedot viikkoluettelon päiväkorteissa")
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
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("NativeShiftsView.kt", patch_native_shifts_view),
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
