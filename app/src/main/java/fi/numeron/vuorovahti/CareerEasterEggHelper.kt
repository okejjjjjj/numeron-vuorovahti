package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

internal enum class RareDayKind {
    FRIDAY_13TH,
    LEAP_DAY,
    DST_CHANGE,
    SUMMER_SOLSTICE,
    WINTER_SOLSTICE
}

internal data class RareDayBadge(
    val kind: RareDayKind,
    val glyph: String,
    val shortLabel: String,
    val fullLabel: String
)

internal data class CareerTotalsSnapshot(
    val totalMins: Long,
    val nightMins: Long,
    val morningShifts: Long,
    val eveningShifts: Long,
    val nightShifts: Long,
    val shiftCount: Long,
    val weekendShifts: Long,
    val totalCommuteKm: Double,
    val firstYear: Int?,
    val lastYear: Int?,
    val coveredMonths: Int
)

internal data class StreakFinishBanner(
    val kind: String,
    val message: String
)

internal object CareerEasterEggHelper {

    fun detectRareDay(
        context: Context,
        date: LocalDate,
        zone: ZoneId = ZoneId.systemDefault()
    ): RareDayBadge? {
        if (date.monthValue == 2 && date.dayOfMonth == 29) {
            return RareDayBadge(
                kind = RareDayKind.LEAP_DAY,
                glyph = "29",
                shortLabel = DemoModeHelper.str(context, R.string.rare_day_leap_short),
                fullLabel = DemoModeHelper.str(context, R.string.rare_day_leap_full)
            )
        }
        if (date.dayOfWeek == DayOfWeek.FRIDAY && date.dayOfMonth == 13) {
            return RareDayBadge(
                kind = RareDayKind.FRIDAY_13TH,
                glyph = "♣",
                shortLabel = DemoModeHelper.str(context, R.string.rare_day_fri13_short),
                fullLabel = DemoModeHelper.str(context, R.string.rare_day_fri13_full)
            )
        }
        val startOffset = zone.rules.getOffset(date.atStartOfDay(zone).toInstant())
        val endOffset = zone.rules.getOffset(date.plusDays(1).atStartOfDay(zone).toInstant())
        if (startOffset != endOffset) {
            val diffHours = (endOffset.totalSeconds - startOffset.totalSeconds) / 3600
            val sign = if (diffHours > 0) "+${diffHours}h" else "${diffHours}h"
            return RareDayBadge(
                kind = RareDayKind.DST_CHANGE,
                glyph = "⌚",
                shortLabel = DemoModeHelper.str(context, R.string.rare_day_dst_short, sign),
                fullLabel = DemoModeHelper.str(context, R.string.rare_day_dst_full, sign)
            )
        }
        if (date.monthValue == 6 && (date.dayOfMonth == 20 || date.dayOfMonth == 21)) {
            return RareDayBadge(
                kind = RareDayKind.SUMMER_SOLSTICE,
                glyph = "☀",
                shortLabel = DemoModeHelper.str(context, R.string.rare_day_summer_short),
                fullLabel = DemoModeHelper.str(context, R.string.rare_day_summer_full)
            )
        }
        if (date.monthValue == 12 && (date.dayOfMonth == 21 || date.dayOfMonth == 22)) {
            return RareDayBadge(
                kind = RareDayKind.WINTER_SOLSTICE,
                glyph = "☾",
                shortLabel = DemoModeHelper.str(context, R.string.rare_day_winter_short),
                fullLabel = DemoModeHelper.str(context, R.string.rare_day_winter_full)
            )
        }
        return null
    }

    fun detectCompletedStreakFinish(
        context: Context,
        shifts: List<WorkShift>,
        completedOutDt: LocalDateTime
    ): StreakFinishBanner? {
        val raw = detectCompletedStreakFinish(shifts, completedOutDt, DemoModeHelper.isEnglish(context)) ?: return null
        val count = Regex("^(\\d+)").find(raw.message)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return raw
        val localizedMsg = when (raw.kind) {
            "NIGHT_STREAK" -> DemoModeHelper.str(context, R.string.streak_finish_night_msg, count)
            "SIX_SHIFT_STREAK" -> DemoModeHelper.str(context, R.string.streak_finish_six_msg, count)
            else -> raw.message
        }
        return raw.copy(message = localizedMsg)
    }

    fun detectRareDay(
        date: LocalDate,
        en: Boolean,
        zone: ZoneId = ZoneId.systemDefault()
    ): RareDayBadge? {
        if (date.monthValue == 2 && date.dayOfMonth == 29) {
            return RareDayBadge(
                kind = RareDayKind.LEAP_DAY,
                glyph = "29",
                shortLabel = if (en) "Leap day" else "Karkauspv",
                fullLabel = if (en) "Leap day (Feb 29)" else "Karkauspäivä (29.2.)"
            )
        }
        if (date.dayOfWeek == DayOfWeek.FRIDAY && date.dayOfMonth == 13) {
            return RareDayBadge(
                kind = RareDayKind.FRIDAY_13TH,
                glyph = "♣",
                shortLabel = if (en) "Fri 13th" else "Pe 13.",
                fullLabel = if (en) "Friday the 13th" else "Perjantai 13."
            )
        }
        val startOffset = zone.rules.getOffset(date.atStartOfDay(zone).toInstant())
        val endOffset = zone.rules.getOffset(date.plusDays(1).atStartOfDay(zone).toInstant())
        if (startOffset != endOffset) {
            val diffHours = (endOffset.totalSeconds - startOffset.totalSeconds) / 3600
            val sign = if (diffHours > 0) "+${diffHours}h" else "${diffHours}h"
            return RareDayBadge(
                kind = RareDayKind.DST_CHANGE,
                glyph = "⌚",
                shortLabel = if (en) "DST $sign" else "Kello $sign",
                fullLabel = if (en) "Clock change ($sign)" else "Kellonsiirto ($sign)"
            )
        }
        if (date.monthValue == 6 && (date.dayOfMonth == 20 || date.dayOfMonth == 21)) {
            return RareDayBadge(
                kind = RareDayKind.SUMMER_SOLSTICE,
                glyph = "☀",
                shortLabel = if (en) "Longest day" else "Vuoden pisin pv",
                fullLabel = if (en) "Summer solstice (longest day)" else "Vuoden pisin päivä (kesäpäivänseisaus)"
            )
        }
        if (date.monthValue == 12 && (date.dayOfMonth == 21 || date.dayOfMonth == 22)) {
            return RareDayBadge(
                kind = RareDayKind.WINTER_SOLSTICE,
                glyph = "☾",
                shortLabel = if (en) "Shortest day" else "Vuoden lyhin pv",
                fullLabel = if (en) "Winter solstice (shortest day)" else "Vuoden lyhin päivä (talvipäivänseisaus)"
            )
        }
        return null
    }

