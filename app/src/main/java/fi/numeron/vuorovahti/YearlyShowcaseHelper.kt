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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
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
        val cacheKey = "$currentYear|$isDemo|$en|${HolidayMedalHelper.version}|${DayNotesManager.version}|${NumeronCacheStore.monthCacheVersion}|${YearlyArchiveStore.version}|$kmPref|$mergePref"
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
                    shortRestCount = rep.funStats?.shortRestCount ?: 0,
                    compensationCount = rep.extras?.allowances?.compensationCount ?: 0,
                    commuteTotalKm = yKm
                )
                Triple(y, rep, yMedals)
            }
        }.awaitAll().filterNotNull()

        for ((y, rep, yMedals) in computedPairs) {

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

        val topUnit = unitDaysMap.entries.maxByOrNull { it.value }
        val sortedMedals = bestMedalByKind.values.sortedWith(
            compareByDescending<HolidayMedalHelper.HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )

        val built = HallOfFameData(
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
        synchronized(hofCacheLock) {
            cachedHofKey = cacheKey
            cachedHofData = built
        }
        built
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
        root.addView(UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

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
                val totalDays24h = ShiftDomainUtils.formatDecimal(hof.totalMinutes / 1440.0, en, 1)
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
                    val kmStr = ShiftDomainUtils.formatDecimal(hof.totalCommuteKm, en, 0)
                    val earthPct = ShiftDomainUtils.formatDecimal((hof.totalCommuteKm / YearlyFunStatsHelper.EARTH_CIRCUMFERENCE_KM) * 100.0, en, 1)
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

                // 3. Koko uran mitalivitriini
                if (hof.careerMedals.isNotEmpty()) {
                    HolidayMedalHelper.appendYearMedalsCard(
                        context = context,
                        parent = contentHost,
                        medals = hof.careerMedals,
                        animateEnabled = UiStyleHelper.areAnimationsEnabled(context)
                    )
                }
            }
        }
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
            DemoModeHelper.str(context, R.string.yearly_medals_kicker).uppercase(Locale.getDefault()),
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
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_cmp_commute).uppercase(Locale.getDefault()), txtX, y + 92f, kickerPaint)
            canvas.drawText("$kmStr km", txtX, y + 142f, Paint(kpiValPaint).apply { textSize = 36f })
            val routeTxt = DemoModeHelper.str(context, R.string.yearly_share_route_short, targetCity.name)
            canvas.drawText(routeTxt, txtX, y + 178f, Paint(smallPaint).apply { color = secondaryCol; textSize = 22f })
        }

        val footerPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 21f }
        canvas.drawText(DemoModeHelper.str(context, R.string.app_name), w / 2f, h - 30f, footerPaint)

        return bmp
    }
}
