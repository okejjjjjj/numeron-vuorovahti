#!/usr/bin/env python3
# Numeron Vuorovahti - Laaja tilasto-, visualisointi- ja jakopäivitys (patch.py)
#
# Toteuttaa kaikki 8 uutta ominaisuutta modulaarisesti ja idempotentisti:
# 1. Todellinen KTA (Effective Hourly Rate):
#    - ShiftSummaryCardsHelper.kt (kuukausi-/jaksoyhteenveto) & YearlyReportExtrasHelper.kt (vuosikooste).
# 2. Tulevan/valitun 3 viikon jakson kuormitusmittari:
#    - YearlyInsightsHelper.kt + NativeShiftsDialogs.kt (`showPeriodSummaryDialog`).
# 3. Toiveiden osumaprosentti kuukauteen, jaksoon ja vuoteen:
#    - YearlyInsightsHelper.kt + ShiftSummaryCardsHelper.kt + YearlyReportHelper.kt.
# 4. Listojen elämisindeksi vuositasolla:
#    - CalendarChangeTracker.kt (pysyvä vuosikohtainen muutosloki `yearly_change_log_v1`) +
#      SettingsBackupManager.kt (mukana varmuuskopiossa) + YearlyInsightsHelper.kt + YearlyReportHelper.kt.
# 5. Interaktiivinen 24h vuorokello vuosikoosteeseen:
#    - YearlyInsightsHelper.kt (`ShiftClock24hView`).
# 6. Interaktiivinen 52 viikon vuoden värikartta vuosikoosteeseen:
#    - YearlyInsightsHelper.kt (`YearColorMapView`).
# 7. All Time Hall of Fame:
#    - YearlyShowcaseHelper.kt (`showHallOfFameDialog`), avattavissa Vuosikoosteesta sekä Vuorot -> ⋯ -valikosta.
# 8. Jaettava "Vuosi kuvana" -PNG-kortti (ilman palkka- tai yksikkötietoja):
#    - YearlyShowcaseHelper.kt (`shareYearCardAsPng`) + "Jaa kuva" -painike vuosikoosteessa.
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


YEARLY_INSIGHTS_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Syventävät analyysit ja visualisoinnit:
 * - Tulevan / valitun 3 viikon jakson kuormitusmittari
 * - Toiveiden osumaprosentti kuukauteen, jaksoon ja vuoteen
 * - Listojen elämisindeksi vuositasolla
 * - Interaktiivinen 24 tunnin vuorokello vuosikoosteeseen
 * - Interaktiivinen 52 viikon vuoden värikartta vuosikoosteeseen
 */
object YearlyInsightsHelper {

    const val DAY_CODE_EMPTY = 0
    const val DAY_CODE_MORNING = 1
    const val DAY_CODE_EVENING = 2
    const val DAY_CODE_NIGHT = 3
    const val DAY_CODE_VACATION = 4
    const val DAY_CODE_SICK = 5
    const val DAY_CODE_OTHER_ABS = 6

    enum class WorkloadLevel {
        LIGHT,
        BALANCED,
        DEMANDING,
        HEAVY
    }

    data class PeriodWorkloadInfo(
        val score: Int,
        val level: WorkloadLevel,
        val shiftCount: Int,
        val totalMinutes: Int,
        val shortRestCount: Int,
        val longestStreakDays: Int,
        val nightCount: Int,
        val maxNightStreak: Int,
        val otherUnitCount: Int,
        val workedWeekendDays: Int
    )

    data class RequestHitStats(
        val total: Int,
        val approved: Int,
        val partial: Int,
        val rejected: Int,
        val pending: Int,
        val decided: Int,
        val hitPercent: Int?,
        val bestTypeLabel: String? = null,
        val bestTypeHits: Int = 0,
        val bestTypeTotal: Int = 0
    )

    data class ScheduleVolatilityStats(
        val year: Int,
        val addedCount: Int,
        val modifiedCount: Int,
        val removedCount: Int,
        val totalChanges: Int,
        val coveredMonths: Int,
        val isDemoSample: Boolean = false
    )