    fun detectCompletedStreakFinish(
        shifts: List<WorkShift>,
        completedOutDt: LocalDateTime,
        en: Boolean
    ): StreakFinishBanner? {
        val workShifts: List<WorkShift> = shifts
            .filter { ws -> !ws.isAllDayLeave }
            .sortedBy { ws -> ws.start }
        if (workShifts.isEmpty()) return null

        val completedIdx: Int = workShifts.indexOfFirst { ws ->
            Duration.between(ws.end, completedOutDt).abs().toMinutes() <= 90L
        }
        if (completedIdx < 0) return null

        val nextShift: WorkShift? = workShifts.getOrNull(completedIdx + 1)
        val hasLongRestAfter: Boolean = nextShift == null ||
            Duration.between(completedOutDt, nextShift.start).toMinutes() >= 24L * 60L
        if (!hasLongRestAfter) return null

        val completedShift: WorkShift = workShifts[completedIdx]
        val completedIsNight: Boolean =
            ShiftDomainUtils.classifyShift(completedShift) == ShiftDomainUtils.ShiftCategory.NIGHT

        if (completedIsNight) {
            var nightRun = 1
            var anchorDate = completedShift.start.toLocalDate()
            var idx = completedIdx - 1
            while (idx >= 0) {
                val prev: WorkShift = workShifts[idx]
                val isNight: Boolean = ShiftDomainUtils.classifyShift(prev) == ShiftDomainUtils.ShiftCategory.NIGHT
                if (!isNight) break
                val dayDiff: Long = ChronoUnit.DAYS.between(prev.start.toLocalDate(), anchorDate)
                if (dayDiff == 0L) {
                    idx--
                } else if (dayDiff == 1L) {
                    nightRun++
                    anchorDate = prev.start.toLocalDate()
                    idx--
                } else {
                    break
                }
            }
            if (nightRun >= 2) {
                return StreakFinishBanner(
                    kind = "NIGHT_STREAK",
                    message = if (en) {
                        "$nightRun-night run wrapped — sleep well"
                    } else {
                        "$nightRun yövuoron putki taputeltu – hyviä unia"
                    }
                )
            }
        } else {
            var nonNightRun = 1
            var anchorDate = completedShift.start.toLocalDate()
            var idx = completedIdx - 1
            while (idx >= 0) {
                val prev: WorkShift = workShifts[idx]
                val isNight: Boolean = ShiftDomainUtils.classifyShift(prev) == ShiftDomainUtils.ShiftCategory.NIGHT
                if (isNight) break
                val dayDiff: Long = ChronoUnit.DAYS.between(prev.start.toLocalDate(), anchorDate)
                if (dayDiff == 0L) {
                    idx--
                } else if (dayDiff == 1L) {
                    nonNightRun++
                    anchorDate = prev.start.toLocalDate()
                    idx--
                } else {
                    break
                }
            }
            if (nonNightRun >= 6) {
                return StreakFinishBanner(
                    kind = "SIX_SHIFT_STREAK",
                    message = if (en) {
                        "$nonNightRun shifts in a row done — time to recharge"
                    } else {
                        "$nonNightRun työvuoroa putkeen – nyt kunnon lepo"
                    }
                )
            }
        }
        return null
    }

