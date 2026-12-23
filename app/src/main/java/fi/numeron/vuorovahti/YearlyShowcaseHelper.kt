package fi.numeron.vuorovahti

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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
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

    private val isSharingYearCard = AtomicBoolean(false)

    private data class CareerUnitStat(
        val unitName: String,
        val workedDays: Int,
        val totalMinutes: Int
    )

    private data class HofRecordRow(
        val dotHex: String,
        val label: String,
        val value: String,
        val highlight: CalendarFocusHighlight? = null
    )

    private data class HallOfFameData(
        val trackedYearsCount: Int,
        val firstYear: Int,
        val lastYear: Int,
        val totalCoveredMonths: Int,
        val totalWorkedDays: Int,
        val totalSickDays: Int,
        val totalOtherAbsenceDays: Int,
        val totalShifts: Int,
        val totalMinutes: Int,
        val totalMorning: Int,
        val totalEvening: Int,
        val totalNight: Int,
        val yearlyMinutes: List<Pair<Int, Int>>,
        val yearlyShifts: List<Pair<Int, Int>>,
        val weekdayWorkedDays: IntArray,
        val weekdayMinutes: IntArray,
        val hourlyMinutes: IntArray,
        val units: List<CareerUnitStat>,
        val allowances: YearlyReportExtrasHelper.YearlyAllowanceBreakdown?,
        val totalCommuteKm: Double,
        val totalHolidaysWorked: Int,
        val bestWorkStreakDays: Int,
        val bestWorkStreakYear: Int,
        val bestWorkStreakDate: LocalDate?,
        val bestWorkStreakEndDate: LocalDate?,
        val bestSingleOffStreakWorkDays: Int,
        val bestSingleOffStreakSingleOffs: Int,
        val bestSingleOffStreakYear: Int,
        val bestSingleOffStreakDate: LocalDate?,
        val bestSingleOffStreakEndDate: LocalDate?,
        val bestOffStreakDays: Int,
        val bestOffStreakYear: Int,
        val bestOffStreakDate: LocalDate?,
        val bestOffStreakEndDate: LocalDate?,
        val busiestMonthMinutes: Int,
        val busiestMonthIndex: Int?,
        val busiestMonthYear: Int,
        val longestDayMinutes: Int,
        val longestDayDate: LocalDate?,
        val shortestDayMinutes: Int,
        val shortestDayDate: LocalDate?,
        val totalShortRestCount: Int,
        val shortestRestMinutes: Int?,
        val shortestRestDate: LocalDate?,
        val shortestRestPrevDate: LocalDate?,
        val totalFreeWeekends: Int,
        val totalCoveredWeekends: Int,
        val earliestStartMinutes: Int?,
        val latestEndMinutes: Int?,
        val latestEndWasOvernight: Boolean,
        val mostNightsInYear: Int,
        val mostNightsYear: Int,
        val requestHits: YearlyInsightsHelper.RequestHitStats?,
        val careerProfileKind: YearlyFunStatsHelper.ProfileKind,
        val careerProfileM1: Int,
        val careerProfileM2: Int,
        val careerMedals: List<HolidayMedalHelper.HolidayMedal>
    )


    // =========================================================================
    // 1. ALL TIME HALL OF FAME
    // =========================================================================

    private val hofCacheLock = Any()
    private var cachedHofKey: String? = null
    private var cachedHofData: HallOfFameData? = null

    private suspend fun computeHallOfFame(context: Context): HallOfFameData? = coroutineScope {
        val appCtx = context.applicationContext
        val currentYear = LocalDate.now().year
        val isDemo = DemoModeHelper.isDemoEnabled(appCtx)
        val en = DemoModeHelper.isEnglish(appCtx)
        val prefs = appCtx.numeronPrefs()
        val kmPref = prefs.getString(if (isDemo) "demo_unit_commute_km_json" else "unit_commute_km_json", "").orEmpty().hashCode()
        val mergePref = prefs.getString(if (isDemo) "demo_unit_merge_map_json" else "unit_merge_map_json", "").orEmpty().hashCode()
        val salHistPref = prefs.getString(if (isDemo) "demo_allowance_salary_history_json" else "allowance_salary_history_json", "").orEmpty().hashCode()
        val salValPref = prefs.getString(if (isDemo) "demo_allowance_salary_value" else "allowance_salary_value", "").orEmpty().hashCode()
        val reqTs = ShiftRequestsHelper.getRequestsCacheTimestamp(appCtx)
        val cacheKey = "$currentYear|$isDemo|$en|${HolidayMedalHelper.version}|${DayNotesManager.version}|${NumeronCacheStore.monthCacheVersion}|${YearlyArchiveStore.version}|$kmPref|$mergePref|$salHistPref|$salValPref|$reqTs"
        synchronized(hofCacheLock) {
            if (cachedHofKey == cacheKey) {
                return@coroutineScope cachedHofData
            }
        }
        val years = YearDataLoader.resolveYearsWithData(appCtx, currentYear)

        var trackedYears = 0
        var firstYear = Int.MAX_VALUE
        var lastYear = 0
        var totalCoveredMonths = 0
        var totalWorkedDays = 0
        var totalSickDays = 0
        var totalOtherAbsenceDays = 0
        var totalShifts = 0
        var totalMinutes = 0
        var totalMorning = 0
        var totalEvening = 0
        var totalNight = 0
        var totalCommuteKm = 0.0
        var totalHolidays = 0

        val yearlyMinutesList = ArrayList<Pair<Int, Int>>()
        val yearlyShiftsList = ArrayList<Pair<Int, Int>>()
        val weekdayWorkedDays = IntArray(7)
        val weekdayMinutes = IntArray(7)
        val hourlyMinutes = IntArray(24)

        var evMin = 0
        var niMin = 0
        var saMin = 0
        var suMin = 0
        var hasAnyEuro = false
        var evEur = 0.0
        var niEur = 0.0
        var saEur = 0.0
        var suEur = 0.0
        var compCount = 0
        var compEur = 0.0
        var weightedBaseRateSum = 0.0
        var weightedBaseMinutes = 0L

        var bestWorkStreak = 0
        var bestWorkStreakYear = 0
        var bestWorkStreakDate: LocalDate? = null
        var bestWorkStreakEndDate: LocalDate? = null
        var bestSingleOffWork = 0
        var bestSingleOffGaps = 0
        var bestSingleOffYear = 0
        var bestSingleOffDate: LocalDate? = null
        var bestSingleOffEndDate: LocalDate? = null
        var bestOffStreak = 0
        var bestOffStreakYear = 0
        var bestOffStreakDate: LocalDate? = null
        var bestOffStreakEndDate: LocalDate? = null
        var busiestMonthMins = 0
        var busiestMonthIdx: Int? = null
        var busiestMonthYear = 0
        var longestDayMins = 0
        var longestDayDate: LocalDate? = null
        var shortestDayMins = Int.MAX_VALUE
        var shortestDayDate: LocalDate? = null
        var totalShortRestCount = 0
        var shortestRestMinutes: Int? = null
        var shortestRestDate: LocalDate? = null
        var shortestRestPrevDate: LocalDate? = null
        var totalFreeWeekends = 0
        var totalCoveredWeekends = 0
        var earliestStartMinutes: Int? = null
        var latestSameDayEnd: Int? = null
        var latestOvernightEnd: Int? = null
        var mostNights = 0
        var mostNightsYear = 0

        val unitAggMap = LinkedHashMap<String, Pair<Int, Int>>()
        val bestMedalByKind = LinkedHashMap<HolidayMedalHelper.HolidayKind, HolidayMedalHelper.HolidayMedal>()

        val computedPairs = years.map { y ->
            async(Dispatchers.Default) {
                val rep = YearlyReportHelper.computeReport(appCtx, y, includeComparison = false)
                if (rep.workedDays <= 0 && rep.totalShifts <= 0) return@async null
                val yKm = rep.extras?.commuteTotalKm ?: 0.0
                val yMedals = HolidayMedalHelper.computeYearMedals(
                    context = appCtx,
                    year = y,
                    coveredMonths = rep.coveredMonths,
                    nightCount = rep.nightCount,
                    sickDays = rep.sickDays,
                    unitsCount = rep.units.size,
                    longestWorkStreakDays = rep.funStats?.longestWorkStreakDays ?: 0,
                    longestSingleOffStreakDays = if ((rep.funStats?.longestSingleOffStreakSingleOffs ?: 0) > 0) (rep.funStats?.longestSingleOffStreakWorkDays ?: 0) else 0,
                    compensationCount = rep.extras?.allowances?.compensationCount ?: 0,
                    commuteTotalKm = yKm
                )
                Triple(y, rep, yMedals)
            }
        }.awaitAll().filterNotNull().sortedBy { it.first }

        for ((y, rep, yMedals) in computedPairs) {
            trackedYears++
            if (y < firstYear) firstYear = y
            if (y > lastYear) lastYear = y
            totalCoveredMonths += rep.coveredMonths
            totalWorkedDays += rep.workedDays
            totalSickDays += rep.sickDays
            totalOtherAbsenceDays += rep.otherAbsenceDays
            totalShifts += rep.totalShifts
            totalMinutes += rep.totalMinutes
            totalMorning += rep.morningCount
            totalEvening += rep.eveningCount
            totalNight += rep.nightCount
            yearlyMinutesList.add(y to rep.totalMinutes)
            yearlyShiftsList.add(y to rep.totalShifts)

            rep.extras?.let { ex ->
                totalCommuteKm += ex.commuteTotalKm
                for (i in 0 until minOf(7, ex.weekdayWorkedDays.size)) {
                    weekdayWorkedDays[i] += ex.weekdayWorkedDays[i]
                }
                for (i in 0 until minOf(7, ex.weekdayMinutes.size)) {
                    weekdayMinutes[i] += ex.weekdayMinutes[i]
                }
                val al = ex.allowances
                evMin += al.eveningMinutes
                niMin += al.nightMinutes
                saMin += al.saturdayMinutes
                suMin += al.sundayMinutes
                if (al.totalAllowanceEuros != null) {
                    hasAnyEuro = true
                    evEur += al.eveningEuros ?: 0.0
                    niEur += al.nightEuros ?: 0.0
                    saEur += al.saturdayEuros ?: 0.0
                    suEur += al.sundayEuros ?: 0.0
                }
                compCount += al.compensationCount
                compEur += al.compensationTotalEuros
                val baseKta = al.baseHourlyRate
                if (baseKta != null && baseKta > 0.0 && rep.totalMinutes > 0) {
                    weightedBaseRateSum += baseKta * rep.totalMinutes.toDouble()
                    weightedBaseMinutes += rep.totalMinutes.toLong()
                }
            }

            rep.insights?.let { ins ->
                for (h in 0 until minOf(24, ins.hourlyMinutes.size)) {
                    hourlyMinutes[h] += ins.hourlyMinutes[h]
                }
            }

            if (rep.nightCount > mostNights) {
                mostNights = rep.nightCount
                mostNightsYear = y
            }

            for (u in rep.units) {
                val cur = unitAggMap[u.unitName]
                unitAggMap[u.unitName] = ((cur?.first ?: 0) + u.workedDays) to ((cur?.second ?: 0) + u.totalMinutes)
            }

            rep.funStats?.let { fs ->
                totalHolidays += fs.holidaysWorkedCount
                if (fs.longestWorkStreakDays > bestWorkStreak) {
                    bestWorkStreak = fs.longestWorkStreakDays
                    bestWorkStreakYear = y
                    bestWorkStreakDate = fs.longestWorkStreakStart
                    bestWorkStreakEndDate = fs.longestWorkStreakEnd
                }
                if (fs.longestSingleOffStreakSingleOffs > 0 && fs.longestSingleOffStreakWorkDays > bestSingleOffWork) {
                    bestSingleOffWork = fs.longestSingleOffStreakWorkDays
                    bestSingleOffGaps = fs.longestSingleOffStreakSingleOffs
                    bestSingleOffYear = y
                    bestSingleOffDate = fs.longestSingleOffStreakStart
                    bestSingleOffEndDate = fs.longestSingleOffStreakEnd
                }
                if (fs.longestOffStreakDays > bestOffStreak) {
                    bestOffStreak = fs.longestOffStreakDays
                    bestOffStreakYear = y
                    bestOffStreakDate = fs.longestOffStreakStart
                    bestOffStreakEndDate = fs.longestOffStreakEnd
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
                if (fs.shortestDayMinutes in 1 until shortestDayMins) {
                    shortestDayMins = fs.shortestDayMinutes
                    shortestDayDate = fs.shortestDayDate
                }
                totalShortRestCount += fs.shortRestCount
                fs.shortestRestMinutes?.let { rMin ->
                    val curShort = shortestRestMinutes
                    if (curShort == null || rMin < curShort) {
                        shortestRestMinutes = rMin
                        shortestRestDate = fs.shortestRestDate
                        shortestRestPrevDate = fs.shortestRestPrevDate
                    }
                }
                totalFreeWeekends += fs.freeWeekendsCount
                totalCoveredWeekends += fs.coveredWeekendsCount
                fs.earliestStartMinutes?.let { sMin ->
                    val curEarly = earliestStartMinutes
                    if (curEarly == null || sMin < curEarly) {
                        earliestStartMinutes = sMin
                    }
                }
                fs.latestEndMinutes?.let { eMin ->
                    if (fs.latestEndWasOvernight) {
                        val curNightEnd = latestOvernightEnd
                        if (curNightEnd == null || eMin > curNightEnd) {
                            latestOvernightEnd = eMin
                        }
                    } else {
                        val curSameEnd = latestSameDayEnd
                        if (curSameEnd == null || eMin > curSameEnd) {
                            latestSameDayEnd = eMin
                        }
                    }
                }
            }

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

        if (trackedYears == 0) {
            synchronized(hofCacheLock) {
                cachedHofKey = cacheKey
                cachedHofData = null
            }
            return@coroutineScope null
        }

        val sortedUnits = unitAggMap.entries
            .map { CareerUnitStat(it.key, it.value.first, it.value.second) }
            .sortedWith(compareByDescending<CareerUnitStat> { it.totalMinutes }.thenByDescending { it.workedDays })

        val totalAllowMin = evMin + niMin + saMin + suMin
        val totalAllowEur = if (hasAnyEuro) evEur + niEur + saEur + suEur else null
        val combinedEur = when {
            totalAllowEur != null -> totalAllowEur + compEur
            compEur > 0.0 -> compEur
            else -> null
        }
        val careerAllowances = if (totalAllowMin > 0 || compCount > 0) {
            val avgBaseKta = if (weightedBaseMinutes > 0L) weightedBaseRateSum / weightedBaseMinutes.toDouble() else null
            val effKta = if (avgBaseKta != null && weightedBaseMinutes > 0L && combinedEur != null) {
                avgBaseKta + (combinedEur / (weightedBaseMinutes.toDouble() / 60.0))
            } else {
                null
            }
            YearlyReportExtrasHelper.YearlyAllowanceBreakdown(
                eveningMinutes = evMin,
                nightMinutes = niMin,
                saturdayMinutes = saMin,
                sundayMinutes = suMin,
                totalAllowanceMinutes = totalAllowMin,
                eveningEuros = if (hasAnyEuro) evEur else null,
                nightEuros = if (hasAnyEuro) niEur else null,
                saturdayEuros = if (hasAnyEuro) saEur else null,
                sundayEuros = if (hasAnyEuro) suEur else null,
                totalAllowanceEuros = totalAllowEur,
                compensationCount = compCount,
                compensationTotalEuros = compEur,
                combinedEuros = combinedEur,
                baseHourlyRate = avgBaseKta,
                effectiveHourlyRate = effKta
            )
        } else {
            null
        }

        val reqHits = YearlyInsightsHelper.computeRequestHitStats(
            context = appCtx,
            rangeStart = LocalDate.of(firstYear, 1, 1),
            rangeEnd = LocalDate.of(lastYear, 12, 31)
        )

        val (profKind, profM1, profM2) = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = totalShifts,
            morningCount = totalMorning,
            eveningCount = totalEvening,
            nightCount = totalNight,
            holidaysWorkedCount = totalHolidays,
            unitsCount = sortedUnits.size,
            yearsCount = trackedYears
        )

        val sortedMedals = bestMedalByKind.values.sortedWith(
            compareByDescending<HolidayMedalHelper.HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )

        val effLatestEnd = latestSameDayEnd ?: latestOvernightEnd
        val effLatestOvernight = latestSameDayEnd == null && latestOvernightEnd != null

        val built = HallOfFameData(
            trackedYearsCount = trackedYears,
            firstYear = firstYear,
            lastYear = lastYear,
            totalCoveredMonths = totalCoveredMonths,
            totalWorkedDays = totalWorkedDays,
            totalSickDays = totalSickDays,
            totalOtherAbsenceDays = totalOtherAbsenceDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            totalMorning = totalMorning,
            totalEvening = totalEvening,
            totalNight = totalNight,
            yearlyMinutes = yearlyMinutesList,
            yearlyShifts = yearlyShiftsList,
            weekdayWorkedDays = weekdayWorkedDays,
            weekdayMinutes = weekdayMinutes,
            hourlyMinutes = hourlyMinutes,
            units = sortedUnits,
            allowances = careerAllowances,
            totalCommuteKm = totalCommuteKm,
            totalHolidaysWorked = totalHolidays,
            bestWorkStreakDays = bestWorkStreak,
            bestWorkStreakYear = bestWorkStreakYear,
            bestWorkStreakDate = bestWorkStreakDate,
            bestWorkStreakEndDate = bestWorkStreakEndDate,
            bestSingleOffStreakWorkDays = bestSingleOffWork,
            bestSingleOffStreakSingleOffs = bestSingleOffGaps,
            bestSingleOffStreakYear = bestSingleOffYear,
            bestSingleOffStreakDate = bestSingleOffDate,
            bestSingleOffStreakEndDate = bestSingleOffEndDate,
            bestOffStreakDays = bestOffStreak,
            bestOffStreakYear = bestOffStreakYear,
            bestOffStreakDate = bestOffStreakDate,
            bestOffStreakEndDate = bestOffStreakEndDate,
            busiestMonthMinutes = busiestMonthMins,
            busiestMonthIndex = busiestMonthIdx,
            busiestMonthYear = busiestMonthYear,
            longestDayMinutes = longestDayMins,
            longestDayDate = longestDayDate,
            shortestDayMinutes = if (shortestDayMins == Int.MAX_VALUE) 0 else shortestDayMins,
            shortestDayDate = shortestDayDate,
            totalShortRestCount = totalShortRestCount,
            shortestRestMinutes = shortestRestMinutes,
            shortestRestDate = shortestRestDate,
            shortestRestPrevDate = shortestRestPrevDate,
            totalFreeWeekends = totalFreeWeekends,
            totalCoveredWeekends = totalCoveredWeekends,
            earliestStartMinutes = earliestStartMinutes,
            latestEndMinutes = effLatestEnd,
            latestEndWasOvernight = effLatestOvernight,
            mostNightsInYear = mostNights,
            mostNightsYear = mostNightsYear,
            requestHits = reqHits,
            careerProfileKind = profKind,
            careerProfileM1 = profM1,
            careerProfileM2 = profM2,
            careerMedals = sortedMedals
        )
        synchronized(hofCacheLock) {
            cachedHofKey = cacheKey
            cachedHofData = built
        }
        built
    }

    fun showHallOfFameDialog(
        context: Context,
        initialScrollY: Int = 0,
        onOpenCalendarHighlight: ((CalendarFocusHighlight, Int) -> Unit)? = null
    ) {
        val mainAct = MainActivity.findIn(context)
        val openHighlightCallback: ((CalendarFocusHighlight, Int) -> Unit)? = onOpenCalendarHighlight
            ?: mainAct?.let { act ->
                { hl, savedScroll ->
                    act.openCalendarHighlight(hl) {
                        showHallOfFameDialog(context, initialScrollY = savedScroll)
                    }
                }
            }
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

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.78f)
            .toInt()
            .coerceAtLeast(dp(340))
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST))
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(contentHost)
        }
        root.addView(UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) },
            accentHex = goldHex
        )

        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
        )

        dialog.show()

        val hofJob = AppCoroutines.launchIo {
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

                val animEnabled = UiStyleHelper.areAnimationsEnabled(context)
                val prefs = context.numeronPrefs()
                val (morningColor, eveningColor, nightColor) = UiStyleHelper.shiftCategoryColors(prefs)

                // 1. Bento Hero -kortti (samanlainen kuin vuosikoosteessa)
                val spanText = if (hof.firstYear == hof.lastYear) "${hof.firstYear}" else "${hof.firstYear}–${hof.lastYear}"
                val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(hof.totalMinutes, en)
                val totalDays24h = ShiftDomainUtils.formatDecimal(hof.totalMinutes / 1440.0, en, 1)
                val (heroInfoBg, heroInfoBd, heroInfoFg) = UiStyleHelper.infoColors(context)
                val heroCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.heroCornerAccentBg(
                        context = context,
                        startHex = UiStyleHelper.heroStartHex(context),
                        endHex = UiStyleHelper.heroEndHex(context),
                        radiusDp = 16f,
                        accentHex = goldHex,
                        strong = true
                    )
                    setPadding(dp(15), dp(13), dp(15), dp(12))
                }
                val heroTopRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                heroTopRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_hero_label)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.06f
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                heroTopRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_hero_span_pill, spanText, hof.totalCoveredMonths)
                        setTextColor(UiStyleHelper.parseColorCached(heroInfoFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, heroInfoBg, 99f, heroInfoBd)
                        setPadding(dp(9), dp(2), dp(9), dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(heroTopRow)

                val heroMainRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(3))
                }
                heroMainRow.addView(
                    TextView(context).apply {
                        text = "$totalHoursStr h"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                        setTypeface(typeface, Typeface.BOLD)
                        includeFontPadding = false
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                val shiftWordHero = DemoModeHelper.str(
                    context,
                    if (hof.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many
                )
                heroMainRow.addView(
                    TextView(context).apply {
                        text = "${hof.totalShifts} $shiftWordHero"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, altBg, 99f)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(heroMainRow)

                heroCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_fun_work_24h_val, totalDays24h)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, 0, 0, dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )

                val heroStrip = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 11f)
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                }
                val sickValColor = if (hof.totalSickDays == 0) {
                    UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
                } else {
                    UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
                }
                fun addHeroMetric(valStr: String, lblStr: String, valCol: Int, showDivider: Boolean) {
                    val col = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    col.addView(
                        TextView(context).apply {
                            text = valStr
                            setTextColor(valCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    col.addView(
                        TextView(context).apply {
                            text = lblStr
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            maxLines = 1
                        }
                    )
                    heroStrip.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    if (showDivider) {
                        heroStrip.addView(
                            View(context).apply { setBackgroundColor(hairlineColor) },
                            LayoutParams(1, dp(22)).apply { gravity = Gravity.CENTER_VERTICAL }
                        )
                    }
                }
                addHeroMetric(hof.totalWorkedDays.toString(), DemoModeHelper.str(context, R.string.yearly_stat_worked_days), primaryColor, true)
                addHeroMetric(hof.totalSickDays.toString(), DemoModeHelper.str(context, R.string.hof_hero_sick_short), sickValColor, true)
                addHeroMetric(hof.totalOtherAbsenceDays.toString(), DemoModeHelper.str(context, R.string.hof_hero_other_off_short), secondaryColor, false)
                heroCard.addView(heroStrip)
                contentHost.addView(heroCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                // 2. Vuorojakauma-donitsi (Aamu / Ilta / Yö)
                if (hof.totalShifts > 0) {
                    val totalF = hof.totalShifts.toFloat()
                    val chartCard = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(dp(13), dp(11), dp(13), dp(11))
                    }
                    val donut = YearlyReportHelper.DonutChartView(
                        context = context,
                        slices = listOf(
                            morningColor to hof.totalMorning.toFloat(),
                            eveningColor to hof.totalEvening.toFloat(),
                            nightColor to hof.totalNight.toFloat()
                        ),
                        centerMain = hof.totalShifts.toString(),
                        centerSub = shiftWordHero,
                        mainTextColor = primaryColor,
                        subTextColor = mutedColor
                    )
                    chartCard.addView(donut, LayoutParams(dp(92), dp(92)).apply { marginEnd = dp(14) })

                    val legendCol = LinearLayout(context).apply { orientation = VERTICAL }
                    fun addLegendRow(dotColor: Int, label: String, count: Int) {
                        val pct = ((count / totalF) * 100f).roundToInt()
                        val row = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(3), 0, dp(3))
                        }
                        row.addView(
                            View(context).apply {
                                background = UiStyleHelper.ovalBg(dotColor)
                            },
                            LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
                        )
                        row.addView(
                            TextView(context).apply {
                                text = label
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                        )
                        row.addView(
                            TextView(context).apply {
                                text = "$count ($pct %)"
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                setTypeface(typeface, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        legendCol.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    }
                    addLegendRow(morningColor, DemoModeHelper.str(context, R.string.yearly_type_morning), hof.totalMorning)
                    addLegendRow(eveningColor, DemoModeHelper.str(context, R.string.yearly_type_evening), hof.totalEvening)
                    addLegendRow(nightColor, DemoModeHelper.str(context, R.string.yearly_type_night), hof.totalNight)
                    chartCard.addView(legendCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    contentHost.addView(chartCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
                }

                // 3. Vuosittaiset työtunnit (pylväskaavio, jos >= 2 vuotta dataa)
                if (hof.yearlyMinutes.size >= 2) {
                    val avgYearMins = (hof.totalMinutes.toDouble() / hof.yearlyMinutes.size.toDouble()).roundToInt()
                    val avgStr = DemoModeHelper.str(
                        context,
                        R.string.hof_yearly_chart_avg,
                        ShiftDomainUtils.formatHoursDecimal(avgYearMins, en)
                    )
                    val yrHeaderRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(2), 0, dp(6))
                    }
                    yrHeaderRow.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_yearly_chart_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    val yrDetailTv = TextView(context).apply {
                        text = avgStr
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                    yrHeaderRow.addView(yrDetailTv)
                    contentHost.addView(yrHeaderRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                    val yrCard = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(dp(10), dp(10), dp(10), dp(8))
                    }
                    val yrMinsArr = IntArray(hof.yearlyMinutes.size) { hof.yearlyMinutes[it].second }
                    val yrLabels = Array(hof.yearlyMinutes.size) { idx ->
                        val yNum = hof.yearlyMinutes[idx].first
                        if (hof.yearlyMinutes.size <= 6) yNum.toString() else "'${yNum % 100}"
                    }
                    val yrChart = YearlyReportExtrasHelper.MonthlyHoursBarChartView(
                        context = context,
                        monthlyMinutes = yrMinsArr,
                        monthInitials = yrLabels,
                        en = en,
                        animateEnabled = animEnabled,
                        onMonthSelected = { idx ->
                            if (idx == null || idx !in hof.yearlyMinutes.indices) {
                                yrDetailTv.text = avgStr
                            } else {
                                val (yNum, mins) = hof.yearlyMinutes[idx]
                                val shCnt = hof.yearlyShifts.getOrNull(idx)?.second ?: 0
                                val hStr = ShiftDomainUtils.formatHoursDecimal(mins, en)
                                val shWord = DemoModeHelper.str(context, if (shCnt == 1) R.string.shift_word_one else R.string.shift_word_many)
                                yrDetailTv.text = DemoModeHelper.str(context, R.string.yearly_monthly_chart_sel, yNum.toString(), hStr, shCnt, shWord)
                            }
                        }
                    )
                    yrCard.addView(yrChart, LayoutParams(LayoutParams.MATCH_PARENT, dp(116)))
                    contentHost.addView(yrCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
                }

                // 4. Työpäivät viikonpäivittäin + 24 h uran vuorokello
                YearlyReportExtrasHelper.appendWeekdayBarChartSection(context, contentHost, hof.weekdayWorkedDays, hof.weekdayMinutes)
                YearlyInsightsHelper.appendShiftClock24hSection(context, contentHost, hof.hourlyMinutes)

                // 5. Toimipisteet koko uralta
                if (hof.units.isNotEmpty()) {
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_units_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, dp(2), 0, dp(6))
                        }
                    )
                    val unitsBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(dp(12), dp(11), dp(12), dp(9))
                    }
                    val palette = UiStyleHelper.unitChartPalette(context)
                    val totUnitMins = hof.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                    val segments = hof.units.mapIndexed { idx, u ->
                        palette[idx % palette.size] to u.totalMinutes.toFloat()
                    }
                    unitsBox.addView(
                        YearlyReportHelper.StackedBarView(context, segments),
                        LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply { bottomMargin = dp(9) }
                    )
                    hof.units.forEachIndexed { idx, u ->
                        val uColor = palette[idx % palette.size]
                        val uHours = ShiftDomainUtils.formatHoursDecimal(u.totalMinutes, en)
                        val uPct = ((u.totalMinutes.toFloat() / totUnitMins.toFloat()) * 100f).roundToInt()
                        val row = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(4), 0, dp(4))
                        }
                        row.addView(
                            View(context).apply {
                                background = UiStyleHelper.ovalBg(uColor)
                            },
                            LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
                        )
                        row.addView(
                            TextView(context).apply {
                                text = u.unitName
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                setTypeface(typeface, Typeface.BOLD)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                        )
                        row.addView(
                            TextView(context).apply {
                                text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        unitsBox.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        if (idx < hof.units.lastIndex) {
                            unitsBox.addView(
                                View(context).apply { setBackgroundColor(hairlineColor) },
                                LayoutParams(LayoutParams.MATCH_PARENT, 1)
                            )
                        }
                    }
                    contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
                }

                // 6. Koko uran lisät ja kertakorvaukset
                hof.allowances?.let { allow ->
                    YearlyReportExtrasHelper.appendAllowancesBreakdownSection(context, contentHost, allow)
                }

                // 7. Koko uran profiili + mitalivitriini
                val profileCard = YearlyFunStatsHelper.createProfileCardView(
                    context = context,
                    kind = hof.careerProfileKind,
                    metric1 = hof.careerProfileM1,
                    metric2 = hof.careerProfileM2,
                    animEnabled = animEnabled,
                    kickerRes = R.string.hof_profile_kicker
                )
                contentHost.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                if (hof.careerMedals.isNotEmpty()) {
                    HolidayMedalHelper.appendYearMedalsCard(
                        context = context,
                        parent = contentHost,
                        medals = hof.careerMedals,
                        animateEnabled = animEnabled
                    )
                }

                // 8. Laajennetut kaikkien aikojen ennätykset
                val records = ArrayList<HofRecordRow>()
                val posHex = UiStyleHelper.positiveTextHex(context)
                val warnHex = UiStyleHelper.warningIconHex(context)
                val negHex = UiStyleHelper.negativeTextHex(context)
                val reqHex = UiStyleHelper.requestColors(context).third
                if (hof.bestWorkStreakDays >= 2) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_work_streak)
                    val valStr = DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestWorkStreakDays, hof.bestWorkStreakYear)
                    val sDate = hof.bestWorkStreakDate
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestWorkStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.bestSingleOffStreakSingleOffs > 0 && hof.bestSingleOffStreakWorkDays >= 5) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_single_off_streak)
                    val valStr = DemoModeHelper.str(
                        context,
                        R.string.hof_rec_single_off_val,
                        hof.bestSingleOffStreakWorkDays,
                        hof.bestSingleOffStreakSingleOffs,
                        hof.bestSingleOffStreakYear
                    )
                    val sDate = hof.bestSingleOffStreakDate
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestSingleOffStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.bestOffStreakDays >= 3) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_off_streak)
                    val valStr = DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestOffStreakDays, hof.bestOffStreakYear)
                    val sDate = hof.bestOffStreakDate
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestOffStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.busiestMonthIndex != null && hof.busiestMonthMinutes > 0) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_busiest_month)
                    val mNames = DemoModeHelper.strArray(context, R.array.months_full)
                    val mName = mNames.getOrElse(hof.busiestMonthIndex - 1) { "${hof.busiestMonthIndex}" }
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.busiestMonthMinutes, en)
                    val valStr = "$mName ${hof.busiestMonthYear} ($hStr h)"
                    val targetYm = YearMonth.of(hof.busiestMonthYear, hof.busiestMonthIndex.coerceIn(1, 12))
                    records.add(
                        HofRecordRow(
                            accentHex,
                            lbl,
                            valStr,
                            highlight = CalendarFocusHighlight(
                                startDate = targetYm.atDay(1),
                                endDate = targetYm.atEndOfMonth(),
                                label = "$lbl • $valStr",
                                accentHex = accentHex,
                                highlightCells = false
                            )
                        )
                    )
                }
                if (hof.longestDayMinutes > 0) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_longest_day)
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.longestDayMinutes, en)
                    val dPart = hof.longestDayDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE)?.let { " ($it)" }.orEmpty()
                    val valStr = "$hStr h$dPart"
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = hof.longestDayDate?.let { d ->
                                CalendarFocusHighlight(
                                    startDate = d,
                                    endDate = d,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.shortestDayMinutes > 0 && hof.shortestDayMinutes < hof.longestDayMinutes) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_shortest_day)
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.shortestDayMinutes, en)
                    val dPart = hof.shortestDayDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE)?.let { " ($it)" }.orEmpty()
                    val valStr = "$hStr h$dPart"
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            valStr,
                            highlight = hof.shortestDayDate?.let { d ->
                                CalendarFocusHighlight(
                                    startDate = d,
                                    endDate = d,
                                    label = "$lbl • $valStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.totalShortRestCount > 0 && hof.shortestRestMinutes != null) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_short_rests)
                    val restStr = YearlyFunStatsHelper.formatRestDuration(context, hof.shortestRestMinutes)
                    val restDate = hof.shortestRestDate
                    val restStart = hof.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
                    records.add(
                        HofRecordRow(
                            negHex,
                            lbl,
                            DemoModeHelper.str(
                                context,
                                R.string.yearly_fun_short_rests_val,
                                hof.totalShortRestCount,
                                restStr
                            ),
                            highlight = if (restStart != null && restDate != null) {
                                CalendarFocusHighlight(
                                    startDate = restStart,
                                    endDate = restDate,
                                    label = "$lbl • $restStr",
                                    accentHex = negHex,
                                    highlightCells = true
                                )
                            } else null
                        )
                    )
                } else if (hof.shortestRestMinutes != null) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_tightest_rest)
                    val restStr = YearlyFunStatsHelper.formatRestDuration(context, hof.shortestRestMinutes)
                    val restDate = hof.shortestRestDate
                    val restStart = hof.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            restStr,
                            highlight = if (restStart != null && restDate != null) {
                                CalendarFocusHighlight(
                                    startDate = restStart,
                                    endDate = restDate,
                                    label = "$lbl • $restStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            } else null
                        )
                    )
                }
                if (hof.totalCoveredWeekends > 0) {
                    val wkPct = ((hof.totalFreeWeekends.toDouble() / hof.totalCoveredWeekends.toDouble()) * 100.0).roundToInt()
                    records.add(
                        HofRecordRow(
                            posHex,
                            DemoModeHelper.str(context, R.string.yearly_fun_free_weekends),
                            "${hof.totalFreeWeekends} / ${hof.totalCoveredWeekends} ($wkPct %)"
                        )
                    )
                }
                if (hof.totalHolidaysWorked > 0) {
                    records.add(
                        HofRecordRow(
                            warnHex,
                            DemoModeHelper.str(context, R.string.hof_total_holidays),
                            "${hof.totalHolidaysWorked}"
                        )
                    )
                }
                if (hof.earliestStartMinutes != null && hof.latestEndMinutes != null) {
                    val earlyStr = ShiftDomainUtils.formatClockMinutes(hof.earliestStartMinutes)
                    val lateStr = ShiftDomainUtils.formatClockMinutes(hof.latestEndMinutes)
                    val extVal = if (hof.latestEndWasOvernight) {
                        DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes_overnight, earlyStr, lateStr)
                    } else {
                        "$earlyStr / $lateStr"
                    }
                    records.add(
                        HofRecordRow(
                            accentHex,
                            DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes),
                            extVal
                        )
                    )
                }
                if (hof.mostNightsInYear > 0) {
                    records.add(
                        HofRecordRow(
                            reqHex,
                            DemoModeHelper.str(context, R.string.hof_rec_most_nights),
                            DemoModeHelper.str(context, R.string.hof_rec_nights_year, hof.mostNightsInYear, hof.mostNightsYear)
                        )
                    )
                }
                hof.requestHits?.let { rh ->
                    val pct = rh.hitPercent
                    if (pct != null && rh.decided > 0) {
                        records.add(
                            HofRecordRow(
                                posHex,
                                DemoModeHelper.str(context, R.string.hof_req_hits_label),
                                DemoModeHelper.str(context, R.string.hof_req_hits_val, pct, rh.approved, rh.decided)
                            )
                        )
                    }
                }

                if (records.isNotEmpty()) {
                    val anyLinkable = openHighlightCallback != null && records.any { it.highlight != null }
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
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                    }
                    records.forEachIndexed { idx, item ->
                        val hl = item.highlight
                        val clickable = openHighlightCallback != null && hl != null
                        val r = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(4), dp(5), dp(4), dp(5))
                            if (openHighlightCallback != null && hl != null) {
                                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                                setOnClickListener {
                                    UiStyleHelper.performTickHaptic(it)
                                    val savedScrollY = scroll.scrollY
                                    dialog.dismiss()
                                    openHighlightCallback.invoke(hl, savedScrollY)
                                }
                            }
                        }
                        r.addView(
                            View(context).apply {
                                background = UiStyleHelper.ovalBg(item.dotHex)
                            },
                            LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = item.label
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = item.value
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.END
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        if (anyLinkable) {
                            if (clickable) {
                                r.addView(
                                    TextView(context).apply {
                                        text = "›"
                                        setTextColor(mutedColor)
                                        alpha = 0.72f
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                                        includeFontPadding = false
                                    },
                                    LayoutParams(dp(12), LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4) }
                                )
                            } else {
                                r.addView(
                                    View(context),
                                    LayoutParams(dp(12), 1).apply { marginStart = dp(4) }
                                )
                            }
                        }
                        recCard.addView(r)
                        if (idx < records.lastIndex) {
                            recCard.addView(
                                View(context).apply { setBackgroundColor(hairlineColor) },
                                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                                    marginStart = dp(4)
                                    marginEnd = dp(4)
                                }
                            )
                        }
                    }
                    contentHost.addView(recCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
                }

                // 9. Työmatkat Suomen kartalla (koko ura)
                YearlyFunStatsHelper.appendCommuteMapCard(
                    context = context,
                    parent = contentHost,
                    totalCommuteKm = hof.totalCommuteKm,
                    animEnabled = animEnabled,
                    delayMs = 40L,
                    showFunTimeComparison = true
                )
                if (initialScrollY > 0) {
                    scroll.post {
                        if (dialog.isShowing) scroll.scrollTo(0, initialScrollY)
                    }
                }
            }
        }
        dialog.setOnDismissListener { hofJob.cancel() }
    }

    // =========================================================================
    // 2. JAETTAVA "VUOSI KUVANA" -PNG-KORTTI (EI PALKKA- TAI YKSIKKÖTIETOJA)
    // =========================================================================

    fun shareYearCardAsPng(context: Context, report: YearlyReportHelper.YearlyReportData) {
        if (!isSharingYearCard.compareAndSet(false, true)) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.ui_1892d971), Toast.LENGTH_SHORT).show()
            return
        }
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
                    isSharingYearCard.set(false)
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
        val (morningCol, eveningCol, nightCol) = UiStyleHelper.shiftCategoryColors(prefs)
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
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_card_kicker).uppercase(DemoModeHelper.appLocale(context)), pad, y + 22f, kickerPaint)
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
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_split_title).uppercase(DemoModeHelper.appLocale(context)), pad + 28f, y + 38f, kickerPaint)

        val boldLabelPaint = Paint(subPaint).apply { color = primaryCol; textSize = 23f }
        var legY = y + 96f
        for ((sCol, cnt, lblRes) in slices) {
            val pct = ((cnt / totSh) * 100f).roundToInt()
            fillPaint.color = sCol
            canvas.drawCircle(pad + 244f, legY - 7f, 9f, fillPaint)
            canvas.drawText("${DemoModeHelper.str(context, lblRes)} $pct %", pad + 266f, legY, boldLabelPaint)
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
                DemoModeHelper.str(context, R.string.yearly_clock_header).uppercase(DemoModeHelper.appLocale(context)),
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
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_colormap_header).uppercase(DemoModeHelper.appLocale(context)), pad + 28f, y + 38f, kickerPaint)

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

        // 5. Alakortti: Vuoden mitalit + Suomen työmatkakartta (ei toimipistenimiä)
        val commuteKm = report.extras?.commuteTotalKm ?: 0.0
        val medals = report.holidayMedals
        val botCardH = (h - y - 82f).coerceAtLeast(240f)
        val botRect = RectF(pad, y, w - pad, y + botCardH)
        fillPaint.color = cardCol
        canvas.drawRoundRect(botRect, 26f, 26f, fillPaint)
        canvas.drawRoundRect(botRect, 26f, 26f, strokePaint)

        val leftHalfW = if (commuteKm >= 1.0) contentW * 0.56f else contentW - 56f
        canvas.drawText(
            DemoModeHelper.str(context, R.string.yearly_medals_kicker).uppercase(DemoModeHelper.appLocale(context)),
            pad + 28f,
            y + 42f,
            kickerPaint
        )
        if (medals.isNotEmpty()) {
            val maxCols = 4
            val medalR = 23f
            val colStep = ((leftHalfW - 40f) / maxCols).coerceAtMost(84f)
            val rowStep = 56f
            val badgeNumPaint = Paint(subPaint).apply {
                textAlign = Paint.Align.CENTER
                color = cardCol
                textSize = 18f
            }
            val medalRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val showMedals = medals.take(8)
            showMedals.forEachIndexed { idx, m ->
                val rc = idx % maxCols
                val rr = idx / maxCols
                val mcx = pad + 28f + medalR + rc * colStep
                val mcy = y + 66f + medalR + rr * rowStep
                val metalC = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, m.tier.level))
                fillPaint.color = metalC
                canvas.drawCircle(mcx, mcy, medalR, fillPaint)
                medalRingPaint.color = ColorUtils.setAlphaComponent(cardCol, 180)
                canvas.drawCircle(mcx, mcy, medalR * 0.78f, medalRingPaint)
                val bTxt = HolidayMedalHelper.compactMedalBadgeText(m)
                badgeNumPaint.textSize = if (bTxt.length >= 4) 13.5f else 17f
                canvas.drawText(bTxt, mcx, mcy + 6f, badgeNumPaint)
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
            val finBorder = YearlyFunStatsHelper.FINLAND_BORDER
            for (i in finBorder.indices step 2) {
                val px = mapX + finBorder[i] * mapW
                val py = mapY + finBorder[i + 1] * mapH
                if (i == 0) finPath.moveTo(px, py) else finPath.lineTo(px, py)
            }
            finPath.close()
            fillPaint.color = cardAltCol
            canvas.drawPath(finPath, fillPaint)
            strokePaint.color = borderCol
            canvas.drawPath(finPath, strokePaint)

            val targetCity = YearlyFunStatsHelper.pickCommuteCity(commuteKm).first
            val hx = mapX + YearlyFunStatsHelper.HELSINKI.nx * mapW
            val hy = mapY + YearlyFunStatsHelper.HELSINKI.ny * mapH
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
            val kmStr = ShiftDomainUtils.formatDecimal(commuteKm, en, 0)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_cmp_commute).uppercase(DemoModeHelper.appLocale(context)), txtX, y + 92f, kickerPaint)
            canvas.drawText("$kmStr km", txtX, y + 142f, Paint(kpiValPaint).apply { textSize = 36f })
            val routeTxt = DemoModeHelper.str(context, R.string.yearly_share_route_short, targetCity.name)
            canvas.drawText(routeTxt, txtX, y + 178f, Paint(smallPaint).apply { color = secondaryCol; textSize = 22f })
        }

        val footerPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 21f }
        canvas.drawText(DemoModeHelper.str(context, R.string.app_name), w / 2f, h - 30f, footerPaint)

        return bmp
    }
}