    data class YearlyInsightsData(
        val year: Int,
        val hourlyMinutes: IntArray,
        val dayCodes: IntArray,
        val dayLabels: Array<String>,
        val requestHits: RequestHitStats?,
        val volatility: ScheduleVolatilityStats?
    )

    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }

    // =========================================================================
    // 1. JAKSON KUORMITUSMITTARI
    // =========================================================================

    fun computePeriodWorkload(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): PeriodWorkloadInfo? {
        val zone = ZoneId.systemDefault()
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context).trim()
        val checkOther = DemoModeHelper.isHighlightOtherLocationEnabled(context) && homeUnit.isNotEmpty()

        var shiftCount = 0
        var totalMinutes = 0
        var shortRestCount = 0
        var longestStreak = 0
        var nightCount = 0
        var maxNightStreak = 0
        var curNightStreak = 0
        var otherUnitCount = 0
        var workedWeekendDays = 0

        // Esilasketaan edeltävä työputki (jopa 6 pv ennen jakson alkua)
        var curStreak = 0
        var prevD = periodStart.minusDays(1)
        var backDays = 0
        while (backDays < 6 && combinedMap[prevD]?.shifts?.isNotEmpty() == true) {
            curStreak++
            prevD = prevD.minusDays(1)
            backDays++
        }

        // Edellisen päivän myöhäisin vuoron loppuaika pikakääntöjen (<11 h) tunnistukseen
        var prevEndZdt: ZonedDateTime? = null
        val beforeStart = periodStart.minusDays(1)
        combinedMap[beforeStart]?.shifts?.forEach { sh ->
            val (_, eZdt) = ShiftDomainUtils.resolveShiftZonedBounds(beforeStart, sh.startMinutes, sh.endMinutes, zone)
            if (prevEndZdt == null || eZdt.isAfter(prevEndZdt)) {
                prevEndZdt = eZdt
            }
        }

        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val day = combinedMap[d]
            val shifts = day?.shifts.orEmpty().sortedBy { it.startMinutes }
            if (shifts.isNotEmpty()) {
                curStreak++
                if (curStreak > longestStreak) longestStreak = curStreak
                if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) {
                    workedWeekendDays++
                }
                var dayHasNight = false
                for (sh in shifts) {
                    shiftCount++
                    totalMinutes += ShiftDomainUtils.shiftDurationMinutes(d, sh)
                    if (ShiftDomainUtils.classifyShift(sh) == ShiftDomainUtils.ShiftCategory.NIGHT) {
                        nightCount++
                        dayHasNight = true
                    }
                    if (checkOther && sh.location.isNotBlank() && ShiftDomainUtils.isOtherLocation(homeUnit, sh.location, sh.rawTitle)) {
                        otherUnitCount++
                    }
                    val (sZdt, eZdt) = ShiftDomainUtils.resolveShiftZonedBounds(d, sh.startMinutes, sh.endMinutes, zone)
                    val prevE = prevEndZdt
                    if (prevE != null) {
                        val gapMins = Duration.between(prevE, sZdt).toMinutes()
                        if (gapMins in 60L until 11L * 60L) {
                            shortRestCount++
                        }
                    }
                    if (prevEndZdt == null || eZdt.isAfter(prevEndZdt)) {
                        prevEndZdt = eZdt
                    }
                }
                if (dayHasNight) {
                    curNightStreak++
                    if (curNightStreak > maxNightStreak) maxNightStreak = curNightStreak
                } else {
                    curNightStreak = 0
                }
            } else {
                curStreak = 0
                curNightStreak = 0
            }
            d = d.plusDays(1)
        }

        if (shiftCount <= 0) return null

        val hours = totalMinutes / 60.0
        var score = 18
        if (hours > 95.0) score += ((hours - 95.0) * 0.75).roundToInt().coerceIn(0, 22)
        score += shortRestCount * 15
        if (longestStreak >= 5) score += (longestStreak - 4) * 9
        score += nightCount * 4
        if (maxNightStreak >= 3) score += (maxNightStreak - 2) * 7
        score += otherUnitCount * 4
        if (workedWeekendDays >= 3) score += (workedWeekendDays - 2) * 5
        val clamped = score.coerceIn(10, 100)

        val level = when {
            clamped >= 74 -> WorkloadLevel.HEAVY
            clamped >= 54 -> WorkloadLevel.DEMANDING
            clamped >= 32 -> WorkloadLevel.BALANCED
            else -> WorkloadLevel.LIGHT
        }

        return PeriodWorkloadInfo(
            score = clamped,
            level = level,
            shiftCount = shiftCount,
            totalMinutes = totalMinutes,
            shortRestCount = shortRestCount,
            longestStreakDays = longestStreak,
            nightCount = nightCount,
            maxNightStreak = maxNightStreak,
            otherUnitCount = otherUnitCount,
            workedWeekendDays = workedWeekendDays
        )
    }

    fun buildPeriodWorkloadCard(context: Context, info: PeriodWorkloadInfo): LinearLayout {
        fun dp(v: Int): Int = context.dp(v)

        val altBg = UiStyleHelper.cardAltHex(context)
        val trackBg = UiStyleHelper.hairlineHex(context)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val (pillBg, pillBd, pillFg, levelRes) = when (info.level) {
            WorkloadLevel.LIGHT -> {
                val (b, bd, f) = UiStyleHelper.positiveColors(context)
                Quad(b, bd, f, R.string.workload_level_light)
            }
            WorkloadLevel.BALANCED -> {
                val (b, bd, f) = UiStyleHelper.infoColors(context)
                Quad(b, bd, f, R.string.workload_level_balanced)
            }
            WorkloadLevel.DEMANDING -> {
                val (b, bd, f) = UiStyleHelper.warningColors(context)
                Quad(b, bd, f, R.string.workload_level_demanding)
            }
            WorkloadLevel.HEAVY -> {
                val (b, bd, f) = UiStyleHelper.negativeColors(context)
                Quad(b, bd, f, R.string.workload_level_heavy)
            }
        }
        val fgColor = UiStyleHelper.parseColorCached(pillFg)

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = pillFg,
                strong = false
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.workload_card_header)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        headerRow.addView(
            TextView(context).apply {
                text = "${DemoModeHelper.str(context, levelRes)} • ${info.score}/100"
                setTextColor(fgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        card.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val track = LinearLayout(context).apply {
            orientation = HORIZONTAL
            background = UiStyleHelper.roundedBg(context, trackBg, UiStyleHelper.transparentHex(), 99f, 0)
        }
        val fillWeight = (info.score / 100f).coerceIn(0.08f, 1f)
        val restWeight = (1f - fillWeight).coerceAtLeast(0f)
        track.addView(
            View(context).apply {
                background = UiStyleHelper.roundedBg(context, pillFg, UiStyleHelper.transparentHex(), 99f, 0)
            },
            LayoutParams(0, dp(6), fillWeight)
        )
        if (restWeight > 0f) {
            track.addView(View(context), LayoutParams(0, dp(6), restWeight))
        }
        card.addView(
            track,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply {
                topMargin = dp(8)
                bottomMargin = dp(7)
            }
        )

        val factors = ArrayList<String>(4)
        if (info.shortRestCount > 0) {
            factors.add(DemoModeHelper.str(context, R.string.workload_factor_short_rest, info.shortRestCount))
        }
        if (info.longestStreakDays >= 5) {
            factors.add(DemoModeHelper.str(context, R.string.workload_factor_streak, info.longestStreakDays))
        }
        if (info.nightCount > 0) {
            factors.add(DemoModeHelper.str(context, R.string.workload_factor_nights, info.nightCount))
        }
        if (info.otherUnitCount > 0) {
            factors.add(DemoModeHelper.str(context, R.string.workload_factor_other_units, info.otherUnitCount))
        }
        if (factors.isEmpty()) {
            factors.add(DemoModeHelper.str(context, R.string.workload_factor_smooth, info.longestStreakDays))
        }

        card.addView(
            TextView(context).apply {
                text = factors.joinToString("  •  ")
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        return card
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    // =========================================================================
    // 2. TOIVEIDEN OSUMAPROSENTTI (KUUKAUSI / JAKSO / VUOSI)
    // =========================================================================

    fun computeRequestHitStats(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        strictStartInRange: Boolean = false
    ): RequestHitStats? {
        val allReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
        if (allReqs.isEmpty()) return null

        val matching = allReqs.filter { item ->
            val f = item.dateFrom ?: return@filter false
            val t = item.dateTo ?: f
            if (strictStartInRange) {
                !f.isBefore(rangeStart) && !f.isAfter(rangeEnd)
            } else {
                !t.isBefore(rangeStart) && !f.isAfter(rangeEnd)
            }
        }
        if (matching.isEmpty()) return null

        var approved = 0
        var partial = 0
        var rejected = 0
        var pending = 0
        val typeStats = LinkedHashMap<String, Pair<Int, Int>>()

        for (item in matching) {
            val code = ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)
            val label = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).ifBlank {
                DemoModeHelper.str(context, R.string.ui_2b9745b6)
            }
            when (code) {
                50 -> {
                    approved++
                    val cur = typeStats[label] ?: (0 to 0)
                    typeStats[label] = (cur.first + 1) to (cur.second + 1)
                }
                40 -> {
                    partial++
                    val cur = typeStats[label] ?: (0 to 0)
                    typeStats[label] = cur.first to (cur.second + 1)
                }
                80 -> {
                    rejected++
                    val cur = typeStats[label] ?: (0 to 0)
                    typeStats[label] = cur.first to (cur.second + 1)
                }
                10 -> pending++
            }
        }

        val decided = approved + partial + rejected
        val hitPercent = if (decided > 0) {
            (((approved + partial * 0.5) / decided.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            null
        }

        val bestEntry = if (decided >= 3) {
            typeStats.entries
                .filter { it.value.second >= 2 && it.value.first > 0 }
                .maxWithOrNull(
                    compareBy<Map.Entry<String, Pair<Int, Int>>> { it.value.first.toDouble() / it.value.second.toDouble() }
                        .thenBy { it.value.first }
                )
        } else {
            null
        }

        return RequestHitStats(
            total = matching.size,
            approved = approved,
            partial = partial,
            rejected = rejected,
            pending = pending,
            decided = decided,
            hitPercent = hitPercent,
            bestTypeLabel = bestEntry?.key,
            bestTypeHits = bestEntry?.value?.first ?: 0,
            bestTypeTotal = bestEntry?.value?.second ?: 0
        )
    }

    /**
     * Kompakti osumaprosenttipalkki kuukausi- ja jaksoyhteenvedon OMAT TOIVEET -kortin yläosaan.
     */
    fun buildRequestHitRateHeader(context: Context, stats: RequestHitStats): LinearLayout? {
        val pct = stats.hitPercent ?: return null
        fun dp(v: Int): Int = context.dp(v)

        val (pillBg, pillBd, pillFg) = when {
            pct >= 75 -> UiStyleHelper.positiveColors(context)
            pct >= 45 -> UiStyleHelper.warningColors(context)
            else -> UiStyleHelper.negativeColors(context)
        }
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardHex(context), 10f)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }

        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_hit_rate_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val hitCountTxt = if (stats.partial > 0) {
            DemoModeHelper.str(context, R.string.req_hit_rate_pill_partial, pct, stats.approved, stats.decided)
        } else {
            DemoModeHelper.str(context, R.string.req_hit_rate_pill, pct, stats.approved, stats.decided)
        }
        row.addView(
            TextView(context).apply {
                text = hitCountTxt
                setTextColor(UiStyleHelper.parseColorCached(pillFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        box.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        box.addView(
            buildRequestBreakdownBar(context, stats),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(6) }
        )
        return box
    }

    private fun buildRequestBreakdownBar(context: Context, stats: RequestHitStats): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            background = UiStyleHelper.roundedBg(context, UiStyleHelper.hairlineHex(context), UiStyleHelper.transparentHex(), 99f, 0)
        }
        val dec = stats.decided.coerceAtLeast(1).toFloat()
        if (stats.approved > 0) {
            bar.addView(
                View(context).apply {
                    background = UiStyleHelper.roundedBg(context, UiStyleHelper.positiveAccentHex(context), UiStyleHelper.transparentHex(), 99f, 0)
                },
                LayoutParams(0, LayoutParams.MATCH_PARENT, stats.approved / dec)
            )
        }
        if (stats.partial > 0) {
            bar.addView(
                View(context).apply {
                    background = UiStyleHelper.roundedBg(context, UiStyleHelper.warningAccentHex(context), UiStyleHelper.transparentHex(), 99f, 0)
                },
                LayoutParams(0, LayoutParams.MATCH_PARENT, stats.partial / dec)
            )
        }
        if (stats.rejected > 0) {
            bar.addView(
                View(context).apply {
                    background = UiStyleHelper.roundedBg(context, UiStyleHelper.negativeAccentHex(context), UiStyleHelper.transparentHex(), 99f, 0)
                },
                LayoutParams(0, LayoutParams.MATCH_PARENT, stats.rejected / dec)
            )
        }
        return bar
    }

    // =========================================================================
    // 3. LISTOJEN ELÄMISINDEKSI VUOSITASOLLA
    // =========================================================================

    fun computeYearlyVolatility(
        context: Context,
        year: Int,
        coveredMonths: Int
    ): ScheduleVolatilityStats? {
        if (DemoModeHelper.isDemoEnabled(context)) {
            if (coveredMonths <= 0) return null
            val seed = (year * 31) and 7
            val added = 4 + (seed % 4)
            val modified = 7 + ((seed + 2) % 6)
            val removed = 2 + (seed % 3)
            val total = added + modified + removed
            return ScheduleVolatilityStats(
                year = year,
                addedCount = added,
                modifiedCount = modified,
                removedCount = removed,
                totalChanges = total,
                coveredMonths = coveredMonths,
                isDemoSample = true
            )
        }

        val (added, modified, removed) = CalendarChangeTracker.getYearlyChangeCounts(context, year)
        val total = added + modified + removed
        if (total <= 0) return null
        return ScheduleVolatilityStats(
            year = year,
            addedCount = added,
            modifiedCount = modified,
            removedCount = removed,
            totalChanges = total,
            coveredMonths = coveredMonths.coerceAtLeast(1),
            isDemoSample = false
        )
    }

    // =========================================================================
    // 4. VUOSIKOOSTEEN 24H VUOROKELLO + VUODEN VÄRIKARTTA + ANALYYSIT
    // =========================================================================

    fun computeYearlyInsights(
        context: Context,
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        coveredMonths: Int
    ): YearlyInsightsData {
        val hourlyMinutes = IntArray(24)
        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31)
        val daysInYear = if (yearStart.isLeapYear) 366 else 365
        val dayCodes = IntArray(daysInYear)
        val dayLabels = Array(daysInYear) { "" }

        val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
        val fmtShort = ShiftDomainUtils.FMT_SHORT_DATE

        var d = yearStart
        var idx = 0
        while (!d.isAfter(yearEnd) && idx < daysInYear) {
            val day = allDays[d]
            val dow = weekdaysShort[d.dayOfWeek.value - 1]
            val datePrefix = "$dow ${d.format(fmtShort)}"

            if (day != null && day.shifts.isNotEmpty()) {
                for (sh in day.shifts) {
                    val s = sh.startMinutes.coerceIn(0, 24 * 60)
                    var e = sh.endMinutes.coerceIn(0, 24 * 60)
                    if (e <= s) e += 24 * 60
                    var cursor = s
                    while (cursor < e) {
                        val hIdx = (cursor / 60) % 24
                        val nextBoundary = ((cursor / 60) + 1) * 60
                        val segEnd = min(e, nextBoundary)
                        hourlyMinutes[hIdx] += (segEnd - cursor)
                        cursor = segEnd
                    }
                }
                val cats = day.shifts.map { ShiftDomainUtils.classifyShift(it) }
                dayCodes[idx] = when {
                    ShiftDomainUtils.ShiftCategory.NIGHT in cats -> DAY_CODE_NIGHT
                    ShiftDomainUtils.ShiftCategory.EVENING in cats -> DAY_CODE_EVENING
                    else -> DAY_CODE_MORNING
                }
                val shTxt = day.shifts.joinToString(", ") { "${it.startText}–${it.endText}" }
                dayLabels[idx] = "$datePrefix • $shTxt"
            } else if (day != null && day.absences.isNotEmpty()) {
                val hasSick = day.absences.any { it.kind == "sick" }
                val hasVac = day.absences.any { it.kind == "vacation" }
                dayCodes[idx] = when {
                    hasSick -> DAY_CODE_SICK
                    hasVac -> DAY_CODE_VACATION
                    else -> DAY_CODE_OTHER_ABS
                }
                val absTitle = day.absences.first().title.ifBlank {
                    DemoModeHelper.str(
                        context,
                        when {
                            hasSick -> R.string.colormap_legend_sick
                            hasVac -> R.string.colormap_legend_vacation
                            else -> R.string.colormap_legend_other
                        }
                    )
                }
                dayLabels[idx] = "$datePrefix • $absTitle"
            } else {
                dayCodes[idx] = DAY_CODE_EMPTY
                dayLabels[idx] = "$datePrefix • ${DemoModeHelper.str(context, R.string.colormap_legend_off)}"
            }

            d = d.plusDays(1)
            idx++
        }

        val reqHits = computeRequestHitStats(context, yearStart, yearEnd, strictStartInRange = true)
        val volatility = computeYearlyVolatility(context, year, coveredMonths)

        return YearlyInsightsData(
            year = year,
            hourlyMinutes = hourlyMinutes,
            dayCodes = dayCodes,
            dayLabels = dayLabels,
            requestHits = reqHits,
            volatility = volatility
        )
    }

    fun appendYearlyInsightsSection(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData,
        insights: YearlyInsightsData
    ) {
        fun dp(v: Int): Int = context.dp(v)

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val animEnabled = areAnimationsEnabled(context)

        val prefs = context.numeronPrefs()
        val morningColor = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningColor = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightColor = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val vacColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
        val sickColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
        val otherAbsColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))

        // 1. 24h vuorokello
        if (report.totalShifts > 0 && insights.hourlyMinutes.any { it > 0 }) {
            val peakH = insights.hourlyMinutes.indices.maxByOrNull { insights.hourlyMinutes[it] } ?: 0
            val peakMins = insights.hourlyMinutes[peakH]
            val peakHourStr = String.format(Locale.US, "%02d–%02d", peakH, (peakH + 1) % 24)
            val peakDefaultTxt = DemoModeHelper.str(
                context,
                R.string.yearly_clock_peak_label,
                peakHourStr,
                ShiftDomainUtils.formatHoursDecimal(peakMins, en)
            )

            val clockHeader = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(6))
            }
            clockHeader.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_clock_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val clockDetailTv = TextView(context).apply {
                text = peakDefaultTxt
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
            clockHeader.addView(clockDetailTv)
            parent.addView(clockHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val clockCard = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val clockView = ShiftClock24hView(
                context = context,
                hourlyMinutes = insights.hourlyMinutes,
                morningColor = morningColor,
                eveningColor = eveningColor,
                nightColor = nightColor,
                en = en,
                animateEnabled = animEnabled,
                onHourSelected = { hIdx ->
                    if (hIdx == null) {
                        clockDetailTv.text = peakDefaultTxt
                    } else {
                        val hStr = String.format(Locale.US, "%02d–%02d", hIdx, (hIdx + 1) % 24)
                        val hrs = ShiftDomainUtils.formatHoursDecimal(insights.hourlyMinutes[hIdx], en)
                        clockDetailTv.text = DemoModeHelper.str(context, R.string.yearly_clock_sel_label, hStr, hrs)
                    }
                }
            )
            clockCard.addView(clockView, LayoutParams(dp(146), dp(146)).apply { marginEnd = dp(12) })

            val mMins = (6..13).sumOf { insights.hourlyMinutes[it] }
            val eMins = (14..21).sumOf { insights.hourlyMinutes[it] }
            val nMins = (22..23).sumOf { insights.hourlyMinutes[it] } + (0..5).sumOf { insights.hourlyMinutes[it] }
            val totMins = (mMins + eMins + nMins).coerceAtLeast(1).toDouble()

            val sideCol = LinearLayout(context).apply { orientation = VERTICAL }
            fun addClockBand(dotColor: Int, labelRes: Int, mins: Int) {
                val pct = ((mins / totMins) * 100.0).roundToInt()
                val r = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                val top = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(
                    View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(dotColor)
                        }
                    },
                    LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
                )
                top.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, labelRes)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    }
                )
                r.addView(top)
                r.addView(
                    TextView(context).apply {
                        text = "${ShiftDomainUtils.formatHoursDecimal(mins, en)} h ($pct %)"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(dp(14), dp(1), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                sideCol.addView(r)
            }
            addClockBand(morningColor, R.string.yearly_clock_band_day, mMins)
            addClockBand(eveningColor, R.string.yearly_clock_band_evening, eMins)
            addClockBand(nightColor, R.string.yearly_clock_band_night, nMins)
            sideCol.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_clock_tap_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, dp(4), 0, 0)
                }
            )
            clockCard.addView(sideCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            parent.addView(clockCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        // 2. Vuoden värikartta (52-viikon ruudukko)
        if (report.totalShifts > 0 || report.sickDays > 0 || report.otherAbsenceDays > 0) {
            val mapHeader = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(6))
            }
            mapHeader.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_colormap_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val defaultHint = DemoModeHelper.str(context, R.string.yearly_colormap_tap_hint)
            val mapDetailTv = TextView(context).apply {
                text = defaultHint
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                UiStyleHelper.applyTabularNums(this)
            }
            mapHeader.addView(mapDetailTv)
            parent.addView(mapHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val mapCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(10), dp(10), dp(10), dp(8))
            }
            val colorMapView = YearColorMapView(
                context = context,
                year = insights.year,
                dayCodes = insights.dayCodes,
                morningColor = morningColor,
                eveningColor = eveningColor,
                nightColor = nightColor,
                vacColor = vacColor,
                sickColor = sickColor,
                otherAbsColor = otherAbsColor,
                onDaySelected = { dayIdx ->
                    if (dayIdx == null || dayIdx !in insights.dayLabels.indices) {
                        mapDetailTv.setTextColor(mutedColor)
                        mapDetailTv.text = defaultHint
                    } else {
                        mapDetailTv.setTextColor(primaryColor)
                        mapDetailTv.text = insights.dayLabels[dayIdx]
                    }
                }
            )
            mapCard.addView(colorMapView, LayoutParams(LayoutParams.MATCH_PARENT, dp(86)))

            val legendRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            fun addLegendDot(dotCol: Int, labelRes: Int) {
                legendRow.addView(
                    View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = UiStyleHelper.dpF(context, 2f)
                            setColor(dotCol)
                        }
                    },
                    LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(4) }
                )
                legendRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, labelRes)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(9) }
                )
            }
            addLegendDot(morningColor, R.string.yearly_type_morning)
            addLegendDot(eveningColor, R.string.yearly_type_evening)
            addLegendDot(nightColor, R.string.yearly_type_night)
            addLegendDot(vacColor, R.string.colormap_legend_vacation)
            addLegendDot(sickColor, R.string.colormap_legend_sick)
            mapCard.addView(legendRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            parent.addView(mapCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        // 3. Toiveiden osumaprosentti vuodelle
        insights.requestHits?.let { rh ->
            val pct = rh.hitPercent
            if (rh.total > 0) {
                parent.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_req_hit_header)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.05f
                        setPadding(0, dp(2), 0, dp(6))
                    }
                )
                val (pBg, pBd, pFg) = when {
                    pct == null -> UiStyleHelper.infoColors(context)
                    pct >= 75 -> UiStyleHelper.positiveColors(context)
                    pct >= 45 -> UiStyleHelper.warningColors(context)
                    else -> UiStyleHelper.negativeColors(context)
                }
                val reqCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val top = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(
                    TextView(context).apply {
                        text = if (pct != null) "$pct %" else "—"
                        setTextColor(UiStyleHelper.parseColorCached(pFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, pBg, 10f, pBd)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) }
                )
                val infoCol = LinearLayout(context).apply { orientation = VERTICAL }
                val parts = ArrayList<String>(4)
                if (rh.approved > 0) parts.add("${rh.approved} ${DemoModeHelper.str(context, R.string.req_status_approved).lowercase()}")
                if (rh.partial > 0) parts.add("${rh.partial} ${DemoModeHelper.str(context, R.string.req_status_partial).lowercase()}")
                if (rh.rejected > 0) parts.add("${rh.rejected} ${DemoModeHelper.str(context, R.string.req_status_rejected).lowercase()}")
                if (rh.pending > 0) parts.add("${rh.pending} ${DemoModeHelper.str(context, R.string.req_status_pending).lowercase()}")
                infoCol.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_req_hit_total, rh.total)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (parts.isNotEmpty()) {
                    infoCol.addView(
                        TextView(context).apply {
                            text = parts.joinToString(" • ")
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                if (rh.bestTypeLabel != null) {
                    infoCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(
                                context,
                                R.string.yearly_req_hit_best,
                                rh.bestTypeLabel,
                                rh.bestTypeHits,
                                rh.bestTypeTotal
                            )
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                top.addView(infoCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                reqCard.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (rh.decided > 0) {
                    reqCard.addView(
                        buildRequestBreakdownBar(context, rh),
                        LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(8) }
                    )
                }
                parent.addView(reqCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
            }
        }

        // 4. Listojen elämisindeksi vuositasolla
        insights.volatility?.let { vol ->
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_volatility_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                    setPadding(0, dp(2), 0, dp(6))
                }
            )
            val perMonth = vol.totalChanges.toDouble() / vol.coveredMonths.coerceAtLeast(1).toDouble()
            val (vBg, vBd, vFg, levelRes) = when {
                perMonth < 1.0 -> {
                    val (b, bd, f) = UiStyleHelper.positiveColors(context)
                    Quad(b, bd, f, R.string.volatility_level_calm)
                }
                perMonth < 2.2 -> {
                    val (b, bd, f) = UiStyleHelper.infoColors(context)
                    Quad(b, bd, f, R.string.volatility_level_moderate)
                }
                perMonth < 4.0 -> {
                    val (b, bd, f) = UiStyleHelper.warningColors(context)
                    Quad(b, bd, f, R.string.volatility_level_lively)
                }
                else -> {
                    val (b, bd, f) = UiStyleHelper.negativeColors(context)
                    Quad(b, bd, f, R.string.volatility_level_turbulent)
                }
            }
            val volCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val top = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_volatility_count, vol.totalChanges)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            top.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, levelRes)
                    setTextColor(UiStyleHelper.parseColorCached(vFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, vBg, 99f, vBd)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
            )
            volCard.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val parts = ArrayList<String>(3)
            if (vol.addedCount > 0) parts.add(DemoModeHelper.str(context, R.string.yearly_volatility_added, vol.addedCount))
            if (vol.modifiedCount > 0) parts.add(DemoModeHelper.str(context, R.string.yearly_volatility_modified, vol.modifiedCount))
            if (vol.removedCount > 0) parts.add(DemoModeHelper.str(context, R.string.yearly_volatility_removed, vol.removedCount))
            if (parts.isNotEmpty()) {
                volCard.addView(
                    TextView(context).apply {
                        text = parts.joinToString("  •  ")
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            val sep = if (en) "." else ","
            val perMoStr = String.format(Locale.US, "%.1f", perMonth).replace(".", sep)
            volCard.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_volatility_avg_mo, perMoStr)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            parent.addView(volCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
    }

    // =========================================================================
    // CUSTOM CANVAS VIEW: 24H VUOROKELLO
    // =========================================================================

    private class ShiftClock24hView(
        context: Context,
        private val hourlyMinutes: IntArray,
        private val morningColor: Int,
        private val eveningColor: Int,
        private val nightColor: Int,
        private val en: Boolean,
        private val animateEnabled: Boolean,
        private val onHourSelected: (Int?) -> Unit
    ) : View(context) {

        private val gridColor = UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context))
        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        private val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

        private val wedgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1f)
            color = gridColor
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = mutedColor
            fontFeatureSettings = "tnum"
        }
        private val centerMainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.5f, context.resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = primaryColor
            fontFeatureSettings = "tnum"
        }
        private val centerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            textAlign = Paint.Align.CENTER
            color = mutedColor
            fontFeatureSettings = "tnum"
        }

        private val maxMins = hourlyMinutes.maxOrNull()?.coerceAtLeast(1) ?: 1
        private val peakHour = hourlyMinutes.indices.maxByOrNull { hourlyMinutes[it] } ?: 0
        private var selectedHour: Int? = null
        private val tmpRect = RectF()
        private var sweepProg: Float = if (animateEnabled) 0f else 1f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                sweepProg = 0f
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = 60L
                    duration = 520L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        sweepProg = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_UP -> {
                    val cx = width / 2f
                    val cy = height / 2f
                    val dx = event.x - cx
                    val dy = event.y - cy
                    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    val r = min(width, height) * 0.48f
                    if (dist < r * 0.34f) {
                        selectedHour = null
                    } else if (dist <= r) {
                        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
                        if (deg < 0f) deg += 360f
                        val hIdx = ((deg / 15f).toInt()) % 24
                        selectedHour = if (selectedHour == hIdx) null else hIdx
                    }
                    UiStyleHelper.performTickHaptic(this)
                    onHourSelected(selectedHour)
                    invalidate()
                    performClick()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean = super.performClick()

        private fun colorForHour(h: Int): Int = when (h) {
            in 6..13 -> morningColor
            in 14..21 -> eveningColor
            else -> nightColor
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val s = min(w, h)
            val cx = w / 2f
            val cy = h / 2f
            val labelPad = UiStyleHelper.dpF(context, 13f)
            val outerR = (s / 2f) - labelPad
            val innerR = outerR * 0.44f
            if (outerR <= innerR) return

            canvas.drawCircle(cx, cy, outerR, ringPaint)
            canvas.drawCircle(cx, cy, innerR + (outerR - innerR) * 0.5f, ringPaint)

            for (hr in 0 until 24) {
                val mins = hourlyMinutes[hr]
                val isSel = selectedHour == hr
                val isPeak = selectedHour == null && hr == peakHour && mins > 0
                val ratio = if (mins > 0) (mins.toFloat() / maxMins.toFloat()).coerceIn(0.10f, 1f) else 0f
                val wedgeR = innerR + (outerR - innerR) * ratio * sweepProg
                if (wedgeR > innerR + 0.5f) {
                    val baseCol = colorForHour(hr)
                    val alpha = when {
                        isSel -> 245
                        isPeak -> 225
                        selectedHour != null -> (65 + (ratio * 85f).toInt()).coerceIn(65, 160)
                        else -> (85 + (ratio * 145f).toInt()).coerceIn(85, 230)
                    }
                    wedgePaint.color = ColorUtils.setAlphaComponent(baseCol, alpha)
                    val startDeg = -90f + hr * 15f + 1.2f
                    val sweepDeg = 12.6f
                    tmpRect.set(cx - wedgeR, cy - wedgeR, cx + wedgeR, cy + wedgeR)
                    canvas.drawArc(tmpRect, startDeg, sweepDeg, true, wedgePaint)
                }
            }

            wedgePaint.color = cardColor
            canvas.drawCircle(cx, cy, innerR, wedgePaint)
            ringPaint.color = if (selectedHour != null) accentColor else gridColor
            canvas.drawCircle(cx, cy, innerR, ringPaint)
            ringPaint.color = gridColor

            val lblR = outerR + UiStyleHelper.dpF(context, 9f)
            val fm = labelPaint.fontMetrics
            val textOffY = -(fm.ascent + fm.descent) / 2f
            val cardinals = listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18")
            for ((hr, lbl) in cardinals) {
                val rad = Math.toRadians((-90.0) + hr * 15.0)
                val lx = cx + (cos(rad) * lblR).toFloat()
                val ly = cy + (sin(rad) * lblR).toFloat() + textOffY
                canvas.drawText(lbl, lx, ly, labelPaint)
            }

            val showH = selectedHour ?: peakHour
            val hTxt = String.format(Locale.US, "%02d–%02d", showH, (showH + 1) % 24)
            val hrsTxt = "${ShiftDomainUtils.formatHoursDecimal(hourlyMinutes[showH], en)} h"
            canvas.drawText(hTxt, cx, cy - UiStyleHelper.dpF(context, 2f), centerMainPaint)
            canvas.drawText(hrsTxt, cx, cy + UiStyleHelper.dpF(context, 11f), centerSubPaint)
        }
    }

    // =========================================================================
    // CUSTOM CANVAS VIEW: 52 VIIKON VUODEN VÄRIKARTTA
    // =========================================================================

    private class YearColorMapView(
        context: Context,
        private val year: Int,
        private val dayCodes: IntArray,
        private val morningColor: Int,
        private val eveningColor: Int,
        private val nightColor: Int,
        private val vacColor: Int,
        private val sickColor: Int,
        private val otherAbsColor: Int,
        private val onDaySelected: (Int?) -> Unit
    ) : View(context) {

        private val emptyColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        private val shortMonths = DemoModeHelper.strArray(context, R.array.months_short)
        private val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)

        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1.5f)
            color = accentColor
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 8f, context.resources.displayMetrics)
            color = mutedColor
        }

        private val jan1Offset = LocalDate.of(year, 1, 1).dayOfWeek.value - 1
        private val totalCols = ((jan1Offset + dayCodes.size - 1) / 7) + 1
        private val tmpRect = RectF()
        private var selectedDayIdx: Int? = null
        private var gridLeft = 0f
        private var gridTop = 0f
        private var cellStep = 1f

        private fun colorForCode(code: Int): Int = when (code) {
            DAY_CODE_MORNING -> morningColor
            DAY_CODE_EVENING -> eveningColor
            DAY_CODE_NIGHT -> nightColor
            DAY_CODE_VACATION -> vacColor
            DAY_CODE_SICK -> sickColor
            DAY_CODE_OTHER_ABS -> otherAbsColor
            else -> emptyColor
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_UP -> {
                    if (cellStep > 0f) {
                        val col = ((event.x - gridLeft) / cellStep).toInt()
                        val row = ((event.y - gridTop) / cellStep).toInt()
                        if (col in 0 until totalCols && row in 0..6) {
                            val dIdx = col * 7 + row - jan1Offset
                            if (dIdx in dayCodes.indices) {
                                selectedDayIdx = if (selectedDayIdx == dIdx) null else dIdx
                                UiStyleHelper.performTickHaptic(this)
                                onDaySelected(selectedDayIdx)
                                invalidate()
                                performClick()
                            }
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean = super.performClick()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val leftMargin = UiStyleHelper.dpF(context, 13f)
            val topMargin = UiStyleHelper.dpF(context, 13f)
            val availW = (w - leftMargin).coerceAtLeast(10f)
            val availH = (h - topMargin).coerceAtLeast(10f)
            val stepX = availW / totalCols.toFloat()
            val stepY = availH / 7f
            cellStep = min(stepX, stepY)
            val gap = (cellStep * 0.20f).coerceAtLeast(0.8f)
            val tileSize = (cellStep - gap).coerceAtLeast(1.5f)
            val rad = (tileSize * 0.25f).coerceAtMost(UiStyleHelper.dpF(context, 2f))

            val totalGridW = totalCols * cellStep
            gridLeft = leftMargin + ((availW - totalGridW) / 2f).coerceAtLeast(0f)
            gridTop = topMargin

            labelPaint.textAlign = Paint.Align.LEFT
            var lastLabelX = -100f
            for (mo in 1..12) {
                val dayOfYearIdx = LocalDate.of(year, mo, 1).dayOfYear - 1
                val col = (jan1Offset + dayOfYearIdx) / 7
                val lx = gridLeft + col * cellStep
                if (lx - lastLabelX >= UiStyleHelper.dpF(context, 11f)) {
                    val ch = shortMonths.getOrElse(mo - 1) { "$mo" }.take(1).uppercase(Locale.getDefault())
                    canvas.drawText(ch, lx, topMargin - UiStyleHelper.dpF(context, 3f), labelPaint)
                    lastLabelX = lx
                }
            }

            labelPaint.textAlign = Paint.Align.CENTER
            for (row in intArrayOf(0, 2, 4, 6)) {
                val ch = weekdaysShort.getOrElse(row) { "" }.take(1).uppercase(Locale.getDefault())
                val ty = gridTop + row * cellStep + tileSize * 0.85f
                canvas.drawText(ch, leftMargin * 0.45f, ty, labelPaint)
            }

            for (dIdx in dayCodes.indices) {
                val slot = jan1Offset + dIdx
                val col = slot / 7
                val row = slot % 7
                val x = gridLeft + col * cellStep
                val y = gridTop + row * cellStep
                tmpRect.set(x, y, x + tileSize, y + tileSize)
                cellPaint.color = colorForCode(dayCodes[dIdx])
                canvas.drawRoundRect(tmpRect, rad, rad, cellPaint)

                if (selectedDayIdx == dIdx) {
                    canvas.drawRoundRect(tmpRect, rad, rad, selPaint)
                }
            }
        }
    }
}
'''
YEARLY_SHOWCASE_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Kaikkien aikojen Hall of Fame -uranäkymä sekä jaettava "Vuosi kuvana" PNG-kortti
 * (ilman palkka- tai yksikkötietoja yksityisyyden vuoksi).
 */
object YearlyShowcaseHelper {

    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    private const val EARTH_CIRCUMFERENCE_KM = 40075.0

    @Volatile
    private var isSharingYearCard: Boolean = false

    private data class HallOfFameData(
        val trackedYearsCount: Int,
        val firstYear: Int,
        val lastYear: Int,
        val totalCoveredMonths: Int,
        val totalWorkedDays: Int,
        val totalShifts: Int,
        val totalMinutes: Int,
        val totalMorning: Int,
        val totalEvening: Int,
        val totalNight: Int,
        val totalCommuteKm: Double,
        val totalHolidaysWorked: Int,
        val bestWorkStreakDays: Int,
        val bestWorkStreakYear: Int,
        val bestOffStreakDays: Int,
        val bestOffStreakYear: Int,
        val busiestMonthMinutes: Int,
        val busiestMonthIndex: Int?,
        val busiestMonthYear: Int,
        val longestDayMinutes: Int,
        val longestDayDate: LocalDate?,
        val mostNightsInYear: Int,
        val mostNightsYear: Int,
        val topUnitName: String?,
        val topUnitDays: Int,
        val distinctUnitsCount: Int,
        val careerMedals: List<HolidayMedalHelper.HolidayMedal>
    )

    private data class ShareCity(val name: String, val nx: Float, val ny: Float, val roundTripKm: Int)

    private val HELSINKI = ShareCity("Helsinki", 0.439f, 0.966f, 0)
    private val SHARE_CITIES = listOf(
        ShareCity("Porvoo", 0.500f, 0.944f, 100),
        ShareCity("Hämeenlinna", 0.398f, 0.885f, 200),
        ShareCity("Lahti", 0.500f, 0.887f, 210),
        ShareCity("Turku", 0.213f, 0.939f, 330),
        ShareCity("Tampere", 0.342f, 0.836f, 360),
        ShareCity("Mikkeli", 0.636f, 0.818f, 460),
        ShareCity("Jyväskylä", 0.507f, 0.764f, 540),
        ShareCity("Kuopio", 0.670f, 0.701f, 770),
        ShareCity("Vaasa", 0.158f, 0.681f, 840),
        ShareCity("Joensuu", 0.846f, 0.729f, 880),
        ShareCity("Kajaani", 0.675f, 0.571f, 1120),
        ShareCity("Oulu", 0.484f, 0.495f, 1215),
        ShareCity("Rovaniemi", 0.505f, 0.350f, 1660),
        ShareCity("Sodankylä", 0.578f, 0.260f, 1920),
        ShareCity("Ivalo", 0.658f, 0.139f, 2240),
        ShareCity("Utsjoki", 0.615f, 0.018f, 2560)
    )

    private val FINLAND_BORDER = floatArrayOf(
        0.439f, 0.966f, 0.311f, 0.984f, 0.271f, 1.000f, 0.213f, 0.939f,
        0.139f, 0.905f, 0.144f, 0.838f, 0.137f, 0.762f, 0.152f, 0.681f,
        0.286f, 0.609f, 0.355f, 0.572f, 0.478f, 0.495f, 0.406f, 0.424f,
        0.372f, 0.413f, 0.331f, 0.362f, 0.341f, 0.267f, 0.317f, 0.204f,
        0.216f, 0.160f, 0.068f, 0.100f, 0.127f, 0.077f, 0.224f, 0.135f,
        0.410f, 0.145f, 0.507f, 0.101f, 0.615f, 0.018f, 0.693f, 0.000f,
        0.773f, 0.014f, 0.775f, 0.101f, 0.737f, 0.157f, 0.816f, 0.213f,
        0.786f, 0.301f, 0.833f, 0.369f, 0.837f, 0.466f, 0.883f, 0.554f,
        0.871f, 0.642f, 1.000f, 0.700f, 0.921f, 0.768f, 0.828f, 0.832f,
        0.748f, 0.890f, 0.680f, 0.931f, 0.608f, 0.938f, 0.500f, 0.944f
    )

    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }

    private fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String {
        val sep = if (en) "." else ","
        val safe = if (value.isFinite() && value >= 0.0) value else 0.0
        val fmt = if (decimals <= 0) "%,.0f" else "%,.${decimals}f"
        return String.format(Locale.US, fmt, safe).replace(",", " ").replace(".", sep)
    }

    // =========================================================================
    // 1. ALL TIME HALL OF FAME
    // =========================================================================

    private fun computeHallOfFame(context: Context): HallOfFameData? {
        val appCtx = context.applicationContext
        val currentYear = LocalDate.now().year
        val years = YearlyReportHelper.resolveAvailableYears(appCtx, currentYear)

        var trackedYears = 0
        var firstYear = Int.MAX_VALUE
        var lastYear = 0
        var totalCoveredMonths = 0
        var totalWorkedDays = 0
        var totalShifts = 0
        var totalMinutes = 0
        var totalMorning = 0
        var totalEvening = 0
        var totalNight = 0
        var totalCommuteKm = 0.0
        var totalHolidays = 0

        var bestWorkStreak = 0
        var bestWorkStreakYear = 0
        var bestOffStreak = 0
        var bestOffStreakYear = 0
        var busiestMonthMins = 0
        var busiestMonthIdx: Int? = null
        var busiestMonthYear = 0
        var longestDayMins = 0
        var longestDayDate: LocalDate? = null
        var mostNights = 0
        var mostNightsYear = 0

        val unitDaysMap = LinkedHashMap<String, Int>()
        val bestMedalByKind = LinkedHashMap<HolidayMedalHelper.HolidayKind, HolidayMedalHelper.HolidayMedal>()

        for (y in years) {
            val rep = YearlyReportHelper.computeReport(appCtx, y, includeComparison = false)
            if (rep.workedDays <= 0 && rep.totalShifts <= 0) continue

            trackedYears++
            if (y < firstYear) firstYear = y
            if (y > lastYear) lastYear = y
            totalCoveredMonths += rep.coveredMonths
            totalWorkedDays += rep.workedDays
            totalShifts += rep.totalShifts
            totalMinutes += rep.totalMinutes
            totalMorning += rep.morningCount
            totalEvening += rep.eveningCount
            totalNight += rep.nightCount
            val yKm = rep.extras?.commuteTotalKm ?: 0.0
            totalCommuteKm += yKm

            if (rep.nightCount > mostNights) {
                mostNights = rep.nightCount
                mostNightsYear = y
            }

            for (u in rep.units) {
                unitDaysMap[u.unitName] = (unitDaysMap[u.unitName] ?: 0) + u.workedDays
            }

            rep.funStats?.let { fs ->
                totalHolidays += fs.holidaysWorkedCount
                if (fs.longestWorkStreakDays > bestWorkStreak) {
                    bestWorkStreak = fs.longestWorkStreakDays
                    bestWorkStreakYear = y
                }
                if (fs.longestOffStreakDays > bestOffStreak) {
                    bestOffStreak = fs.longestOffStreakDays
                    bestOffStreakYear = y
                }
                if (fs.busiestMonth != null && fs.busiestMonthMinutes > busiestMonthMins) {
                    busiestMonthMins = fs.busiestMonthMinutes
                    busiestMonthIdx = fs.busiestMonth
                    busiestMonthYear = y
                }
                if (fs.longestDayMinutes > longestDayMins) {
                    longestDayMins = fs.longestDayMinutes
                    longestDayDate = fs.longestDayDate
                }
            }

            val yMedals = HolidayMedalHelper.computeYearMedals(
                context = appCtx,
                year = y,
                coveredMonths = rep.coveredMonths,
                nightCount = rep.nightCount,
                sickDays = rep.sickDays,
                unitsCount = rep.units.size,
                longestWorkStreakDays = rep.funStats?.longestWorkStreakDays ?: 0,
                shortRestCount = rep.funStats?.shortRestCount ?: 0,
                compensationCount = rep.extras?.allowances?.compensationCount ?: 0,
                commuteTotalKm = yKm
            )
            for (m in yMedals) {
                val cur = bestMedalByKind[m.kind]
                val better = cur == null ||
                    m.tier.level > cur.tier.level ||
                    (m.tier.level == cur.tier.level && m.streakYears > cur.streakYears) ||
                    (m.tier.level == cur.tier.level && m.streakYears == cur.streakYears && m.metricValue > cur.metricValue) ||
                    (m.tier.level == cur.tier.level && m.streakYears == cur.streakYears && m.metricValue == cur.metricValue && m.year > cur.year)
                if (better) {
                    bestMedalByKind[m.kind] = m
                }
            }
        }

        if (trackedYears == 0) return null

        val topUnit = unitDaysMap.entries.maxByOrNull { it.value }
        val sortedMedals = bestMedalByKind.values.sortedWith(
            compareByDescending<HolidayMedalHelper.HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )

        return HallOfFameData(
            trackedYearsCount = trackedYears,
            firstYear = firstYear,
            lastYear = lastYear,
            totalCoveredMonths = totalCoveredMonths,
            totalWorkedDays = totalWorkedDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            totalMorning = totalMorning,
            totalEvening = totalEvening,
            totalNight = totalNight,
            totalCommuteKm = totalCommuteKm,
            totalHolidaysWorked = totalHolidays,
            bestWorkStreakDays = bestWorkStreak,
            bestWorkStreakYear = bestWorkStreakYear,
            bestOffStreakDays = bestOffStreak,
            bestOffStreakYear = bestOffStreakYear,
            busiestMonthMinutes = busiestMonthMins,
            busiestMonthIndex = busiestMonthIdx,
            busiestMonthYear = busiestMonthYear,
            longestDayMinutes = longestDayMins,
            longestDayDate = longestDayDate,
            mostNightsInYear = mostNights,
            mostNightsYear = mostNightsYear,
            topUnitName = topUnit?.key,
            topUnitDays = topUnit?.value ?: 0,
            distinctUnitsCount = unitDaysMap.size,
            careerMedals = sortedMedals
        )
    }

    fun showHallOfFameDialog(context: Context) {
        fun dp(v: Int): Int = context.dp(v)

        val appCtx = context.applicationContext
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val goldHex = UiStyleHelper.medalMetalHex(context, 3)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_kicker)
                setTextColor(UiStyleHelper.parseColorCached(goldHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(2), 0, dp(10))
            }
        )

        val contentHost = LinearLayout(context).apply { orientation = VERTICAL }
        contentHost.addView(
            ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(accentColor)
                setPadding(0, dp(32), 0, dp(32))
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.66f)
            .toInt()
            .coerceAtLeast(dp(320))
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST))
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(contentHost)
        }
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) },
            accentHex = goldHex
        )

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })

        dialog.show()

        AppCoroutines.launchIo {
            val hof = computeHallOfFame(appCtx)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (!dialog.isShowing) return@withContext
                contentHost.removeAllViews()

                if (hof == null) {
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_empty)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            setPadding(0, dp(12), 0, dp(12))
                        }
                    )
                    return@withContext
                }

                // 1. Uran kokonaisluvut
                val spanText = if (hof.firstYear == hof.lastYear) {
                    "${hof.firstYear}"
                } else {
                    "${hof.firstYear}–${hof.lastYear}"
                }
                val totalsCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = altBg,
                        radiusDp = 12f,
                        accentHex = accentHex,
                        strong = false
                    )
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                totalsCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_span_caption, spanText, hof.totalCoveredMonths)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.05f
                        setPadding(0, 0, 0, dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                fun addTotalRow(label: String, value: String) {
                    val r = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(0, dp(2), 0, dp(2))
                    }
                    r.addView(
                        TextView(context).apply {
                            text = label
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    r.addView(
                        TextView(context).apply {
                            text = value
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    totalsCard.addView(r)
                }
                val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(hof.totalMinutes, en)
                val totalDays24h = formatDecimal(hof.totalMinutes / 1440.0, en, 1)
                addTotalRow(DemoModeHelper.str(context, R.string.hof_total_days), "${hof.totalWorkedDays}")
                addTotalRow(
                    DemoModeHelper.str(context, R.string.hof_total_shifts_hours),
                    "${hof.totalShifts} • $totalHoursStr h"
                )
                addTotalRow(
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h),
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h_val, totalDays24h)
                )
                if (hof.totalShifts > 0) {
                    val fTot = hof.totalShifts.toFloat()
                    val mPct = ((hof.totalMorning / fTot) * 100f).roundToInt()
                    val ePct = ((hof.totalEvening / fTot) * 100f).roundToInt()
                    val nPct = ((hof.totalNight / fTot) * 100f).roundToInt()
                    addTotalRow(
                        DemoModeHelper.str(context, R.string.hof_shift_split),
                        DemoModeHelper.str(context, R.string.hof_shift_split_val, mPct, ePct, nPct)
                    )
                }
                if (hof.totalHolidaysWorked > 0) {
                    addTotalRow(DemoModeHelper.str(context, R.string.hof_total_holidays), "${hof.totalHolidaysWorked}")
                }
                if (hof.totalCommuteKm >= 1.0) {
                    val kmStr = formatDecimal(hof.totalCommuteKm, en, 0)
                    val earthPct = formatDecimal((hof.totalCommuteKm / EARTH_CIRCUMFERENCE_KM) * 100.0, en, 1)
                    addTotalRow(
                        DemoModeHelper.str(context, R.string.hof_total_commute),
                        "$kmStr km ($earthPct % 🌍)"
                    )
                }
                contentHost.addView(totalsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                // 2. Kaikkien aikojen ennätykset
                val records = ArrayList<Triple<String, String, String>>()
                val posHex = UiStyleHelper.positiveTextHex(context)
                val warnHex = UiStyleHelper.warningIconHex(context)
                val reqHex = UiStyleHelper.requestColors(context).third
                if (hof.bestWorkStreakDays >= 2) {
                    records.add(
                        Triple(
                            warnHex,
                            DemoModeHelper.str(context, R.string.hof_rec_work_streak),
                            DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestWorkStreakDays, hof.bestWorkStreakYear)
                        )
                    )
                }
                if (hof.bestOffStreakDays >= 3) {
                    records.add(
                        Triple(
                            posHex,
                            DemoModeHelper.str(context, R.string.hof_rec_off_streak),
                            DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestOffStreakDays, hof.bestOffStreakYear)
                        )
                    )
                }
                if (hof.busiestMonthIndex != null && hof.busiestMonthMinutes > 0) {
                    val mNames = DemoModeHelper.strArray(context, R.array.months_full)
                    val mName = mNames.getOrElse(hof.busiestMonthIndex - 1) { "${hof.busiestMonthIndex}" }
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.busiestMonthMinutes, en)
                    records.add(
                        Triple(
                            accentHex,
                            DemoModeHelper.str(context, R.string.hof_rec_busiest_month),
                            "$mName ${hof.busiestMonthYear} ($hStr h)"
                        )
                    )
                }
                if (hof.longestDayMinutes > 0) {
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.longestDayMinutes, en)
                    val dPart = hof.longestDayDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE)?.let { " ($it)" }.orEmpty()
                    records.add(
                        Triple(
                            warnHex,
                            DemoModeHelper.str(context, R.string.hof_rec_longest_day),
                            "$hStr h$dPart"
                        )
                    )
                }
                if (hof.mostNightsInYear > 0) {
                    records.add(
                        Triple(
                            reqHex,
                            DemoModeHelper.str(context, R.string.hof_rec_most_nights),
                            DemoModeHelper.str(context, R.string.hof_rec_nights_year, hof.mostNightsInYear, hof.mostNightsYear)
                        )
                    )
                }
                if (hof.topUnitName != null && hof.topUnitDays > 0) {
                    records.add(
                        Triple(
                            posHex,
                            DemoModeHelper.str(context, R.string.hof_rec_loyal_unit),
                            DemoModeHelper.str(
                                context,
                                R.string.hof_rec_loyal_unit_val,
                                hof.topUnitName,
                                hof.topUnitDays,
                                hof.distinctUnitsCount
                            )
                        )
                    )
                }

                if (records.isNotEmpty()) {
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_records_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, dp(2), 0, dp(6))
                        }
                    )
                    val recCard = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                    }
                    records.forEachIndexed { idx, (dotHex, lbl, valStr) ->
                        val r = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(4), 0, dp(4))
                        }
                        r.addView(
                            View(context).apply {
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(UiStyleHelper.parseColorCached(dotHex))
                                }
                            },
                            LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = lbl
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = valStr
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.END
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        recCard.addView(r)
                        if (idx < records.lastIndex) {
                            recCard.addView(
                                View(context).apply { setBackgroundColor(hairlineColor) },
                                LayoutParams(LayoutParams.MATCH_PARENT, 1)
                            )
                        }
                    }
                    contentHost.addView(recCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
                }

                // 3. Koko uran mitalivitriini ja kunnianauharivistö
                if (hof.careerMedals.isNotEmpty()) {
                    HolidayMedalHelper.appendYearMedalsCard(
                        context = context,
                        parent = contentHost,
                        medals = hof.careerMedals,
                        animateEnabled = areAnimationsEnabled(context)
                    )
                }
            }
        }
    }

    // =========================================================================
    // 2. JAETTAVA "VUOSI KUVANA" -PNG-KORTTI (EI PALKKA- TAI YKSIKKÖTIETOJA)
    // =========================================================================

    fun shareYearCardAsPng(context: Context, report: YearlyReportHelper.YearlyReportData) {
        if (isSharingYearCard) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.ui_1892d971), Toast.LENGTH_SHORT).show()
            return
        }
        isSharingYearCard = true
        val appCtx = context.applicationContext

        AppCoroutines.launchIo {
            val outFile = try {
                val bmp = renderYearCardBitmap(appCtx, report)
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val prefix = DemoModeHelper.str(appCtx, R.string.yearly_share_card_file_prefix)
                val f = File(outDir, "${prefix}_${report.year}.png")
                try {
                    FileOutputStream(f).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bmp.recycle()
                }
                f
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(hostAct ?: appCtx, DemoModeHelper.str(context, R.string.ui_760751d4), Toast.LENGTH_SHORT).show()
                        return@withContext
                    }
                    val subject = DemoModeHelper.str(context, R.string.yearly_share_card_subject, report.year)
                    ShiftDomainUtils.shareFileViaProvider(
                        context = hostAct ?: appCtx,
                        file = outFile,
                        mimeType = "image/png",
                        subject = subject,
                        chooserTitle = subject
                    )
                } finally {
                    isSharingYearCard = false
                }
            }
        }
    }

    private fun renderYearCardBitmap(context: Context, report: YearlyReportHelper.YearlyReportData): Bitmap {
        val en = DemoModeHelper.isEnglish(context)
        val w = 1080
        val h = 1520
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgTop = UiStyleHelper.parseColorCached(UiStyleHelper.heroStartHex(context))
        val bgBot = UiStyleHelper.parseColorCached(UiStyleHelper.bgHex(context))
        val cardCol = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        val cardAltCol = UiStyleHelper.parseColorCached(UiStyleHelper.cardAltHex(context))
        val borderCol = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
        val accentHex = UiStyleHelper.accentHex(context)
        val accentCol = UiStyleHelper.parseColorCached(accentHex)
        val strongCol = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val primaryCol = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryCol = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedCol = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineCol = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        val prefs = context.numeronPrefs()
        val morningCol = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningCol = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightCol = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val vacCol = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
        val sickCol = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
        val otherAbsCol = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = borderCol
        }

        // 1. Taustagradientti
        fillPaint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), bgTop, bgBot, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
        fillPaint.shader = null

        val pad = 54f
        val contentW = w - pad * 2f
        var y = 60f

        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentCol
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.09f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strongCol
            textSize = 84f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryCol
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedCol
            textSize = 22f
            fontFeatureSettings = "tnum"
        }

        // Yläotsikko + Vuoden profiilipilleri
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_card_kicker).uppercase(Locale.getDefault()), pad, y + 22f, kickerPaint)
        canvas.drawText(report.year.toString(), pad, y + 106f, titlePaint)

        val funStats = report.funStats
        if (funStats != null) {
            val profRes = when (funStats.profileKind) {
                YearlyFunStatsHelper.ProfileKind.NIGHT_OWL -> R.string.yearly_profile_night_owl
                YearlyFunStatsHelper.ProfileKind.HOLIDAY_HERO -> R.string.yearly_profile_holiday_hero
                YearlyFunStatsHelper.ProfileKind.UNIT_EXPLORER -> R.string.yearly_profile_unit_explorer
                YearlyFunStatsHelper.ProfileKind.EVENING_FOX -> R.string.yearly_profile_evening_fox
                YearlyFunStatsHelper.ProfileKind.EARLY_BIRD -> R.string.yearly_profile_early_bird
                YearlyFunStatsHelper.ProfileKind.STEADY_ANCHOR -> R.string.yearly_profile_steady
            }
            val profTitle = DemoModeHelper.str(context, profRes)
            val badgeW = (subPaint.measureText(profTitle) + 72f).coerceAtMost(contentW * 0.56f)
            val badgeRect = RectF(w - pad - badgeW, y + 26f, w - pad, y + 104f)
            fillPaint.color = cardCol
            canvas.drawRoundRect(badgeRect, 24f, 24f, fillPaint)
            strokePaint.color = accentCol
            strokePaint.strokeWidth = 3f
            canvas.drawRoundRect(badgeRect, 24f, 24f, strokePaint)
            strokePaint.color = borderCol
            strokePaint.strokeWidth = 2f

            val pTxtPaint = Paint(subPaint).apply {
                textAlign = Paint.Align.CENTER
                color = primaryCol
                textSize = 26f
            }
            canvas.drawText(profTitle, badgeRect.centerX(), badgeRect.centerY() + 10f, pTxtPaint)
        }
        y += 140f

        // 2. 4 KPI-korttia (2x2)
        val hoursStr = ShiftDomainUtils.formatHoursDecimal(report.totalMinutes, en)
        val streakVal = funStats?.longestWorkStreakDays ?: 0
        val holVal = funStats?.holidaysWorkedCount ?: 0
        val kpis = listOf(
            DemoModeHelper.str(context, R.string.yearly_stat_worked_days) to "${report.workedDays}",
            DemoModeHelper.str(context, R.string.yearly_share_kpi_hours) to "$hoursStr h",
            DemoModeHelper.str(context, R.string.yearly_share_kpi_shifts) to "${report.totalShifts}",
            if (streakVal >= 2) {
                DemoModeHelper.str(context, R.string.yearly_fun_longest_work_streak) to DemoModeHelper.str(context, R.string.yearly_share_kpi_days, streakVal)
            } else {
                DemoModeHelper.str(context, R.string.yearly_fun_holidays_worked) to "$holVal"
            }
        )
        val kpiGap = 20f
        val kpiW = (contentW - kpiGap) / 2f
        val kpiH = 112f
        val kpiValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strongCol
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        for (i in 0 until 4) {
            val col = i % 2
            val row = i / 2
            val left = pad + col * (kpiW + kpiGap)
            val top = y + row * (kpiH + kpiGap)
            val rect = RectF(left, top, left + kpiW, top + kpiH)
            fillPaint.color = cardCol
            canvas.drawRoundRect(rect, 22f, 22f, fillPaint)
            canvas.drawRoundRect(rect, 22f, 22f, strokePaint)
            canvas.drawText(kpis[i].first, left + 26f, top + 40f, smallPaint)
            canvas.drawText(kpis[i].second, left + 26f, top + 90f, kpiValPaint)
        }
        y += kpiH * 2f + kpiGap + 24f

        // 3. Vuorojakaumarengas + 24h vuorokello rinnakkain
        val dualCardH = 310f
        val dualRect = RectF(pad, y, w - pad, y + dualCardH)
        fillPaint.color = cardCol
        canvas.drawRoundRect(dualRect, 26f, 26f, fillPaint)
        canvas.drawRoundRect(dualRect, 26f, 26f, strokePaint)

        val donutCx = pad + 122f
        val donutCy = y + dualCardH / 2f + 12f
        val donutR = 82f
        val donutRect = RectF(donutCx - donutR, donutCy - donutR, donutCx + donutR, donutCy + donutR)
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 26f
        }
        val totSh = report.totalShifts.coerceAtLeast(1).toFloat()
        var startAng = -90f
        val slices = listOf(
            Triple(morningCol, report.morningCount, R.string.yearly_type_morning),
            Triple(eveningCol, report.eveningCount, R.string.yearly_type_evening),
            Triple(nightCol, report.nightCount, R.string.yearly_type_night)
        )
        for ((sCol, cnt, _) in slices) {
            if (cnt <= 0) continue
            val sweep = (cnt / totSh) * 360f
            arcPaint.color = sCol
            canvas.drawArc(donutRect, startAng, sweep, false, arcPaint)
            startAng += sweep
        }
        val centerNumPaint = Paint(kpiValPaint).apply { textAlign = Paint.Align.CENTER; textSize = 36f }
        canvas.drawText("${report.totalShifts}", donutCx, donutCy + 12f, centerNumPaint)
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_split_title).uppercase(Locale.getDefault()), pad + 28f, y + 38f, kickerPaint)

        var legY = y + 96f
        for ((sCol, cnt, lblRes) in slices) {
            val pct = ((cnt / totSh) * 100f).roundToInt()
            fillPaint.color = sCol
            canvas.drawCircle(pad + 244f, legY - 7f, 9f, fillPaint)
            val lPaint = Paint(smallPaint).apply { color = primaryCol; textSize = 23f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            canvas.drawText("${DemoModeHelper.str(context, lblRes)} $pct %", pad + 266f, legY, lPaint)
            legY += 48f
        }

        val insights = report.insights
        if (insights != null && insights.hourlyMinutes.any { it > 0 }) {
            val clockCx = w - pad - 160f
            val clockCy = y + dualCardH / 2f + 14f
            val clockOuterR = 104f
            val clockInnerR = 44f
            val maxHr = insights.hourlyMinutes.maxOrNull()?.coerceAtLeast(1) ?: 1
            val cRect = RectF()
            canvas.drawText(
                DemoModeHelper.str(context, R.string.yearly_clock_header).uppercase(Locale.getDefault()),
                w - pad - 310f,
                y + 38f,
                kickerPaint
            )
            val cGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = hairlineCol }
            canvas.drawCircle(clockCx, clockCy, clockOuterR, cGrid)
            for (hr in 0 until 24) {
                val m = insights.hourlyMinutes[hr]
                if (m <= 0) continue
                val ratio = (m.toFloat() / maxHr.toFloat()).coerceIn(0.12f, 1f)
                val wr = clockInnerR + (clockOuterR - clockInnerR) * ratio
                val baseC = when (hr) {
                    in 6..13 -> morningCol
                    in 14..21 -> eveningCol
                    else -> nightCol
                }
                fillPaint.color = ColorUtils.setAlphaComponent(baseC, (100 + ratio * 145).toInt().coerceIn(100, 245))
                cRect.set(clockCx - wr, clockCy - wr, clockCx + wr, clockCy + wr)
                canvas.drawArc(cRect, -90f + hr * 15f + 1.2f, 12.6f, true, fillPaint)
            }
            fillPaint.color = cardCol
            canvas.drawCircle(clockCx, clockCy, clockInnerR, fillPaint)
            canvas.drawCircle(clockCx, clockCy, clockInnerR, cGrid)

            val dialLbl = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 18f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            for ((hr, txt) in listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18")) {
                val rad = Math.toRadians(-90.0 + hr * 15.0)
                canvas.drawText(txt, clockCx + (cos(rad) * (clockOuterR + 18f)).toFloat(), clockCy + (sin(rad) * (clockOuterR + 18f)).toFloat() + 6f, dialLbl)
            }
            val peakH = insights.hourlyMinutes.indices.maxByOrNull { insights.hourlyMinutes[it] } ?: 0
            val peakPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; color = primaryCol; textSize = 20f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            canvas.drawText(String.format(Locale.US, "%02d–%02d", peakH, (peakH + 1) % 24), clockCx, clockCy + 7f, peakPaint)
        }
        y += dualCardH + 24f

        // 4. 52 viikon vuoden värikartta
        if (insights != null) {
            val mapCardH = 212f
            val mapRect = RectF(pad, y, w - pad, y + mapCardH)
            fillPaint.color = cardCol
            canvas.drawRoundRect(mapRect, 26f, 26f, fillPaint)
            canvas.drawRoundRect(mapRect, 26f, 26f, strokePaint)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_colormap_header).uppercase(Locale.getDefault()), pad + 28f, y + 38f, kickerPaint)

            val jan1Off = LocalDate.of(report.year, 1, 1).dayOfWeek.value - 1
            val cols = ((jan1Off + insights.dayCodes.size - 1) / 7) + 1
            val gridPadX = pad + 28f
            val gridW = contentW - 56f
            val step = min(gridW / cols.toFloat(), 19.5f)
            val tile = (step - 3.2f).coerceAtLeast(6f)
            val startX = gridPadX + (gridW - cols * step) / 2f
            val startY = y + 58f
            val tRect = RectF()
            for (dIdx in insights.dayCodes.indices) {
                val slot = jan1Off + dIdx
                val c = slot / 7
                val r = slot % 7
                tRect.set(startX + c * step, startY + r * step, startX + c * step + tile, startY + r * step + tile)
                fillPaint.color = when (insights.dayCodes[dIdx]) {
                    YearlyInsightsHelper.DAY_CODE_MORNING -> morningCol
                    YearlyInsightsHelper.DAY_CODE_EVENING -> eveningCol
                    YearlyInsightsHelper.DAY_CODE_NIGHT -> nightCol
                    YearlyInsightsHelper.DAY_CODE_VACATION -> vacCol
                    YearlyInsightsHelper.DAY_CODE_SICK -> sickCol
                    YearlyInsightsHelper.DAY_CODE_OTHER_ABS -> otherAbsCol
                    else -> hairlineCol
                }
                canvas.drawRoundRect(tRect, 3.5f, 3.5f, fillPaint)
            }
            y += mapCardH + 24f
        }

        // 5. Alakortti: Kunnianauharivistö + Suomen työmatkakartta (ei toimipistenimiä)
        val commuteKm = report.extras?.commuteTotalKm ?: 0.0
        val medals = report.holidayMedals
        val botCardH = (h - y - 82f).coerceAtLeast(240f)
        val botRect = RectF(pad, y, w - pad, y + botCardH)
        fillPaint.color = cardCol
        canvas.drawRoundRect(botRect, 26f, 26f, fillPaint)
        canvas.drawRoundRect(botRect, 26f, 26f, strokePaint)

        val leftHalfW = if (commuteKm >= 1.0) contentW * 0.56f else contentW - 56f
        canvas.drawText(
            DemoModeHelper.str(context, R.string.yearly_medals_kicker).uppercase(Locale.getDefault()),
            pad + 28f,
            y + 42f,
            kickerPaint
        )
        if (medals.isNotEmpty()) {
            val maxCols = 4
            val tileW = ((leftHalfW - 40f - (maxCols - 1) * 14f) / maxCols).coerceAtMost(112f)
            val tileH = 38f
            val rRect = RectF()
            val showMedals = medals.take(8)
            showMedals.forEachIndexed { idx, m ->
                val rc = idx % maxCols
                val rr = idx / maxCols
                val rx = pad + 28f + rc * (tileW + 14f)
                val ry = y + 64f + rr * (tileH + 14f)
                val styleKey = when (m.kind) {
                    HolidayMedalHelper.HolidayKind.INDEPENDENCE -> "independence"
                    HolidayMedalHelper.HolidayKind.CHRISTMAS -> "christmas"
                    HolidayMedalHelper.HolidayKind.MIDSUMMER -> "midsummer"
                    HolidayMedalHelper.HolidayKind.MAY_DAY -> "mayday"
                    HolidayMedalHelper.HolidayKind.GRAND_SLAM, HolidayMedalHelper.HolidayKind.DOUBLE, HolidayMedalHelper.HolidayKind.LEAP_DAY -> "royal"
                    HolidayMedalHelper.HolidayKind.NIGHT_VETERAN -> "night"
                    HolidayMedalHelper.HolidayKind.IRON_HEALTH -> "health"
                    HolidayMedalHelper.HolidayKind.MARATHON_STREAK, HolidayMedalHelper.HolidayKind.QUICK_TURNAROUND -> "fire"
                    else -> "default"
                }
                val (mainH, stripeH) = UiStyleHelper.medalRibbonColors(context, styleKey, m.tier.level)
                val metalC = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, m.tier.level))
                rRect.set(rx, ry, rx + tileW, ry + tileH)
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(rRect, 7f, 7f, Path.Direction.CW) }
                canvas.clipPath(clip)
                fillPaint.color = UiStyleHelper.parseColorCached(mainH)
                canvas.drawRect(rRect, fillPaint)
                fillPaint.color = UiStyleHelper.parseColorCached(stripeH)
                canvas.drawRect(rx + tileW * 0.12f, ry, rx + tileW * 0.23f, ry + tileH, fillPaint)
                canvas.drawRect(rx + tileW * 0.77f, ry, rx + tileW * 0.88f, ry + tileH, fillPaint)
                canvas.drawRect(rx + tileW * 0.39f, ry, rx + tileW * 0.61f, ry + tileH, fillPaint)
                val pips = m.tier.level
                val pipGap = 12f
                val pipStartX = rRect.centerX() - ((pips - 1) * pipGap) / 2f
                for (p in 0 until pips) {
                    fillPaint.color = metalC
                    canvas.drawCircle(pipStartX + p * pipGap, rRect.centerY(), 4.8f, fillPaint)
                }
                canvas.restoreToCount(save)
                canvas.drawRoundRect(rRect, 7f, 7f, strokePaint)
            }
            val namesY = y + 186f
            val medalListPaint = Paint(smallPaint).apply { color = secondaryCol; textSize = 22f }
            val topTitles = medals.take(4).joinToString(" • ") { HolidayMedalHelper.medalTitle(context, it) }
            canvas.drawText(
                DemoModeHelper.str(context, R.string.yearly_medals_count_pill, medals.size),
                pad + 28f,
                namesY,
                Paint(subPaint).apply { color = primaryCol; textSize = 25f }
            )
            val clipped = if (medalListPaint.measureText(topTitles) > leftHalfW - 24f) {
                val cnt = medalListPaint.breakText(topTitles, true, leftHalfW - 44f, null).coerceAtLeast(1)
                topTitles.substring(0, cnt) + "…"
            } else {
                topTitles
            }
            canvas.drawText(clipped, pad + 28f, namesY + 34f, medalListPaint)
        } else {
            val emptyTxt = DemoModeHelper.str(context, R.string.yearly_share_holidays_summary, holVal)
            canvas.drawText(emptyTxt, pad + 28f, y + 100f, Paint(subPaint).apply { color = secondaryCol; textSize = 26f })
        }

        if (commuteKm >= 1.0) {
            val mapBoxLeft = w - pad - 340f
            val mapW = 128f
            val mapH = 216f
            val mapX = mapBoxLeft + 18f
            val mapY = y + (botCardH - mapH) / 2f
            val finPath = Path()
            for (i in FINLAND_BORDER.indices step 2) {
                val px = mapX + FINLAND_BORDER[i] * mapW
                val py = mapY + FINLAND_BORDER[i + 1] * mapH
                if (i == 0) finPath.moveTo(px, py) else finPath.lineTo(px, py)
            }
            finPath.close()
            fillPaint.color = cardAltCol
            canvas.drawPath(finPath, fillPaint)
            strokePaint.color = borderCol
            canvas.drawPath(finPath, strokePaint)

            val targetCity = SHARE_CITIES.minByOrNull { abs(it.roundTripKm - commuteKm) } ?: SHARE_CITIES.last()
            val hx = mapX + HELSINKI.nx * mapW
            val hy = mapY + HELSINKI.ny * mapH
            val tx = mapX + targetCity.nx * mapW
            val ty = mapY + targetCity.ny * mapH
            val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4f
                color = accentCol
                pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
            }
            canvas.drawLine(hx, hy, tx, ty, routePaint)
            fillPaint.color = accentCol
            canvas.drawCircle(hx, hy, 6f, fillPaint)
            canvas.drawCircle(tx, ty, 7f, fillPaint)

            val txtX = mapX + mapW + 22f
            val kmStr = formatDecimal(commuteKm, en, 0)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_cmp_commute).uppercase(Locale.getDefault()), txtX, y + 92f, kickerPaint)
            canvas.drawText("$kmStr km", txtX, y + 142f, Paint(kpiValPaint).apply { textSize = 36f })
            canvas.drawText("Hki ↔ ${targetCity.name}", txtX, y + 178f, Paint(smallPaint).apply { color = secondaryCol; textSize = 22f })
        }

        val footerPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 21f }
        canvas.drawText(DemoModeHelper.str(context, R.string.app_name), w / 2f, h - 30f, footerPaint)

        return bmp
    }
}
'''

EN_STRINGS = [
    ("allowance_effective_kta_label", "Effective hourly rate (KTA)"),
    ("allowance_effective_kta_boost", "%1$s/h (+%2$d%%)"),
    ("allowance_effective_kta_yearly_val", "%1$s/h → %2$s/h (+%3$d%%)"),
    ("workload_card_header", "PERIOD WORKLOAD METER"),
    ("workload_level_light", "Light"),
    ("workload_level_balanced", "Balanced"),
    ("workload_level_demanding", "Demanding"),
    ("workload_level_heavy", "Heavy"),
    ("workload_factor_short_rest", "%1$d short rest (&lt;11 h)"),
    ("workload_factor_streak", "%1$d-day streak"),
    ("workload_factor_nights", "%1$d nights"),
    ("workload_factor_other_units", "%1$d other units"),
    ("workload_factor_smooth", "No short rests • longest streak %1$d d"),
    ("req_hit_rate_label", "Hit rate"),
    ("req_hit_rate_pill", "%1$d%% (%2$d/%3$d)"),
    ("req_hit_rate_pill_partial", "%1$d%% (%2$d+/%3$d)"),
    ("yearly_req_hit_header", "REQUEST HIT RATE"),
    ("yearly_req_hit_total", "%1$d requests in year"),
    ("yearly_req_hit_best", "Best match: %1$s (%2$d/%3$d)"),
    ("yearly_volatility_header", "SCHEDULE VOLATILITY INDEX"),
    ("yearly_volatility_count", "%1$d schedule changes"),
    ("yearly_volatility_added", "+%1$d added"),
    ("yearly_volatility_modified", "~%1$d modified"),
    ("yearly_volatility_removed", "−%1$d removed"),
    ("yearly_volatility_avg_mo", "Avg %1$s changes / month"),
    ("volatility_level_calm", "Calm"),
    ("volatility_level_moderate", "Moderate"),
    ("volatility_level_lively", "Lively"),
    ("volatility_level_turbulent", "Turbulent"),
    ("yearly_clock_header", "24H SHIFT CLOCK"),
    ("yearly_clock_peak_label", "Peak %1$s (%2$s h)"),
    ("yearly_clock_sel_label", "%1$s: %2$s h"),
    ("yearly_clock_band_day", "Day 06–14"),
    ("yearly_clock_band_evening", "Evening 14–22"),
    ("yearly_clock_band_night", "Night 22–06"),
    ("yearly_clock_tap_hint", "Tap clock to inspect hours"),
    ("yearly_colormap_header", "YEAR COLOR MAP"),
    ("yearly_colormap_tap_hint", "Tap any day"),
    ("colormap_legend_vacation", "Leave"),
    ("colormap_legend_sick", "Sick"),
    ("colormap_legend_other", "Absence"),
    ("colormap_legend_off", "Day off"),
    ("hof_menu_action", "All-Time Hall of Fame"),
    ("hof_chip_label", "Hall of Fame"),
    ("hof_kicker", "ALL-TIME CAREER STATS"),
    ("hof_title", "Hall of Fame"),
    ("hof_empty", "No multi-year shift data available yet."),
    ("hof_span_caption", "CAREER TOTALS (%1$s • %2$d MO)"),
    ("hof_total_days", "Total workdays"),
    ("hof_total_shifts_hours", "Shifts &amp; hours"),
    ("hof_shift_split", "Shift split (M / E / N)"),
    ("hof_shift_split_val", "%1$d%% / %2$d%% / %3$d%%"),
    ("hof_total_holidays", "Holiday shifts worked"),
    ("hof_total_commute", "Total commute"),
    ("hof_records_header", "ALL-TIME RECORDS"),
    ("hof_rec_work_streak", "Longest work streak"),
    ("hof_rec_off_streak", "Longest off streak"),
    ("hof_rec_days_year", "%1$d d (%2$d)"),
    ("hof_rec_busiest_month", "Busiest month ever"),
    ("hof_rec_longest_day", "Longest workday"),
    ("hof_rec_most_nights", "Most nights in a year"),
    ("hof_rec_nights_year", "%1$d nights (%2$d)"),
    ("hof_rec_loyal_unit", "Most frequent unit"),
    ("hof_rec_loyal_unit_val", "%1$s (%2$d d • %3$d units)"),
    ("yearly_share_card_btn", "Share card"),
    ("yearly_share_card_kicker", "YEAR IN REVIEW"),
    ("yearly_share_card_file_prefix", "vuorovahti_year_card"),
    ("yearly_share_card_subject", "Numeron Vuorovahti %1$d"),
    ("yearly_share_kpi_hours", "Work hours"),
    ("yearly_share_kpi_shifts", "Total shifts"),
    ("yearly_share_kpi_days", "%1$d d"),
    ("yearly_share_split_title", "SHIFT SPLIT"),
    ("yearly_share_holidays_summary", "%1$d holiday shifts during the year"),
]

FI_STRINGS = [
    ("allowance_effective_kta_label", "Todellinen KTA"),
    ("allowance_effective_kta_boost", "%1$s/h (+%2$d %%)"),
    ("allowance_effective_kta_yearly_val", "%1$s/h → %2$s/h (+%3$d %%)"),
    ("workload_card_header", "JAKSON KUORMITUSMITTARI"),
    ("workload_level_light", "Kevyt"),
    ("workload_level_balanced", "Tasapainoinen"),
    ("workload_level_demanding", "Kuormittava"),
    ("workload_level_heavy", "Raskas"),
    ("workload_factor_short_rest", "%1$d pikakääntöä (&lt;11 h)"),
    ("workload_factor_streak", "%1$d pv työputki"),
    ("workload_factor_nights", "%1$d yövuoroa"),
    ("workload_factor_other_units", "%1$d vierasta yksikköä"),
    ("workload_factor_smooth", "Ei pikakääntöjä • pisin putki %1$d pv"),
    ("req_hit_rate_label", "Osumaprosentti"),
    ("req_hit_rate_pill", "%1$d %% (%2$d/%3$d)"),
    ("req_hit_rate_pill_partial", "%1$d %% (%2$d+/%3$d)"),
    ("yearly_req_hit_header", "TOIVEIDEN OSUMAPROSENTTI"),
    ("yearly_req_hit_total", "%1$d toivetta vuonna"),
    ("yearly_req_hit_best", "Parhaiten toteutunut: %1$s (%2$d/%3$d)"),
    ("yearly_volatility_header", "LISTOJEN ELÄMISINDEKSI"),
    ("yearly_volatility_count", "%1$d listamuutosta"),
    ("yearly_volatility_added", "+%1$d lisätty"),
    ("yearly_volatility_modified", "~%1$d muutettu"),
    ("yearly_volatility_removed", "−%1$d poistettu"),
    ("yearly_volatility_avg_mo", "Ka. %1$s muutosta / kk"),
    ("volatility_level_calm", "Rauhallinen"),
    ("volatility_level_moderate", "Vaihteleva"),
    ("volatility_level_lively", "Eläväinen"),
    ("volatility_level_turbulent", "Myrskyisä"),
    ("yearly_clock_header", "24H VUOROKELLO"),
    ("yearly_clock_peak_label", "Huippu klo %1$s (%2$s h)"),
    ("yearly_clock_sel_label", "Klo %1$s: %2$s h"),
    ("yearly_clock_band_day", "Päivä 06–14"),
    ("yearly_clock_band_evening", "Ilta 14–22"),
    ("yearly_clock_band_night", "Yö 22–06"),
    ("yearly_clock_tap_hint", "Napauta kelloa tutkiaksesi"),
    ("yearly_colormap_header", "VUODEN VÄRIKARTTA"),
    ("yearly_colormap_tap_hint", "Napauta päivää"),
    ("colormap_legend_vacation", "Loma"),
    ("colormap_legend_sick", "SL"),
    ("colormap_legend_other", "Poissaolo"),
    ("colormap_legend_off", "Vapaa"),
    ("hof_menu_action", "Hall of Fame (koko ura)"),
    ("hof_chip_label", "Hall of Fame"),
    ("hof_kicker", "KAIKKIEN AIKOJEN TILASTOT"),
    ("hof_title", "Hall of Fame"),
    ("hof_empty", "Ei vielä tarpeeksi tallennettua vuorohistoriaa."),
    ("hof_span_caption", "URAN KOKONAISLUVUT (%1$s • %2$d KK)"),
    ("hof_total_days", "Työpäiviä yhteensä"),
    ("hof_total_shifts_hours", "Vuorot &amp; työtunnit"),
    ("hof_shift_split", "Vuorojakauma (A / I / Y)"),
    ("hof_shift_split_val", "%1$d %% / %2$d %% / %3$d %%"),
    ("hof_total_holidays", "Pyhävuoroja yhteensä"),
    ("hof_total_commute", "Työmatkat yhteensä"),
    ("hof_records_header", "KAIKKIEN AIKOJEN ENNÄTYKSET"),
    ("hof_rec_work_streak", "Pisin työputki koskaan"),
    ("hof_rec_off_streak", "Pisin vapaaputki koskaan"),
    ("hof_rec_days_year", "%1$d pv (%2$d)"),
    ("hof_rec_busiest_month", "Kovin työtuntikuukausi"),
    ("hof_rec_longest_day", "Pisin yksittäinen työpäivä"),
    ("hof_rec_most_nights", "Eniten yövuoroja vuodessa"),
    ("hof_rec_nights_year", "%1$d yötä (%2$d)"),
    ("hof_rec_loyal_unit", "Uskollisin toimipiste"),
    ("hof_rec_loyal_unit_val", "%1$s (%2$d pv • %3$d yks.)"),
    ("yearly_share_card_btn", "Jaa kuva"),
    ("yearly_share_card_kicker", "VUOSI KUVANA"),
    ("yearly_share_card_file_prefix", "vuorovahti_vuosi"),
    ("yearly_share_card_subject", "Numeron Vuorovahti %1$d"),
    ("yearly_share_kpi_hours", "Työtunnit"),
    ("yearly_share_kpi_shifts", "Vuorot"),
    ("yearly_share_kpi_days", "%1$d pv"),
    ("yearly_share_split_title", "VUOROJAKAUMA"),
    ("yearly_share_holidays_summary", "%1$d pyhävuoroa vuoden aikana"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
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
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def write_new_kt(path: Path, content: str, label: str) -> bool:
    norm_new = content.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print(f"  [OK - jo sovellettu] {label}")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print(f"  [LUOTU] {label}")
    return True


def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "KEY_YEARLY_CHANGE_LOG" in text and "fun getYearlyChangeCounts(" in text:
        print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
        return False

    a_const = '    private const val KEY_CHANGES = "last_calendar_changes"\n'
    if a_const not in text:
        print("  [VIRHE] KEY_CHANGES-ankkuria ei löytynyt: CalendarChangeTracker.kt")
        return False
    text = text.replace(
        a_const,
        a_const + '    private const val KEY_YEARLY_CHANGE_LOG = "yearly_change_log_v1"\n',
        1,
    )

    a_merge = "        saveChanges(context, pruned)\n    }"
    if a_merge not in text:
        print("  [VIRHE] mergeChanges saveChanges-ankkuria ei löytynyt: CalendarChangeTracker.kt")
        return False
    record_helpers = """        saveChanges(context, pruned)
        if (!DemoModeHelper.isDemoEnabled(context)) {
            recordYearlyChangeStatsLocked(context, newChanges)
        }
    }

    private fun recordYearlyChangeStatsLocked(context: Context, items: List<CalendarChangeItem>) {
        if (items.isEmpty()) return
        try {
            val prefs = context.applicationContext.numeronPrefs()
            val root = try {
                JSONObject(prefs.getString(KEY_YEARLY_CHANGE_LOG, "{}").orEmpty().ifBlank { "{}" })
            } catch (_: Exception) {
                JSONObject()
            }
            val zone = ZoneId.systemDefault()
            var changed = false
            for (item in items) {
                if (item.isAllDay) continue
                val date = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDate()
                val yearKey = date.year.toString()
                val yObj = root.optJSONObject(yearKey) ?: JSONObject()
                val keysArr = yObj.optJSONArray("k") ?: JSONArray()
                val existingKeys = HashSet<String>(keysArr.length() + 4)
                for (i in 0 until keysArr.length()) {
                    existingKeys.add(keysArr.optString(i))
                }
                val fp = "${item.type.name}|$date|${item.startMs}|${item.endMs}|${item.title.take(24)}"
                if (existingKeys.add(fp)) {
                    keysArr.put(fp)
                    while (keysArr.length() > 350) {
                        keysArr.remove(0)
                    }
                    when (item.type) {
                        ChangeType.ADDED -> yObj.put("a", yObj.optInt("a", 0) + 1)
                        ChangeType.MODIFIED -> yObj.put("m", yObj.optInt("m", 0) + 1)
                        ChangeType.REMOVED -> yObj.put("r", yObj.optInt("r", 0) + 1)
                    }
                    yObj.put("k", keysArr)
                    root.put(yearKey, yObj)
                    changed = true
                }
            }
            if (changed) {
                prefs.edit().putString(KEY_YEARLY_CHANGE_LOG, root.toString()).apply()
            }
        } catch (_: Exception) {
        }
    }

    fun getYearlyChangeCounts(context: Context, year: Int): Triple<Int, Int, Int> = synchronized(trackerLock) {
        var added = 0
        var modified = 0
        var removed = 0
        try {
            val raw = context.applicationContext.numeronPrefs().getString(KEY_YEARLY_CHANGE_LOG, "").orEmpty()
            if (raw.isNotBlank()) {
                val yObj = JSONObject(raw).optJSONObject(year.toString())
                if (yObj != null) {
                    added = yObj.optInt("a", 0)
                    modified = yObj.optInt("m", 0)
                    removed = yObj.optInt("r", 0)
                }
            }
        } catch (_: Exception) {
        }
        val zone = ZoneId.systemDefault()
        val live = getLastChanges(context).filter {
            !it.isAllDay && Instant.ofEpochMilli(it.startMs).atZone(zone).year == year
        }
        val liveAdded = live.count { it.type == ChangeType.ADDED }
        val liveMod = live.count { it.type == ChangeType.MODIFIED }
        val liveRem = live.count { it.type == ChangeType.REMOVED }
        Triple(maxOf(added, liveAdded), maxOf(modified, liveMod), maxOf(removed, liveRem))
    }"""
    text = text.replace(a_merge, record_helpers, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if '"yearly_change_log_v1"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    anchor = '        "yearly_commute_mode"\n'
    if anchor not in text:
        print("  [VIRHE] yearly_commute_mode-ankkuria ei löytynyt: SettingsBackupManager.kt")
        return False
    text = text.replace(
        anchor,
        '        "yearly_commute_mode",\n        "yearly_change_log_v1"\n',
        1,
    )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    changed = False

    if "R.string.allowance_effective_kta_label" not in text:
        a_gross = """                addEuroLine(
                    grossLabel,
                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),
                    boldValue = false
                )"""
        if a_gross not in text:
            print("  [VIRHE] addEuroLine(grossLabel)-ankkuria ei löytynyt: ShiftSummaryCardsHelper.kt")
            return False
        kta_block = a_gross + """
                if (summary.totalMinutes > 0 && euroEst.hourlyRate > 0.0) {
                    val workedHours = summary.totalMinutes / 60.0
                    val effectiveHourly = euroEst.hourlyRate + ((euroEst.totalAllowanceEuros + extraCompTotal) / workedHours)
                    val boostPct = Math.round(((effectiveHourly - euroEst.hourlyRate) / euroEst.hourlyRate) * 100.0).toInt()
                    val effStr = ShiftAllowanceHelper.formatEuros(effectiveHourly, en)
                    val ktaVal = if (boostPct > 0) {
                        DemoModeHelper.str(context, R.string.allowance_effective_kta_boost, effStr, boostPct)
                    } else {
                        "$effStr/h"
                    }
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_effective_kta_label),
                        ktaVal,
                        boldValue = true
                    )
                }"""
        text = text.replace(a_gross, kta_block, 1)
        changed = True

    if "YearlyInsightsHelper.buildRequestHitRateHeader(" not in text:
        a_req_loop = "        for (entry in entries) {"
        if a_req_loop not in text:
            print("  [VIRHE] for (entry in entries)-ankkuria ei löytynyt: ShiftSummaryCardsHelper.kt")
            return False
        hit_block = """        val hitStats = YearlyInsightsHelper.computeRequestHitStats(context, rangeStart, rangeEnd, strictStartInRange = false)
        val hitHeader = hitStats?.let { YearlyInsightsHelper.buildRequestHitRateHeader(context, it) }
        if (hitHeader != null) {
            box.addView(
                hitHeader,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
        }

"""
        text = text.replace(a_req_loop, hit_block + a_req_loop, 1)
        changed = True

    if changed and text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    changed = False

    if "YearlyShowcaseHelper.showHallOfFameDialog(" not in text:
        a_yearly_menu = """    addActionRow(
        label = DemoModeHelper.str(context, R.string.yearly_menu_action),
        iconRes = R.drawable.ic_list,
        iconTintHex = accentHex
    ) {
        YearlyReportHelper.showDialog(context, displayedMonth.year)
    }"""
        if a_yearly_menu not in text:
            print("  [VIRHE] yearly_menu_action-ankkuria ei löytynyt: NativeShiftsDialogs.kt")
            return False
        hof_menu = a_yearly_menu + """

    addActionRow(
        label = DemoModeHelper.str(context, R.string.hof_menu_action),
        iconRes = R.drawable.ic_list,
        iconTintHex = UiStyleHelper.warningIconHex(context)
    ) {
        YearlyShowcaseHelper.showHallOfFameDialog(context)
    }"""
        text = text.replace(a_yearly_menu, hof_menu, 1)
        changed = True

    if "YearlyInsightsHelper.buildPeriodWorkloadCard(" not in text:
        a_sum_box = """    root.addView(
        summaryBox,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
    )"""
        if a_sum_box not in text:
            print("  [VIRHE] summaryBox addView-ankkuria ei löytynyt: NativeShiftsDialogs.kt")
            return False
        wl_block = a_sum_box + """

    val periodWorkload = if (stats.shiftCount > 0) {
        YearlyInsightsHelper.computePeriodWorkload(context, periodStart, periodEnd, combinedMap)
    } else {
        null
    }
    if (periodWorkload != null) {
        root.addView(
            YearlyInsightsHelper.buildPeriodWorkloadCard(context, periodWorkload),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )
    }"""
        text = text.replace(a_sum_box, wl_block, 1)
        changed = True

    if changed and text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def patch_yearly_report_extras_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val effectiveHourlyRate: Double?" in text and "R.string.allowance_effective_kta_yearly_val" in text:
        print("  [OK - jo sovellettu] YearlyReportExtrasHelper.kt")
        return False

    a_bd = "        val combinedEuros: Double?\n    )"
    if a_bd not in text:
        print("  [VIRHE] YearlyAllowanceBreakdown-ankkuria ei löytynyt: YearlyReportExtrasHelper.kt")
        return False
    text = text.replace(
        a_bd,
        "        val combinedEuros: Double?,\n"
        "        val baseHourlyRate: Double? = null,\n"
        "        val effectiveHourlyRate: Double? = null\n"
        "    )",
        1,
    )

    a_vars = "        var hasAnyEuro = false\n"
    if a_vars not in text:
        print("  [VIRHE] hasAnyEuro-ankkuria ei löytynyt: YearlyReportExtrasHelper.kt")
        return False
    text = text.replace(
        a_vars,
        a_vars + "        var weightedBaseRateSum = 0.0\n        var weightedBaseMinutes = 0\n",
        1,
    )

    a_est = """            if (est != null) {
                hasAnyEuro = true
                evEurSum += est.eveningEuros
                niEurSum += est.nightEuros
                saEurSum += est.saturdayEuros
                suEurSum += est.sundayEuros
            }"""
    if a_est not in text:
        print("  [VIRHE] est != null -ankkuria ei löytynyt: YearlyReportExtrasHelper.kt")
        return False
    text = text.replace(
        a_est,
        """            if (est != null) {
                hasAnyEuro = true
                evEurSum += est.eveningEuros
                niEurSum += est.nightEuros
                saEurSum += est.saturdayEuros
                suEurSum += est.sundayEuros
                if (summary.totalMinutes > 0 && est.hourlyRate > 0.0) {
                    weightedBaseRateSum += est.hourlyRate * summary.totalMinutes
                    weightedBaseMinutes += summary.totalMinutes
                }
            }""",
        1,
    )

    a_allow_ctor = "            combinedEuros = combinedEur\n        )"
    if a_allow_ctor not in text:
        print("  [VIRHE] YearlyAllowanceBreakdown ctor-ankkuria ei löytynyt: YearlyReportExtrasHelper.kt")
        return False
    text = text.replace(
        a_allow_ctor,
        """            combinedEuros = combinedEur,
            baseHourlyRate = if (weightedBaseMinutes > 0) weightedBaseRateSum / weightedBaseMinutes.toDouble() else null,
            effectiveHourlyRate = if (weightedBaseMinutes > 0 && totalMinutes > 0 && combinedEur != null) {
                (weightedBaseRateSum / weightedBaseMinutes.toDouble()) + (combinedEur / (totalMinutes / 60.0))
            } else {
                null
            }
        )""",
        1,
    )

    a_tot_end = "        box.addView(totalRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))\n"
    if a_tot_end not in text:
        print("  [VIRHE] totalRow addView-ankkuria ei löytynyt: YearlyReportExtrasHelper.kt")
        return False
    kta_ui = """        box.addView(totalRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val baseKta = allow.baseHourlyRate
        val effKta = allow.effectiveHourlyRate
        if (baseKta != null && effKta != null && baseKta > 0.0 && effKta > baseKta) {
            val boostPct = Math.round(((effKta - baseKta) / baseKta) * 100.0).toInt()
            val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
            val ktaRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, pBg, 9f, pBd)
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }
            ktaRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_effective_kta_label)
                    setTextColor(UiStyleHelper.parseColorCached(pFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val baseStr = ShiftAllowanceHelper.formatEuros(baseKta, en)
            val effStr = ShiftAllowanceHelper.formatEuros(effKta, en)
            ktaRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_effective_kta_yearly_val, baseStr, effStr, boostPct)
                    setTextColor(UiStyleHelper.parseColorCached(pFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(
                ktaRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            )
        }
"""
    text = text.replace(a_tot_end, kta_ui, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportExtrasHelper.kt")
        return True
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if (
        "val insights: YearlyInsightsHelper.YearlyInsightsData?" in text
        and "YearlyInsightsHelper.appendYearlyInsightsSection(" in text
        and "YearlyShowcaseHelper.shareYearCardAsPng(" in text
        and "YearlyShowcaseHelper.showHallOfFameDialog(" in text
    ):
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    if "val insights: YearlyInsightsHelper.YearlyInsightsData?" not in text:
        pat_data = re.compile(r'(data class YearlyReportData\([\s\S]*?)(\n    \))')
        m = pat_data.search(text)
        if not m:
            print("  [VIRHE] YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        body = m.group(1).rstrip()
        if not body.endswith(","):
            body += ","
        text = text[:m.start()] + body + "\n        val insights: YearlyInsightsHelper.YearlyInsightsData? = null" + m.group(2) + text[m.end():]

    if "YearlyInsightsHelper.computeYearlyInsights(" not in text:
        pat_ret = re.compile(r'(        return YearlyReportData\([\s\S]*?)(\n        \))')
        m_ret = pat_ret.search(text)
        if not m_ret:
            print("  [VIRHE] return YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        ret_body = m_ret.group(1).rstrip()
        if not ret_body.endswith(","):
            ret_body += ","
        ins_calc = """        val insights = if (includeComparison) {
            YearlyInsightsHelper.computeYearlyInsights(
                context = context,
                year = year,
                allDays = allDays,
                coveredMonths = coveredMonths
            )
        } else {
            null
        }

"""
        text = (
            text[:m_ret.start()]
            + ins_calc
            + ret_body
            + "\n            insights = insights"
            + m_ret.group(2)
            + text[m_ret.end():]
        )

    text = text.replace(
        "    private fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {",
        "    fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {",
        1,
    )

    if "YearlyShowcaseHelper.showHallOfFameDialog(" not in text:
        old_title_view = """        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_report_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )"""
        new_title_view = """        val topTitleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topTitleRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_report_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val (hofBg, hofBd, hofFg) = UiStyleHelper.warningColors(context)
        topTitleRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_chip_label)
                setTextColor(UiStyleHelper.parseColorCached(hofFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, hofBg, 99f, strokeHex = hofBd)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    YearlyShowcaseHelper.showHallOfFameDialog(context)
                }
            }
        )
        root.addView(topTitleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""
        if old_title_view not in text:
            print("  [VIRHE] yearly_report_title-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(old_title_view, new_title_view, 1)

    if "YearlyShowcaseHelper.shareYearCardAsPng(" not in text:
        a_btn_pdf_end = """        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.positiveButtonBg(context, 12f)
            isEnabled = false
            alpha = 0.55f
        }"""
        if a_btn_pdf_end not in text:
            print("  [VIRHE] btnPdf-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        btn_share_decl = a_btn_pdf_end + """
        val btnShareCard = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_share_card_btn)
            isAllCaps = false
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            isEnabled = false
            alpha = 0.55f
        }"""
        text = text.replace(a_btn_pdf_end, btn_share_decl, 1)

        text = text.replace(
            "            btnPdf.isEnabled = true\n            btnPdf.alpha = 1f",
            "            btnPdf.isEnabled = true\n            btnPdf.alpha = 1f\n            btnShareCard.isEnabled = report.totalShifts > 0\n            btnShareCard.alpha = if (report.totalShifts > 0) 1f else 0.55f",
            1,
        )
        text = re.sub(
            r'([ \t]+)btnPdf\.isEnabled = false\n\1btnPdf\.alpha = 0\.55f',
            r'\1btnPdf.isEnabled = false\n\1btnPdf.alpha = 0.55f\n\1btnShareCard.isEnabled = false\n\1btnShareCard.alpha = 0.55f',
            text,
        )

        old_btn_row_add = """        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 1f))"""
        new_btn_row_add = """        btnShareCard.setOnClickListener {
            val rep = currentReport ?: return@setOnClickListener
            UiStyleHelper.performTickHaptic(it)
            YearlyShowcaseHelper.shareYearCardAsPng(context, rep)
        }
        btnRow.addView(btnShareCard, LayoutParams(0, dp(42), 1.08f).apply { marginEnd = dp(6) })
        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 0.96f).apply { marginEnd = dp(6) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 0.96f))"""
        if old_btn_row_add not in text:
            print("  [VIRHE] btnRow.addView-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(old_btn_row_add, new_btn_row_add, 1)

    if "YearlyInsightsHelper.appendYearlyInsightsSection(" not in text:
        a_bar = "            YearlyReportExtrasHelper.appendComparisonAndBarChart(context, contentHost, report)"
        if a_bar not in text:
            print("  [VIRHE] appendComparisonAndBarChart-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(
            a_bar,
            a_bar
            + "\n            report.insights?.let { ins ->\n"
            + "                YearlyInsightsHelper.appendYearlyInsightsSection(context, contentHost, report, ins)\n"
            + "            }",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    if write_new_kt(pkg / "YearlyInsightsHelper.kt", YEARLY_INSIGHTS_HELPER_KT, "YearlyInsightsHelper.kt"):
        changed += 1
    if write_new_kt(pkg / "YearlyShowcaseHelper.kt", YEARLY_SHOWCASE_HELPER_KT, "YearlyShowcaseHelper.kt"):
        changed += 1

    for fname, fn in [
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("YearlyReportExtrasHelper.kt", patch_yearly_report_extras_helper),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