    private fun readCareerTotals(context: Context): CareerTotalsSnapshot {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoShifts = lazy { DemoModeHelper.generateDemoWorkShifts(context) }
        val fallbackShifts = lazy { CalendarSyncHelper.loadCachedShifts(context).orEmpty() }
        val commuteMap = YearlyReportHelper.getUnitCommuteKmMap(context)
        val unitMergeMap = YearlyReportHelper.getUnitMergeMap(context)
        val today = LocalDate.now()
        val years = YearDataLoader.resolveYearsWithData(context, maxYear = today.year)
        val memo = HashMap<Long, MonthDisplayData?>()

        var totalMins = 0L
        var nightMins = 0L
        var morningShifts = 0L
        var eveningShifts = 0L
        var nightShifts = 0L
        var shiftCount = 0L
        var weekendShifts = 0L
        var totalCommuteKm = 0.0
        var firstYear: Int? = null
        var lastYear: Int? = null
        var coveredMonths = 0

        for (year in years) {
            val maxMonth = if (year == today.year) today.monthValue else 12
            for (month in 1..maxMonth) {
                val monthData = YearDataLoader.loadMonth(
                    context = context,
                    year = year,
                    month = month,
                    isDemo = isDemo,
                    demoShifts = demoShifts,
                    fallbackShifts = fallbackShifts,
                    memo = memo
                ) ?: continue
                var monthHasWork = false
                for ((date, day) in monthData.days) {
                    if (date.year != year || date.monthValue != month || date.isAfter(today)) continue
                    if (day.shifts.isEmpty()) continue
                    monthHasWork = true
                    val bundledList = ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)
                    if (bundledList.isEmpty()) continue
                    val dayUnitMins = LinkedHashMap<String, Int>()
                    for (b in bundledList) {
                        for (part in b.parts) {
                            val rawLoc = part.location.trim()
                            if (rawLoc.isEmpty() || ShiftDomainUtils.isGenericShiftPlaceholder(rawLoc)) continue
                            val resolvedU = YearlyReportHelper.resolveMergedUnit(rawLoc, unitMergeMap)
                            val pMins = ShiftDomainUtils.shiftDurationMinutes(date, part).coerceAtLeast(0)
                            dayUnitMins[resolvedU] = (dayUnitMins[resolvedU] ?: 0) + pMins
                        }
                    }
                    val chosenCommuteKm = dayUnitMins.entries
                        .filter { (u, _) -> (commuteMap[u] ?: 0.0) > 0.0 }
                        .maxWithOrNull(
                            compareBy<Map.Entry<String, Int>> { it.value }
                                .thenBy { commuteMap[it.key] ?: 0.0 }
                        )?.let { commuteMap[it.key] ?: 0.0 } ?: 0.0
                    if (chosenCommuteKm > 0.0) {
                        totalCommuteKm += chosenCommuteKm * 2.0
                    }
                    val isWknd = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
                    for (bundled in bundledList) {
                        shiftCount++
                        if (isWknd) weekendShifts++
                        val cat = ShiftDomainUtils.classifyShift(bundled.primary)
                        when (cat) {
                            ShiftDomainUtils.ShiftCategory.MORNING -> morningShifts++
                            ShiftDomainUtils.ShiftCategory.EVENING -> eveningShifts++
                            ShiftDomainUtils.ShiftCategory.NIGHT -> nightShifts++
                        }
                        for (part in bundled.parts) {
                            val mins = ShiftDomainUtils.shiftDurationMinutes(date, part).toLong().coerceAtLeast(0L)
                            totalMins += mins
                            if (cat == ShiftDomainUtils.ShiftCategory.NIGHT) {
                                nightMins += mins
                            }
                        }
                    }
                }
                if (monthHasWork) {
                    coveredMonths++
                    if (firstYear == null) firstYear = year
                    lastYear = year
                }
            }
        }
        return CareerTotalsSnapshot(
            totalMins = totalMins,
            nightMins = nightMins,
            morningShifts = morningShifts,
            eveningShifts = eveningShifts,
            nightShifts = nightShifts,
            shiftCount = shiftCount,
            weekendShifts = weekendShifts,
            totalCommuteKm = totalCommuteKm,
            firstYear = firstYear,
            lastYear = lastYear,
            coveredMonths = coveredMonths
        )
    }

    private fun fmtInt(n: Long, en: Boolean): String =
        ShiftDomainUtils.formatDecimal(n.toDouble(), en, decimals = 0)

    internal fun resolveCareerArchetypeKeyPure(snap: CareerTotalsSnapshot): String {
        if (snap.shiftCount <= 0L) return "rookie"
        val total = snap.shiftCount.toDouble()
        val nightPct = snap.nightShifts / total
        val evePct = snap.eveningShifts / total
        val mornPct = snap.morningShifts / total
        val wkndPct = snap.weekendShifts / total
        return when {
            nightPct >= 0.25 -> "night"
            wkndPct >= 0.30 -> "weekend"
            evePct >= 0.56 -> "evening"
            mornPct >= 0.56 -> "morning"
            snap.nightShifts == 0L && snap.shiftCount >= 50L -> "daylight"
            else -> "allround"
        }
    }

    private fun resolveCareerArchetype(context: Context, snap: CareerTotalsSnapshot): Pair<String, String> =
        when (resolveCareerArchetypeKeyPure(snap)) {
            "rookie" -> "🌱" to DemoModeHelper.str(context, R.string.absurd_arch_rookie)
            "night" -> "🦉" to DemoModeHelper.str(context, R.string.absurd_arch_night)
            "weekend" -> "🛡️" to DemoModeHelper.str(context, R.string.absurd_arch_weekend)
            "evening" -> "🌆" to DemoModeHelper.str(context, R.string.absurd_arch_evening)
            "morning" -> "🌅" to DemoModeHelper.str(context, R.string.absurd_arch_morning)
            "daylight" -> "☀️" to DemoModeHelper.str(context, R.string.absurd_arch_daylight)
            else -> "⚡" to DemoModeHelper.str(context, R.string.absurd_arch_allround)
        }

    private data class CurrentYearFunMoney(
        val year: Int,
        val extrasEuros: Double,
        val deduction: YearlyDeductionEstimate?
    )

    private fun readCurrentYearFunMoney(context: Context): CurrentYearFunMoney? {
        if (!ShiftAllowanceHelper.isSalaryEstimatesActive(context)) return null
        val today = LocalDate.now()
        val year = today.year
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoShifts = lazy { DemoModeHelper.generateDemoWorkShifts(context) }
        val fallbackShifts = lazy { CalendarSyncHelper.loadCachedShifts(context).orEmpty() }
        val memo = HashMap<Long, MonthDisplayData?>()
        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var activeMonths = 0
        var monthlyCount = 0
        var monthlyBasePaySum = 0.0
        var monthlyFullBasePaySum = 0.0
        var monthlyAllowSum = 0.0
        var workFactorSum = 0.0
        var hourlyBasePaySum = 0.0
        var allowEurSum = 0.0
        val curYearMonthHasData = BooleanArray(12)
        val curYearMonthAllowEur = DoubleArray(12)

        for (month in 1..today.monthValue) {
            val md = YearDataLoader.loadMonth(
                context = context,
                year = year,
                month = month,
                isDemo = isDemo,
                demoShifts = demoShifts,
                fallbackShifts = fallbackShifts,
                memo = memo
            ) ?: continue
            val ym = YearMonth.of(year, month)
            val mStart = ym.atDay(1)
            val mEnd = if (month == today.monthValue) today else ym.atEndOfMonth()
            val monthDays = md.days.filterKeys { !it.isBefore(mStart) && !it.isAfter(mEnd) }
            val hasData = monthDays.values.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
            if (!hasData) continue
            curYearMonthHasData[month - 1] = true
            activeMonths++
            allDays.putAll(monthDays)
            val est = ShiftAllowanceHelper.computeRangeEuroEstimate(
                context = context,
                startDate = mStart,
                endDate = mEnd,
                dayMap = monthDays
            )
            val monthAllow = est?.totalAllowanceEuros ?: 0.0
            curYearMonthAllowEur[month - 1] = monthAllow
            if (est != null) {
                allowEurSum += monthAllow
                if (est.appliedEntry?.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                    hourlyBasePaySum += est.basePayEuros
                }
            }
            val proratedMonthly = ShiftAllowanceHelper.resolveProratedMonthlySalaryValue(context, ym)
            if (proratedMonthly != null && proratedMonthly > 0.0) {
                val wf = ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(context, ym)
                val monthFraction = if (month == today.monthValue) {
                    today.dayOfMonth.toDouble() / ym.lengthOfMonth().toDouble()
                } else {
                    1.0
                }
                monthlyCount++
                monthlyFullBasePaySum += proratedMonthly * wf
                monthlyBasePaySum += proratedMonthly * wf * monthFraction
                monthlyAllowSum += monthAllow
                workFactorSum += wf
            }
        }
        if (activeMonths == 0) return null
        val compsEur = DayNotesManager.getCompensationsInRange(
            context,
            LocalDate.of(year, 1, 1),
            today
        ).values.sumOf { it.amountEuros }
        val otTotals = YearlyReportExtrasHelper.computeYearlyOvertimeTotals(
            context = context,
            year = year,
            allDays = allDays,
            curYearMonthHasData = curYearMonthHasData,
            maxPeriodEnd = today
        )
        val vacEst = YearlyReportExtrasHelper.computeYearlyVacationEstimate(
            context = context,
            year = year,
            allDays = allDays,
            curYearMonthHasData = curYearMonthHasData,
            curYearMonthAllowEur = curYearMonthAllowEur,
            curYearMonthlyCount = monthlyCount,
            curYearMonthlyBasePaySum = monthlyFullBasePaySum,
            curYearMonthlyAllowSum = monthlyAllowSum,
            curYearWorkFactorSum = workFactorSum
        )
        val vacIncEur = (vacEst?.vacationIncrementEuros ?: 0.0).coerceAtLeast(0.0)
        val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        val bonusEur = if (today.monthValue >= bonusMonth) {
            (vacEst?.holidayBonusEuros ?: 0.0).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val extrasEur = allowEurSum + compsEur + (otTotals.cashEuros ?: 0.0)
        val extrasAndVacEur = extrasEur + vacIncEur + bonusEur
        val basePay = monthlyBasePaySum + hourlyBasePaySum
        val taxPct = ShiftAllowanceHelper.resolveYearlyTaxCoverage(context, year, today)
            .takeIf { it.isSufficientForNet }
            ?.weightedAverageTaxPercent
        val ded = if (taxPct != null && (basePay + extrasAndVacEur) > 0.0) {
            ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
                basePayEuros = basePay,
                extrasAndVacationEuros = extrasAndVacEur,
                taxPercent = taxPct,
                includeStatutory = ShiftAllowanceHelper.isIncludeStatutoryDeductions(context),
                statutoryPercent = ShiftAllowanceHelper.getStatutoryDeductionsPercent(context),
                unionMode = ShiftAllowanceHelper.getUnionFeeMode(context),
                unionRateOrFixed = ShiftAllowanceHelper.getUnionFeeRawValue(context),
                activeMonthsCount = activeMonths,
                coveredMonths = activeMonths
            )
        } else {
            null
        }
        if (extrasEur <= 0.0 && ded == null) return null
        return CurrentYearFunMoney(year = year, extrasEuros = extrasEur, deduction = ded)
    }

    fun showAbsurdCareerStatsSheet(context: Context) {
        val appCtx = context.applicationContext
        val en = DemoModeHelper.isEnglish(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val altBg = UiStyleHelper.cardAltHex(context)
        val heroStart = UiStyleHelper.heroStartHex(context)
        val heroEnd = UiStyleHelper.heroEndHex(context)
        val isLight = UiStyleHelper.isLight(context)
        val animateOn = UiStyleHelper.areAnimationsEnabled(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(8))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(2), 0, context.dp(2), context.dp(8))
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.absurd_sheet_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val spanBadgeTv = TextView(context).apply {
            text = ""
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
            visibility = View.GONE
        }
        headerRow.addView(spanBadgeTv)
        root.addView(headerRow)

        val contentHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        contentHost.addView(
            ProgressBar(context).apply {
                isIndeterminate = true
                setPadding(0, context.dp(36), 0, context.dp(36))
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.78f).toInt()
        val scroll = UiStyleHelper.createMaxHeightScrollView(context, maxScrollH, contentHost)
        root.addView(
            UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = context.dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) },
            accentHex = accentHex
        )

        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog, bold = true),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)).apply {
                topMargin = context.dp(4)
            }
        )

        dialog.show()

        val careerJob = AppCoroutines.launchIo {
            val snap = readCareerTotals(appCtx)
            val funMoney = readCurrentYearFunMoney(appCtx)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (!dialog.isShowing) return@withContext

                contentHost.removeAllViews()

                val openPastFetchFromCareer: () -> Unit = {
                    dialog.dismiss()
                    MainActivity.findIn(context)?.openSettingsToTab(0, scrollToPastFetch = true)
                }
                if (snap.shiftCount <= 0L || snap.totalMins <= 0L) {
                    YearlyShowcaseHelper.buildCareerHistoryPromptCard(
                        context = context,
                        coveredMonths = 0,
                        isEmpty = true,
                        onOpenPastFetch = openPastFetchFromCareer
                    )?.let { emptyCard ->
                        contentHost.addView(
                            emptyCard,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                topMargin = context.dp(4)
                                bottomMargin = context.dp(10)
                            }
                        )
                    }
                    UiStyleHelper.animateFadeIn(contentHost, 150L)
                    return@withContext
                }

                YearlyShowcaseHelper.buildCareerHistoryPromptCard(
                    context = context,
                    coveredMonths = snap.coveredMonths,
                    isEmpty = false,
                    onOpenPastFetch = openPastFetchFromCareer,
                    onDismissed = { promptView ->
                        UiStyleHelper.beginSmoothLayoutTransition(contentHost, 160L)
                        promptView.visibility = View.GONE
                    }
                )?.let { promptCard ->
                    contentHost.addView(
                        promptCard,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = context.dp(10)
                        }
                    )
                }

                val totalHours: Double = snap.totalMins / 60.0
                val fullDaysWorked: Double = snap.totalMins / (24.0 * 60.0)
                val nightDays: Double = snap.nightMins / (24.0 * 60.0)
                val level: Int = (totalHours / 250.0).toInt().coerceAtLeast(1)
                val (archIcon, archTitle) = resolveCareerArchetype(context, snap)

                val coffeeCups: Long = max(snap.shiftCount, (totalHours / 7.5).roundToLong()) * 2L
                val coffeeLiters: Long = (coffeeCups * 0.2).roundToLong()
                val bathtubs: Double = coffeeLiters / 150.0
                val slothYears: Double = totalHours / 365.25
                val marathons: Long = (totalHours / 4.2).roundToLong()
                val lotrRuns: Long = (totalHours / 11.367).roundToLong()
                val issOrbits: Long = (snap.totalMins / 90.0).roundToLong()
                val saunaSessions: Long = (snap.totalMins / 45.0).roundToLong()
                val heartbeatsMillions: Double = (snap.totalMins * 72.0) / 1_000_000.0
                val songsPlayed: Long = (snap.totalMins / 3.5).roundToLong()

                val moShort = DemoModeHelper.str(context, R.string.unit_month_short)
                val spanText = when {
                    snap.firstYear == null -> ""
                    snap.firstYear == snap.lastYear -> "${snap.firstYear} • ${snap.coveredMonths} $moShort"
                    else -> "${snap.firstYear}–${snap.lastYear} • ${snap.coveredMonths} $moShort"
                }
                if (spanText.isNotEmpty()) {
                    spanBadgeTv.text = spanText
                    spanBadgeTv.visibility = View.VISIBLE
                }

                val infoTriple = UiStyleHelper.infoColors(context)
                val posTriple = UiStyleHelper.positiveColors(context)
                val warnTriple = UiStyleHelper.warningColors(context)
                val reqTriple = UiStyleHelper.requestColors(context)
                val negTriple = UiStyleHelper.negativeColors(context)

                val animatedBlocks = ArrayList<View>()
                fun registerBlock(v: View) {
                    animatedBlocks.add(v)
                    contentHost.addView(
                        v,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = context.dp(9)
                        }
                    )
                }

                // 1. HERO POSTER CARD — Arvonimi + jättiluku (Taukoamaton putki) + 3-sarakkeinen yhteenveto
                val heroCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.heroCornerAccentBg(
                        context = context,
                        startHex = heroStart,
                        endHex = heroEnd,
                        radiusDp = 16f,
                        accentHex = accentHex,
                        strong = true
                    )
                    setPadding(context.dp(15), context.dp(14), context.dp(15), context.dp(13))
                }
                val heroTop = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                heroTop.addView(
                    TextView(context).apply {
                        text = "$archIcon $archTitle"
                        setTextColor(UiStyleHelper.parseColorCached(infoTriple.third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, infoTriple.first, 99f, infoTriple.second)
                        setPadding(context.dp(10), context.dp(3), context.dp(10), context.dp(3))
                    }
                )
                heroTop.addView(View(context), LayoutParams(0, 1, 1f))
                heroTop.addView(
                    TextView(context).apply {
                        text = "LVL $level"
                        setTextColor(UiStyleHelper.parseColorCached(warnTriple.third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, warnTriple.first, 99f, warnTriple.second)
                        setPadding(context.dp(9), context.dp(3), context.dp(9), context.dp(3))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(heroTop)

                heroCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.absurd_hero_nonstop_kicker)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, context.dp(12), 0, context.dp(2))
                    }
                )
                heroCard.addView(
                    TextView(context).apply {
                        text = "${ShiftDomainUtils.formatDecimal(fullDaysWorked, en, 1)} ${DemoModeHelper.str(context, R.string.unit_days_24h_short)}"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
                        setTypeface(typeface, Typeface.BOLD)
                        includeFontPadding = false
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.absurd_hero_nonstop_sub)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setLineSpacing(0f, 1.18f)
                        setPadding(0, context.dp(4), 0, context.dp(11))
                    }
                )

                val heroStrip = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 11f)
                    setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
                }
                fun addHeroMetric(valStr: String, lblStr: String, showDivider: Boolean) =
                    UiStyleHelper.addHeroMetricCell(
                        parent = heroStrip,
                        valueText = valStr,
                        labelText = lblStr,
                        valueColor = primaryColor,
                        showDivider = showDivider,
                        valueTextSizeSp = 13.5f,
                        singleLineLabel = false
                    )
                addHeroMetric(fmtInt(snap.shiftCount, en), DemoModeHelper.str(context, R.string.absurd_hero_shifts_lbl), true)
                addHeroMetric("${ShiftDomainUtils.formatHoursDecimal(snap.totalMins.toInt(), en)} h", DemoModeHelper.str(context, R.string.absurd_hero_hours_lbl), true)
                addHeroMetric(fmtInt(snap.weekendShifts, en), DemoModeHelper.str(context, R.string.absurd_hero_weekends_lbl), false)
                heroCard.addView(heroStrip)
                registerBlock(heroCard)

                // Apuri 2-sarakkeisen Bento-kortin luomiseen
                fun buildBentoTile(
                    icon: String,
                    title: String,
                    bigValue: String,
                    unitLabel: String,
                    detail: String,
                    toneTriple: Triple<String, String, String>,
                    accentTileHex: String,
                    extraView: View? = null
                ): LinearLayout {
                    val toneFg = UiStyleHelper.parseColorCached(toneTriple.third)
                    val tile = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentTileHex,
                            strong = false
                        )
                        setPadding(context.dp(12), context.dp(11), context.dp(12), context.dp(11))
                    }
                    val topR = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val iconChip = TextView(context).apply {
                        text = icon
                        gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        includeFontPadding = false
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(ColorUtils.setAlphaComponent(toneFg, if (isLight) 26 else 40))
                            setStroke(1, ColorUtils.setAlphaComponent(toneFg, if (isLight) 65 else 82))
                        }
                    }
                    topR.addView(iconChip, LayoutParams(context.dp(30), context.dp(30)).apply { marginEnd = context.dp(8) })
                    topR.addView(
                        TextView(context).apply {
                            text = title
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            maxLines = 2
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    tile.addView(topR)

                    val valRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.BOTTOM
                        setPadding(0, context.dp(8), 0, context.dp(2))
                    }
                    valRow.addView(
                        TextView(context).apply {
                            text = bigValue
                            setTextColor(toneFg)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                            setTypeface(typeface, Typeface.BOLD)
                            includeFontPadding = false
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    if (unitLabel.isNotEmpty()) {
                        valRow.addView(
                            TextView(context).apply {
                                text = " $unitLabel"
                                setTextColor(mutedColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTypeface(typeface, Typeface.BOLD)
                                setPadding(0, 0, 0, context.dp(2))
                            }
                        )
                    }
                    tile.addView(valRow)

                    if (extraView != null) {
                        tile.addView(
                            extraView,
                            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply {
                                topMargin = context.dp(4)
                                bottomMargin = context.dp(4)
                            }
                        )
                    }

                    tile.addView(
                        TextView(context).apply {
                            text = detail
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setLineSpacing(0f, 1.14f)
                            setPadding(0, context.dp(2), 0, 0)
                        }
                    )
                    return tile
                }

                fun addBentoRow(left: View, right: View) {
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                    }
                    row.addView(left, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = context.dp(4) })
                    row.addView(right, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = context.dp(4) })
                    registerBlock(row)
                }

                // 2. BENTO RIVI 1: Kahvikupit (täyttöpalkilla kohti seuraavaa kylpyammetta) + Laiskiaiskerroin
                val tubFrac = (bathtubs - bathtubs.toInt().toDouble()).toFloat().coerceIn(0.08f, 1f)
                val coffeeGauge = MiniGaugeBarView(
                    context = context,
                    fraction = tubFrac,
                    fillColor = UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(context)),
                    animateEnabled = animateOn
                )
                addBentoRow(
                    buildBentoTile(
                        icon = "☕",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_coffee_title),
                        bigValue = fmtInt(coffeeCups, en),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_coffee_unit),
                        detail = DemoModeHelper.str(
                            context,
                            R.string.absurd_tile_coffee_detail,
                            fmtInt(coffeeLiters, en),
                            ShiftDomainUtils.formatDecimal(bathtubs, en, 1)
                        ),
                        toneTriple = warnTriple,
                        accentTileHex = UiStyleHelper.warningAccentHex(context),
                        extraView = coffeeGauge
                    ),
                    buildBentoTile(
                        icon = "🦥",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_sloth_title),
                        bigValue = ShiftDomainUtils.formatDecimal(slothYears, en, 1),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_sloth_unit),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_sloth_detail),
                        toneTriple = posTriple,
                        accentTileHex = UiStyleHelper.positiveAccentHex(context)
                    )
                )

                // 3. LEVEÄ VISUAALINEN AVARUUS- & MATKAKORTTI (Canvas-kiertorata / Kuumatka)
                val hasCommute = snap.totalCommuteKm >= 1.0
                val moonPct = ((snap.totalCommuteKm / 384400.0) * 100.0).coerceAtLeast(0.0)
                val spaceCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = altBg,
                        radiusDp = 15f,
                        accentHex = accentHex,
                        strong = false
                    )
                    setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
                }
                val spaceTop = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                spaceTop.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            if (hasCommute) R.string.absurd_space_moon_title else R.string.absurd_space_iss_title
                        )
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.05f
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                spaceTop.addView(
                    TextView(context).apply {
                        text = if (hasCommute) {
                            "${ShiftDomainUtils.formatDecimal(moonPct, en, 1)} %"
                        } else {
                            "${fmtInt(issOrbits, en)} ${DemoModeHelper.str(context, R.string.absurd_space_orbits_unit)}"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(infoTriple.third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, infoTriple.first, 99f, infoTriple.second)
                        setPadding(context.dp(9), context.dp(2), context.dp(9), context.dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                spaceCard.addView(spaceTop)

                val spaceCanvas = SpaceTrajectoryView(
                    context = context,
                    progressFraction = if (hasCommute) (moonPct / 100.0).toFloat().coerceIn(0.04f, 1f) else 0.72f,
                    isMoonMode = hasCommute,
                    animateEnabled = animateOn
                )
                spaceCard.addView(
                    spaceCanvas,
                    LayoutParams(LayoutParams.MATCH_PARENT, context.dp(52)).apply {
                        topMargin = context.dp(6)
                        bottomMargin = context.dp(4)
                    }
                )
                spaceCard.addView(
                    TextView(context).apply {
                        text = if (hasCommute) {
                            val kmStr = ShiftDomainUtils.formatDecimal(snap.totalCommuteKm, en, 0)
                            DemoModeHelper.str(context, R.string.absurd_space_moon_detail, kmStr, fmtInt(issOrbits, en))
                        } else {
                            DemoModeHelper.str(context, R.string.absurd_space_iss_detail, fmtInt(issOrbits, en))
                        }
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setLineSpacing(0f, 1.16f)
                    }
                )
                registerBlock(spaceCard)

                // 4. BENTO RIVI 2: Sormusten herra + Ansaitut saunavuorot
                addBentoRow(
                    buildBentoTile(
                        icon = "🎬",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_lotr_title),
                        bigValue = "${fmtInt(lotrRuns, en)}×",
                        unitLabel = "",
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_lotr_detail),
                        toneTriple = reqTriple,
                        accentTileHex = UiStyleHelper.allowanceNightDotHex(context)
                    ),
                    buildBentoTile(
                        icon = "🧖",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_sauna_title),
                        bigValue = fmtInt(saunaSessions, en),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_sauna_unit),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_sauna_detail),
                        toneTriple = warnTriple,
                        accentTileHex = UiStyleHelper.warningAccentHex(context)
                    )
                )

                // 5. LEVEÄ PÄIVÄNVALO VS. YÖKYÖPELI -KORTTI (visuaalisella jakopalkilla)
                val nightShare = if (snap.totalMins > 0L) (snap.nightMins.toDouble() / snap.totalMins.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                val dayPctInt = ((1f - nightShare) * 100f).roundToInt()
                val nightPctInt = (nightShare * 100f).roundToInt()
                val owlCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = altBg,
                        radiusDp = 14f,
                        accentHex = UiStyleHelper.allowanceNightDotHex(context),
                        strong = false
                    )
                    setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
                }
                val owlTop = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                owlTop.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            if (snap.nightMins > 0L) R.string.absurd_owl_title else R.string.absurd_daylight_title
                        )
                        setTextColor(UiStyleHelper.parseColorCached(reqTriple.third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.05f
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                owlTop.addView(
                    TextView(context).apply {
                        text = if (snap.nightMins > 0L) {
                            "${ShiftDomainUtils.formatDecimal(nightDays, en, 1)} ${DemoModeHelper.str(context, R.string.unit_days_24h_short)}"
                        } else {
                            DemoModeHelper.str(context, R.string.absurd_daylight_badge)
                        }
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                owlCard.addView(owlTop)

                owlCard.addView(
                    MiniGaugeBarView(
                        context = context,
                        fraction = (1f - nightShare).coerceIn(0.04f, 1f),
                        fillColor = UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(context)),
                        trackColor = UiStyleHelper.parseColorCached(UiStyleHelper.allowanceNightDotHex(context)),
                        animateEnabled = animateOn
                    ),
                    LayoutParams(LayoutParams.MATCH_PARENT, context.dp(8)).apply {
                        topMargin = context.dp(8)
                        bottomMargin = context.dp(6)
                    }
                )
                owlCard.addView(
                    TextView(context).apply {
                        text = if (snap.nightMins > 0L) {
                            DemoModeHelper.str(
                                context,
                                R.string.absurd_owl_detail,
                                dayPctInt,
                                nightPctInt,
                                ShiftDomainUtils.formatDecimal(nightDays, en, 1)
                            )
                        } else {
                            DemoModeHelper.str(context, R.string.absurd_daylight_detail)
                        }
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setLineSpacing(0f, 1.15f)
                    }
                )
                registerBlock(owlCard)

                // 6. BENTO RIVI 3: Maratonit + Sydämenlyönnit töissä
                addBentoRow(
                    buildBentoTile(
                        icon = "🏃",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_marathon_title),
                        bigValue = fmtInt(marathons, en),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_marathon_unit),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_marathon_detail),
                        toneTriple = infoTriple,
                        accentTileHex = accentHex
                    ),
                    buildBentoTile(
                        icon = "❤️",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_heart_title),
                        bigValue = ShiftDomainUtils.formatDecimal(heartbeatsMillions, en, 1),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_heart_unit),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_heart_detail),
                        toneTriple = negTriple,
                        accentTileHex = UiStyleHelper.negativeAccentHex(context)
                    )
                )

                // 7. BENTO RIVI 4: Taustabiisit + Viikonloppusoturi
                addBentoRow(
                    buildBentoTile(
                        icon = "🎵",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_songs_title),
                        bigValue = fmtInt(songsPlayed, en),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_tile_songs_unit),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_songs_detail),
                        toneTriple = reqTriple,
                        accentTileHex = UiStyleHelper.allowanceNightDotHex(context)
                    ),
                    buildBentoTile(
                        icon = "🗓️",
                        title = DemoModeHelper.str(context, R.string.absurd_tile_weekend_title),
                        bigValue = fmtInt(snap.weekendShifts, en),
                        unitLabel = DemoModeHelper.str(context, R.string.absurd_hero_shifts_lbl),
                        detail = DemoModeHelper.str(context, R.string.absurd_tile_weekend_detail),
                        toneTriple = posTriple,
                        accentTileHex = UiStyleHelper.positiveAccentHex(context)
                    )
                )

                // 7b. Kuluvan vuoden huvirahalaskuri (vain kuluvalle vuodelle kun palkka-arvio on päällä)
                if (funMoney != null) {
                    val funHeader = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(context.dp(2), context.dp(6), context.dp(2), context.dp(2))
                    }
                    funHeader.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.absurd_fun_money_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.06f
                        }
                    )
                    funHeader.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.absurd_fun_money_sub, funMoney.year)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setPadding(0, context.dp(2), 0, 0)
                        }
                    )
                    registerBlock(funHeader)

                    if (funMoney.extrasEuros > 0.0) {
                        val coffees = (funMoney.extrasEuros / 3.80).roundToLong()
                        val pizzas = (funMoney.extrasEuros / 14.00).roundToLong()
                        addBentoRow(
                            buildBentoTile(
                                icon = "☕",
                                title = DemoModeHelper.str(context, R.string.absurd_fun_coffee_title),
                                bigValue = fmtInt(coffees, en),
                                unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_cups_unit),
                                detail = DemoModeHelper.str(
                                    context,
                                    R.string.absurd_fun_coffee_detail,
                                    ShiftAllowanceHelper.formatEuros(funMoney.extrasEuros, en)
                                ),
                                toneTriple = warnTriple,
                                accentTileHex = UiStyleHelper.warningAccentHex(context)
                            ),
                            buildBentoTile(
                                icon = "🍕",
                                title = DemoModeHelper.str(context, R.string.absurd_fun_pizza_title),
                                bigValue = fmtInt(pizzas, en),
                                unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_pcs_unit),
                                detail = DemoModeHelper.str(context, R.string.absurd_fun_pizza_detail),
                                toneTriple = posTriple,
                                accentTileHex = UiStyleHelper.positiveAccentHex(context)
                            )
                        )
                    }
                    val fmDed = funMoney.deduction
                    if (fmDed != null && fmDed.taxEuros > 0.0) {
                        val taxLunches = (fmDed.taxEuros / 13.50).roundToLong()
                        val rightTile = when {
                            fmDed.unionEuros > 0.0 -> {
                                val bunCoffees = (fmDed.unionEuros / 5.00).roundToLong()
                                buildBentoTile(
                                    icon = "🛡️",
                                    title = DemoModeHelper.str(context, R.string.absurd_fun_union_title),
                                    bigValue = fmtInt(bunCoffees, en),
                                    unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_cups_unit),
                                    detail = DemoModeHelper.str(
                                        context,
                                        R.string.absurd_fun_union_detail,
                                        ShiftAllowanceHelper.formatEuros(fmDed.unionEuros, en)
                                    ),
                                    toneTriple = infoTriple,
                                    accentTileHex = accentHex
                                )
                            }
                            fmDed.statutoryEuros > 0.0 -> {
                                val firewood = (fmDed.statutoryEuros / 90.00).roundToLong()
                                buildBentoTile(
                                    icon = "🪵",
                                    title = DemoModeHelper.str(context, R.string.absurd_fun_statutory_title),
                                    bigValue = fmtInt(firewood, en),
                                    unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_m3_unit),
                                    detail = DemoModeHelper.str(
                                        context,
                                        R.string.absurd_fun_statutory_detail,
                                        ShiftAllowanceHelper.formatEuros(fmDed.statutoryEuros, en)
                                    ),
                                    toneTriple = reqTriple,
                                    accentTileHex = UiStyleHelper.allowanceNightDotHex(context)
                                )
                            }
                            else -> {
                                val netLunches = (fmDed.netEuros / 13.50).roundToLong()
                                buildBentoTile(
                                    icon = "🍽️",
                                    title = DemoModeHelper.str(context, R.string.absurd_fun_net_title),
                                    bigValue = fmtInt(netLunches, en),
                                    unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_lunches_unit),
                                    detail = DemoModeHelper.str(
                                        context,
                                        R.string.absurd_fun_net_detail,
                                        ShiftAllowanceHelper.formatEuros(fmDed.netEuros, en)
                                    ),
                                    toneTriple = posTriple,
                                    accentTileHex = UiStyleHelper.positiveAccentHex(context)
                                )
                            }
                        }
                        addBentoRow(
                            buildBentoTile(
                                icon = "🐻",
                                title = DemoModeHelper.str(context, R.string.absurd_fun_tax_title),
                                bigValue = fmtInt(taxLunches, en),
                                unitLabel = DemoModeHelper.str(context, R.string.absurd_fun_lunches_unit),
                                detail = DemoModeHelper.str(
                                    context,
                                    R.string.absurd_fun_tax_detail,
                                    ShiftAllowanceHelper.formatEuros(fmDed.taxEuros, en)
                                ),
                                toneTriple = negTriple,
                                accentTileHex = UiStyleHelper.negativeAccentHex(context)
                            ),
                            rightTile
                        )
                    }
                }

                // 8. Epätieteellinen sertifikaatti -alatunniste
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.absurd_footer_disclaimer)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        gravity = Gravity.CENTER
                        setPadding(context.dp(12), context.dp(2), context.dp(12), context.dp(6))
                        alpha = 0.85f
                    }
                )

                // Hienovarainen porrastettu sisääntuloanimaatio
                if (animateOn) {
                    val shiftY = UiStyleHelper.dpF(context, 12f)
                    animatedBlocks.forEachIndexed { idx, block ->
                        block.alpha = 0f
                        block.translationY = shiftY
                        block.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setStartDelay((idx * 45L).coerceAtMost(280L))
                            .setDuration(260L)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    }
                }
            }
        }
        dialog.setOnDismissListener { careerJob.cancel() }
    }

    /**
     * Kompakti pyöristetty mittaripalkki Bento-korttien sisään.
     */
    private class MiniGaugeBarView(
        context: Context,
        private val fraction: Float,
        private val fillColor: Int,
        private val trackColor: Int = ColorUtils.setAlphaComponent(
            UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)),
            if (UiStyleHelper.isLight(context)) 45 else 55
        ),
        private val animateEnabled: Boolean
    ) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()
        private var animProgress = if (animateEnabled) 0f else 1f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = 120L
                    duration = 560L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        animProgress = it.animatedValue as Float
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

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val r = h / 2f
            paint.color = trackColor
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, paint)

            val fillW = (w * fraction.coerceIn(0f, 1f) * animProgress).coerceAtLeast(h)
            paint.color = fillColor
            rect.set(0f, 0f, fillW.coerceAtMost(w), h)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }

    /**
     * Tyylitelty vektorigrafiikka avaruuskorttiin:
     * - Kuumatka-tilassa: Maa -> kaareva katkoviivarata -> rakettipiste -> Kuu.
     * - ISS-tilassa: tyylitelty maapallo + kiertorata + kiertävä satelliitti.
     */
    private class SpaceTrajectoryView(
        context: Context,
        private val progressFraction: Float,
        private val isMoonMode: Boolean,
        private val animateEnabled: Boolean
    ) : View(context) {

        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val posColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
        private val warnColor = UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(context))
        private val trackColor = ColorUtils.setAlphaComponent(
            UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)),
            if (UiStyleHelper.isLight(context)) 75 else 95
        )
        private val labelColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1.8f)
            color = trackColor
            pathEffect = DashPathEffect(floatArrayOf(UiStyleHelper.dpF(context, 4f), UiStyleHelper.dpF(context, 4f)), 0f)
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 2.4f)
            strokeCap = Paint.Cap.ROUND
            color = accentColor
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            textAlign = Paint.Align.CENTER
            color = labelColor
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val arcRect = RectF()
        private var animProgress = if (animateEnabled) 0f else 1f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = 140L
                    duration = 700L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        animProgress = it.animatedValue as Float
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

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val padX = UiStyleHelper.dpF(context, 22f)
            val baseY = h - UiStyleHelper.dpF(context, 14f)
            val earthR = UiStyleHelper.dpF(context, 9f)
            val moonR = UiStyleHelper.dpF(context, 6.5f)

            if (isMoonMode) {
                val x0 = padX
                val x1 = w - padX
                val span = (x1 - x0).coerceAtLeast(24f)
                val arcH = UiStyleHelper.dpF(context, 26f)
                arcRect.set(x0, baseY - arcH, x1, baseY + arcH)

                canvas.drawArc(arcRect, 180f, 180f, false, dashPaint)
                val sweep = 180f * progressFraction.coerceIn(0.03f, 1f) * animProgress
                canvas.drawArc(arcRect, 180f, sweep, false, activePaint)

                // Maa vasemmalla
                fillPaint.color = accentColor
                canvas.drawCircle(x0, baseY, earthR, fillPaint)
                fillPaint.color = posColor
                canvas.drawCircle(x0 - earthR * 0.25f, baseY - earthR * 0.2f, earthR * 0.42f, fillPaint)

                // Kuu oikealla
                fillPaint.color = trackColor
                canvas.drawCircle(x1, baseY, moonR, fillPaint)

                // Rakettipiste kaarella
                val rad = Math.toRadians((180.0 + sweep))
                val rx = (x0 + x1) / 2f + (span / 2f) * cos(rad).toFloat()
                val ry = baseY + arcH * sin(rad).toFloat()
                fillPaint.color = ColorUtils.setAlphaComponent(warnColor, 70)
                canvas.drawCircle(rx, ry, UiStyleHelper.dpF(context, 6.5f), fillPaint)
                fillPaint.color = warnColor
                canvas.drawCircle(rx, ry, UiStyleHelper.dpF(context, 3.6f), fillPaint)

                canvas.drawText("0 km", x0, h - UiStyleHelper.dpF(context, 1f), textPaint)
                canvas.drawText("384 400 km", x1 - UiStyleHelper.dpF(context, 10f), h - UiStyleHelper.dpF(context, 1f), textPaint)
            } else {
                val cx = w / 2f
                val cy = h / 2f
                val rxOrbit = (w * 0.36f).coerceAtLeast(UiStyleHelper.dpF(context, 44f))
                val ryOrbit = (h * 0.36f).coerceAtLeast(UiStyleHelper.dpF(context, 12f))
                arcRect.set(cx - rxOrbit, cy - ryOrbit, cx + rxOrbit, cy + ryOrbit)
                canvas.drawOval(arcRect, dashPaint)

                val sweep = 280f * animProgress
                canvas.drawArc(arcRect, -160f, sweep, false, activePaint)

                // Maa keskellä
                fillPaint.color = accentColor
                canvas.drawCircle(cx, cy, UiStyleHelper.dpF(context, 11f), fillPaint)
                fillPaint.color = posColor
                canvas.drawCircle(cx - UiStyleHelper.dpF(context, 3f), cy - UiStyleHelper.dpF(context, 2f), UiStyleHelper.dpF(context, 4.5f), fillPaint)

                // Satelliittipiste kiertoradalla
                val rad = Math.toRadians((-160.0 + sweep))
                val sx = cx + rxOrbit * cos(rad).toFloat()
                val sy = cy + ryOrbit * sin(rad).toFloat()
                fillPaint.color = ColorUtils.setAlphaComponent(warnColor, 75)
                canvas.drawCircle(sx, sy, UiStyleHelper.dpF(context, 6f), fillPaint)
                fillPaint.color = warnColor
                canvas.drawCircle(sx, sy, UiStyleHelper.dpF(context, 3.5f), fillPaint)
            }
        }
    }
}
