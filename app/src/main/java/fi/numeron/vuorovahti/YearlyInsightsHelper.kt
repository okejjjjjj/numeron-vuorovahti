package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import kotlin.math.abs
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
        val bestTypeTotal: Int = 0,
        val mostCommonTypeLabel: String? = null,
        val mostCommonTypeCount: Int = 0,
        val weekdayCount: Int = 0,
        val weekendCount: Int = 0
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

    data class StampAccuracyStats(
        val matchedShifts: Int,
        val inSampleCount: Int,
        val outSampleCount: Int,
        val onTimeCount: Int,
        val totalStampsCompared: Int,
        val onTimePercent: Int,
        val avgStartDeltaMinutes: Double?,
        val avgEndDeltaMinutes: Double?
    )

    data class YearlyInsightsData(
        val year: Int,
        val hourlyMinutes: IntArray,
        val dayCodes: IntArray,
        val dayLabels: Array<String>,
        val requestHits: RequestHitStats?,
        val volatility: ScheduleVolatilityStats?,
        val stampAccuracy: StampAccuracyStats? = null
    )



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
        val unitMergeMap = ShiftDomainUtils.getUnitMergeMap(context)
        val checkOther = DemoModeHelper.isHighlightOtherLocationEnabled(context) && homeUnit.isNotEmpty()

        var shiftCount = 0
        var totalMinutes = 0
        var shortRestCount = 0
        var longestStreak = 0
        var nightCount = 0
        var maxNightStreak = 0
        var curNightStreak = 0
        var otherShiftCount = 0
        val otherUnitsSet = HashSet<String>()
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
            val bundledShifts = ShiftDomainUtils.bundleConsecutiveDisplayShifts(day?.shifts.orEmpty())
            if (bundledShifts.isNotEmpty()) {
                curStreak++
                if (curStreak > longestStreak) longestStreak = curStreak
                if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) {
                    workedWeekendDays++
                }
                var dayHasNight = false
                var dayFirstStartZdt: ZonedDateTime? = null
                var dayLastEndZdt: ZonedDateTime? = null
                for (bundled in bundledShifts) {
                    shiftCount++
                    if (ShiftDomainUtils.classifyShift(bundled.primary) == ShiftDomainUtils.ShiftCategory.NIGHT) {
                        nightCount++
                        dayHasNight = true
                    }
                    var bundledHasOther = false
                    for (part in bundled.parts) {
                        totalMinutes += ShiftDomainUtils.shiftDurationMinutes(d, part)
                        if (checkOther && part.location.isNotBlank() && ShiftDomainUtils.isOtherLocation(homeUnit, unitMergeMap, part.location, part.rawTitle)) {
                            bundledHasOther = true
                            val resolvedLoc = ShiftDomainUtils.resolveMergedUnitName(part.location, unitMergeMap)
                            otherUnitsSet.add(ShiftDomainUtils.normalizeUnitToken(resolvedLoc).ifBlank { resolvedLoc.trim().lowercase() })
                        }
                        val (sZdt, eZdt) = ShiftDomainUtils.resolveShiftZonedBounds(d, part.startMinutes, part.endMinutes, zone)
                        if (dayFirstStartZdt == null || sZdt.isBefore(dayFirstStartZdt)) {
                            dayFirstStartZdt = sZdt
                        }
                        if (dayLastEndZdt == null || eZdt.isAfter(dayLastEndZdt)) {
                            dayLastEndZdt = eZdt
                        }
                    }
                    if (bundledHasOther) {
                        otherShiftCount++
                    }
                }
                val prevE = prevEndZdt
                val firstS = dayFirstStartZdt
                if (prevE != null && firstS != null) {
                    val gapMins = Duration.between(prevE, firstS).toMinutes()
                    if (gapMins in 60L until 11L * 60L) {
                        shortRestCount++
                    }
                }
                val lastE = dayLastEndZdt
                if (lastE != null && (prevEndZdt == null || lastE.isAfter(prevEndZdt))) {
                    prevEndZdt = lastE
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
        score += otherShiftCount * 4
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
            otherUnitCount = otherUnitsSet.size,
            workedWeekendDays = workedWeekendDays
        )
    }

    fun buildPeriodWorkloadCard(context: Context, info: PeriodWorkloadInfo): LinearLayout {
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
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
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
                setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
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
            LayoutParams(0, context.dp(6), fillWeight)
        )
        if (restWeight > 0f) {
            track.addView(View(context), LayoutParams(0, context.dp(6), restWeight))
        }
        card.addView(
            track,
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply {
                topMargin = context.dp(8)
                bottomMargin = context.dp(7)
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
            val label = if (info.otherUnitCount == 1) {
                DemoModeHelper.str(context, R.string.workload_factor_other_unit)
            } else {
                DemoModeHelper.str(context, R.string.workload_factor_other_units, info.otherUnitCount)
            }
            factors.add(label)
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
        var weekdayCount = 0
        var weekendCount = 0
        val typeStats = LinkedHashMap<String, Pair<Int, Int>>()
        val allTypeCounts = LinkedHashMap<String, Int>()

        for (item in matching) {
            val code = ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)
            val label = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).ifBlank {
                DemoModeHelper.str(context, R.string.ui_2b9745b6)
            }
            allTypeCounts[label] = (allTypeCounts[label] ?: 0) + 1
            val fDate = item.dateFrom
            if (fDate != null) {
                val tDate: LocalDate = (item.dateTo ?: fDate).let { if (it.isBefore(fDate)) fDate else it }
                var touchesWknd = false
                var dCur: LocalDate = fDate
                var guard = 0
                while (!dCur.isAfter(tDate) && guard < 14) {
                    if (dCur.dayOfWeek == DayOfWeek.SATURDAY || dCur.dayOfWeek == DayOfWeek.SUNDAY) {
                        touchesWknd = true
                        break
                    }
                    dCur = dCur.plusDays(1)
                    guard++
                }
                if (touchesWknd) weekendCount++ else weekdayCount++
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

        val mostCommon = allTypeCounts.entries.maxByOrNull { it.value }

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
            bestTypeTotal = bestEntry?.value?.second ?: 0,
            mostCommonTypeLabel = mostCommon?.key,
            mostCommonTypeCount = mostCommon?.value ?: 0,
            weekdayCount = weekdayCount,
            weekendCount = weekendCount
        )
    }

    /**
     * Kompakti osumaprosenttipalkki kuukausi- ja jaksoyhteenvedon OMAT TOIVEET -kortin yläosaan.
     */
    fun buildRequestHitRateHeader(context: Context, stats: RequestHitStats): LinearLayout? {
        val pct = stats.hitPercent ?: return null
        val (pillBg, pillBd, pillFg) = when {
            pct >= 75 -> UiStyleHelper.positiveColors(context)
            pct >= 45 -> UiStyleHelper.warningColors(context)
            else -> UiStyleHelper.negativeColors(context)
        }
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardHex(context), 10f)
            setPadding(context.dp(10), context.dp(7), context.dp(10), context.dp(7))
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
                setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        box.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        box.addView(
            buildRequestBreakdownBar(context, stats),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(5)).apply { topMargin = context.dp(6) }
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

    internal const val MIN_STAMP_ACCURACY_SHIFTS = 15
    internal const val MIN_STAMP_ACCURACY_SAMPLES = 24

    internal fun computeStampAccuracyPure(
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        stampRows: List<StampHistoryRow>,
        zone: ZoneId = ZoneId.systemDefault(),
        minMatchedShifts: Int = MIN_STAMP_ACCURACY_SHIFTS,
        minStampsCompared: Int = MIN_STAMP_ACCURACY_SAMPLES
    ): StampAccuracyStats? {
        if (allDays.isEmpty() || stampRows.isEmpty()) return null
        val matchedDates = HashSet<LocalDate>()
        var inCount = 0
        var outCount = 0
        var inDeltaSum = 0L
        var outDeltaSum = 0L
        var onTimeCount = 0
        val seenStampKeys = HashSet<String>()
        val dedupedRows = LinkedHashMap<String, StampHistoryRow>(stampRows.size)
        for ((idx, row) in stampRows.withIndex()) {
            val cleanId = row.rowId.trim().takeIf { it.isNotEmpty() && it != "0" }
            val k = if (cleanId != null) "id:$cleanId" else "pos:$idx"
            dedupedRows[k] = row
        }

        for (row in dedupedRows.values) {
            val dt = ShiftDomainUtils.parseStampRowDateTime(row) ?: continue
            val stampDate = dt.toLocalDate()
            val isPrevYearEveIn = stampDate.year == year - 1 && stampDate.monthValue == 12 && stampDate.dayOfMonth == 31 && row.isIn
            val isNextYearNewYearOut = stampDate.year == year + 1 && stampDate.monthValue == 1 && stampDate.dayOfMonth == 1 && !row.isIn
            if (stampDate.year != year && !isPrevYearEveIn && !isNextYearNewYearOut) {
                continue
            }
            val dedupKey = "${dt}_${row.isIn}"
            if (!seenStampKeys.add(dedupKey)) continue
            val stampZdt = dt.atZone(zone)

            var bestAbsDiff = Long.MAX_VALUE
            var bestSignedDiff = 0L
            var bestShiftDate: LocalDate? = null

            val candidateDates = if (row.isIn) {
                listOf(stampDate, stampDate.plusDays(1))
            } else {
                listOf(stampDate, stampDate.minusDays(1))
            }
            for (cDate in candidateDates) {
                if (cDate.year != year) continue
                val day = allDays[cDate] ?: continue
                if (day.shifts.isEmpty()) continue
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                    val firstPart = bundled.parts.first()
                    val lastPart = bundled.parts.last()
                    val (sZdt, _) = ShiftDomainUtils.resolveShiftZonedBounds(cDate, firstPart.startMinutes, firstPart.endMinutes, zone)
                    val (_, eZdt) = ShiftDomainUtils.resolveShiftZonedBounds(cDate, lastPart.startMinutes, lastPart.endMinutes, zone)
                    val targetZdt = if (row.isIn) sZdt else eZdt
                    val diffMins = Duration.between(targetZdt, stampZdt).toMinutes()
                    val absDiff = abs(diffMins)
                    if (absDiff <= 120L && absDiff < bestAbsDiff) {
                        bestAbsDiff = absDiff
                        bestSignedDiff = diffMins
                        bestShiftDate = cDate
                    }
                }
            }
            if (bestShiftDate != null) {
                matchedDates.add(bestShiftDate)
                if (row.isIn) {
                    inCount++
                    inDeltaSum += bestSignedDiff
                } else {
                    outCount++
                    outDeltaSum += bestSignedDiff
                }
                if (bestAbsDiff <= 5L) {
                    onTimeCount++
                }
            }
        }
        val totalCompared = inCount + outCount
        if (matchedDates.size < minMatchedShifts || totalCompared < minStampsCompared) return null
        val onTimePct = ((onTimeCount.toDouble() / totalCompared.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        return StampAccuracyStats(
            matchedShifts = matchedDates.size,
            inSampleCount = inCount,
            outSampleCount = outCount,
            onTimeCount = onTimeCount,
            totalStampsCompared = totalCompared,
            onTimePercent = onTimePct,
            avgStartDeltaMinutes = if (inCount > 0) inDeltaSum.toDouble() / inCount.toDouble() else null,
            avgEndDeltaMinutes = if (outCount > 0) outDeltaSum.toDouble() / outCount.toDouble() else null
        )
    }

    internal fun computeHourlyMinutes(
        allDays: Map<LocalDate, CalendarDisplayDay>,
        year: Int
    ): IntArray {
        val hourlyMinutes = IntArray(24)
        for ((d, day) in allDays) {
            if (d.year != year || day.shifts.isEmpty()) continue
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
        }
        return hourlyMinutes
    }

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
                val bundledDay = ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)
                val cats = bundledDay.map { ShiftDomainUtils.classifyShift(it.primary) }
                dayCodes[idx] = when {
                    ShiftDomainUtils.ShiftCategory.NIGHT in cats -> DAY_CODE_NIGHT
                    ShiftDomainUtils.ShiftCategory.EVENING in cats -> DAY_CODE_EVENING
                    else -> DAY_CODE_MORNING
                }
                val shTxt = bundledDay.joinToString(", ") { "${it.primary.startText}–${it.primary.endText}" }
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
        val stampRows = if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.getDemoStampHistoryRows(context)
        } else {
            NumeronCacheStore.loadStampHistoryForAccuracy(context)
        }
        val stampAccuracy = computeStampAccuracyPure(year, allDays, stampRows)

        return YearlyInsightsData(
            year = year,
            hourlyMinutes = hourlyMinutes,
            dayCodes = dayCodes,
            dayLabels = dayLabels,
            requestHits = reqHits,
            volatility = volatility,
            stampAccuracy = stampAccuracy
        )
    }

    internal fun appendShiftClock24hSection(
        context: Context,
        parent: LinearLayout,
        hourlyMinutes: IntArray
    ) {
        if (hourlyMinutes.size < 24 || hourlyMinutes.none { it > 0 }) return
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val prefs = context.numeronPrefs()
        val (morningColor, eveningColor, nightColor) = UiStyleHelper.shiftCategoryColors(prefs)

        val peakH = hourlyMinutes.indices.maxByOrNull { hourlyMinutes[it] } ?: 0
        val peakMins = hourlyMinutes[peakH]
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
            setPadding(0, context.dp(2), 0, context.dp(6))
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
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }
        val clockView = ShiftClock24hView(
            context = context,
            hourlyMinutes = hourlyMinutes,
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
                    val hrs = ShiftDomainUtils.formatHoursDecimal(hourlyMinutes[hIdx], en)
                    clockDetailTv.text = DemoModeHelper.str(context, R.string.yearly_clock_sel_label, hStr, hrs)
                }
            }
        )
        clockCard.addView(clockView, LayoutParams(context.dp(146), context.dp(146)).apply { marginEnd = context.dp(12) })

        val mMins = (6..13).sumOf { hourlyMinutes[it] }
        val eMins = (14..21).sumOf { hourlyMinutes[it] }
        val nMins = (22..23).sumOf { hourlyMinutes[it] } + (0..5).sumOf { hourlyMinutes[it] }
        val totMins = (mMins + eMins + nMins).coerceAtLeast(1).toDouble()

        val sideCol = LinearLayout(context).apply { orientation = VERTICAL }
        fun addClockBand(dotColor: Int, labelRes: Int, mins: Int) {
            val pct = ((mins / totMins) * 100.0).roundToInt()
            val r = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            val top = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(
                View(context).apply {
                    background = UiStyleHelper.ovalBg(dotColor)
                },
                LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(6) }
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
                    setPadding(context.dp(14), context.dp(1), 0, 0)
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
                setPadding(0, context.dp(4), 0, 0)
            }
        )
        clockCard.addView(sideCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(clockCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
    }

    fun appendYearlyInsightsSection(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData,
        insights: YearlyInsightsData
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val prefs = context.numeronPrefs()
        val (morningColor, eveningColor, nightColor) = UiStyleHelper.shiftCategoryColors(prefs)
        val vacColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
        val sickColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
        val otherAbsColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))

        // 1. 24h vuorokello
        if (report.totalShifts > 0 && insights.hourlyMinutes.any { it > 0 }) {
            appendShiftClock24hSection(context, parent, insights.hourlyMinutes)
        }

        // 2. Vuoden värikartta (52-viikon ruudukko)
        if (report.totalShifts > 0 || report.sickDays > 0 || report.otherAbsenceDays > 0) {
            val mapHeader = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(2), 0, context.dp(6))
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
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(8))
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
            mapCard.addView(colorMapView, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(86)))

            val legendRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(6), 0, 0)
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
                    LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(4) }
                )
                legendRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, labelRes)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(9) }
                )
            }
            addLegendDot(morningColor, R.string.yearly_type_morning)
            addLegendDot(eveningColor, R.string.yearly_type_evening)
            addLegendDot(nightColor, R.string.yearly_type_night)
            addLegendDot(vacColor, R.string.colormap_legend_vacation)
            addLegendDot(sickColor, R.string.colormap_legend_sick)
            mapCard.addView(legendRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            parent.addView(mapCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
                        setPadding(0, context.dp(2), 0, context.dp(6))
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
                    background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                    setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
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
                        setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(12) }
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
                            setPadding(0, context.dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                val charParts = ArrayList<String>(2)
                if (rh.mostCommonTypeLabel != null && rh.mostCommonTypeCount >= 2) {
                    charParts.add(
                        DemoModeHelper.str(
                            context,
                            R.string.yearly_req_char_top_type,
                            rh.mostCommonTypeLabel,
                            rh.mostCommonTypeCount
                        )
                    )
                }
                val datedTotal = rh.weekdayCount + rh.weekendCount
                if (datedTotal >= 2) {
                    val wkndPct = ((rh.weekendCount.toDouble() / datedTotal.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                    val wkdayPct = 100 - wkndPct
                    charParts.add(DemoModeHelper.str(context, R.string.yearly_req_char_split, wkdayPct, wkndPct))
                }
                if (charParts.isNotEmpty()) {
                    infoCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(
                                context,
                                R.string.yearly_req_char_line,
                                charParts.joinToString(" • ")
                            )
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, context.dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                top.addView(infoCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                reqCard.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (rh.decided > 0) {
                    reqCard.addView(
                        buildRequestBreakdownBar(context, rh),
                        LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply { topMargin = context.dp(8) }
                    )
                }
                parent.addView(reqCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
                    setPadding(0, context.dp(2), 0, context.dp(6))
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
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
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
                    setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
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
                        setPadding(0, context.dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            val perMoStr = ShiftDomainUtils.formatDecimal(perMonth, en, 1)
            volCard.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_volatility_avg_mo, perMoStr)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, context.dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            parent.addView(volCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
        }

        // 5. Leimaustarkkuus (näytetään vain kun vuodelta on vuoroihin osuvaa leimausdataa)
        insights.stampAccuracy?.let { sa ->
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_stamp_acc_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                    setPadding(0, context.dp(2), 0, context.dp(6))
                }
            )
            val (aBg, aBd, aFg) = when {
                sa.onTimePercent >= 75 -> UiStyleHelper.positiveColors(context)
                sa.onTimePercent >= 50 -> UiStyleHelper.infoColors(context)
                else -> UiStyleHelper.warningColors(context)
            }
            val accCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            }
            val top = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_stamp_acc_ontime_val, sa.onTimePercent)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            top.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_stamp_acc_pill, sa.onTimeCount, sa.totalStampsCompared)
                    setTextColor(UiStyleHelper.parseColorCached(aFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, aBg, 99f, aBd)
                    setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            accCard.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            fun formatDeltaPhrase(avgMins: Double, isIn: Boolean): String {
                val rounded = avgMins.roundToInt()
                val dirRes = if (isIn) R.string.yearly_stamp_acc_in_prefix else R.string.yearly_stamp_acc_out_prefix
                val dirPrefix = DemoModeHelper.str(context, dirRes)
                return when {
                    rounded == 0 -> DemoModeHelper.str(context, R.string.yearly_stamp_acc_exact, dirPrefix)
                    rounded < 0 -> DemoModeHelper.str(context, R.string.yearly_stamp_acc_early, dirPrefix, abs(rounded))
                    else -> DemoModeHelper.str(context, R.string.yearly_stamp_acc_late, dirPrefix, rounded)
                }
            }
            val deltaParts = ArrayList<String>(2)
            sa.avgStartDeltaMinutes?.let { deltaParts.add(formatDeltaPhrase(it, isIn = true)) }
            sa.avgEndDeltaMinutes?.let { deltaParts.add(formatDeltaPhrase(it, isIn = false)) }
            if (deltaParts.isNotEmpty()) {
                accCard.addView(
                    TextView(context).apply {
                        text = deltaParts.joinToString(" • ")
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, context.dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            accCard.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_stamp_acc_basis, sa.matchedShifts)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, context.dp(3), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            parent.addView(accCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
                    val ch = shortMonths.getOrElse(mo - 1) { "$mo" }.take(1).uppercase(DemoModeHelper.appLocale(context))
                    canvas.drawText(ch, lx, topMargin - UiStyleHelper.dpF(context, 3f), labelPaint)
                    lastLabelX = lx
                }
            }

            labelPaint.textAlign = Paint.Align.CENTER
            for (row in intArrayOf(0, 2, 4, 6)) {
                val ch = weekdaysShort.getOrElse(row) { "" }.take(1).uppercase(DemoModeHelper.appLocale(context))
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
