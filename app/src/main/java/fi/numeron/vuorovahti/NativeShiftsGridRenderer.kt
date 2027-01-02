package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import fi.numeron.vuorovahti.NativeShiftsView.WeekAbsenceSpan
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import kotlin.math.abs
import android.view.View.MeasureSpec
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils

/**
 * Kuukausikalenterin 7-sarakkeisen ruudukon, 3 viikon jakso-otsikoiden ja yhtenäisten
 * poissaolopalkkien piirtologiikka (erotettu NativeShiftsView.kt-tiedostosta).
 */
private data class WeekOvernightSpan(
    val startOffset: Int,
    val endOffset: Int,
    val startsAtMidpoint: Boolean,
    val endsAtMidpoint: Boolean,
    val label: String,
    val bgRgb: Int,
    val fgColor: Int,
    val isAdded: Boolean,
    val isModified: Boolean,
    val isBundled: Boolean,
    val alphaFactor: Float
)

private fun buildSplitOvernightDrawable(
    context: Context,
    rgb: Int,
    rL: Float,
    rR: Float
): Drawable {
    val radii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
    if (!UiStyleHelper.isTintedShifts(context)) {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(rgb)
        }
    }
    val isLight = UiStyleHelper.isLight(context)
    val fillAlpha = when {
        isLight -> 38
        UiStyleHelper.isAmoled(context) -> 54
        else -> 48
    }
    val strokeAlpha = if (isLight) 95 else 105
    val base = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }
    if (rL <= 0f) return base
    val accent = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(rL, rL, 0f, 0f, 0f, 0f, rL, rL)
        setColor(rgb)
    }
    return LayerDrawable(arrayOf(base, accent)).apply {
        setLayerWidth(1, UiStyleHelper.dp(context, 3))
        setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
    }
}

internal fun NativeShiftsView.updateDockedPeriodDetailFast() {
    if (!isTwoPaneLandscape || !isCenterWeekListActive) return
    val ym = displayedMonth
    val combinedMap = buildCombinedDayMap()
    val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
    val dockedNow = LocalDate.now()
    val refDate = selectedPeriodStart
        ?: activeWeekAnchorDate
        ?: if (YearMonth.from(dockedNow) == ym) dockedNow else ym.atDay(15)
    val pr = resolvePeriodRange(refDate, anchorMonday)
    val ps = computePeriodStats(pr.start, pr.end, combinedMap)
    val availableMonths = LinkedHashSet<String>().apply {
        if (currentMonthLoaded) add(ym.toString())
        addAll(adjacentLoadedMonths)
    }
    val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
    val preKey = buildPrecomputedBalancesKey(ym, currentMonthLoaded, adjacentLoadedMonths.size)
    val pb = if (balanceEnabled) {
        val cached = if (precomputedBalancesKey == preKey) precomputedPeriodBalances[pr.start] else null
        cached ?: PeriodBalanceManager.computePeriodBalance(
            context = context,
            periodStart = pr.start,
            periodEnd = pr.end,
            combinedDayMap = combinedMap,
            availableMonths = availableMonths
        )
    } else {
        null
    }
    selectedPeriodStart = pr.start
    updateDockedPeriodDetail(PeriodPanelData(pr.start, pr.end, ps, pb), combinedMap)
}

@SuppressLint("ClickableViewAccessibility")
internal fun NativeShiftsView.renderCalendarGridInternal() {
    if (isTwoPaneLandscape && isCenterWeekListActive) {
        updateDockedPeriodDetailFast()
        return
    }
    gridContainer.removeAllViews()
    val en = DemoModeHelper.isEnglish(context)
    val ym = displayedMonth
    val today = LocalDate.now()
    val combinedMap = buildCombinedDayMap()

    val prefs = context.numeronPrefs()
    val (morningRgb, eveningRgb, nightRgb) = UiStyleHelper.shiftCategoryColors(prefs)
    val showShiftPeriods = prefs.getBoolean(PrefKeys.SHOW_SHIFT_PERIODS, true)
    val showHolidays = prefs.getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)
    val showShortRest = prefs.getBoolean(PrefKeys.SHOW_SHORT_REST_WARNING, true)
    val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
    val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
    val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)

    // Ratkaistaan teemavärit kerran ennen viikko- ja päiväsilmukoita
    val accentHex = UiStyleHelper.accentHex(context)
    val accentAltHex = UiStyleHelper.accentAltHex(context)
    val periodBarStartHex = UiStyleHelper.periodBarStartHex(context)
    val periodBarMidHex = UiStyleHelper.periodBarMidHex(context)
    val textMutedHex = UiStyleHelper.textMutedHex(context)
    val warningIconHex = UiStyleHelper.warningIconHex(context)
    val otherMonthCellHex = UiStyleHelper.otherMonthCellHex(context)
    val holidayCellHex = UiStyleHelper.holidayCellHex(context)
    val todayCellHex = UiStyleHelper.todayCellHex(context)
    val weekendCellHex = UiStyleHelper.weekendCellHex(context)
    val cardHex = UiStyleHelper.cardHex(context)
    val cardAltHex = UiStyleHelper.cardAltHex(context)
    val (reqBg, reqBd, reqFgHex) = UiStyleHelper.requestColors(context)

    val dividerColor = UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context))
    val textHintColor = UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context))
    val textMutedColor = UiStyleHelper.parseColorCached(textMutedHex)
    val textSoftColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))
    val weekendTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.weekendTextHex(context))
    val holidayTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context))
    val holidaySubTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidaySubTextHex(context))
    val otherMonthTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherMonthTextHex(context))
    val otherMonthWeekendTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherMonthWeekendTextHex(context))
    val otherMonthHolidayTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherMonthHolidayTextHex(context))
    val todayCircleTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.todayCircleTextHex(context))
    val accentColor = UiStyleHelper.parseColorCached(accentHex)
    val positiveTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
    val negativeTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
    val commentDotColor = UiStyleHelper.parseColorCached(UiStyleHelper.commentDotHex(context))
    val compDotColor = UiStyleHelper.parseColorCached(UiStyleHelper.compensationDotHex(context))
    val sickSubTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickSubTextHex())
    val vacBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
    val sickBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
    val otherAbsBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))
    val otherAbsFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeFgHex())
    val paydayDatesInGrid = ShiftAllowanceHelper.resolvePaydayDatesForRange(
        context = context,
        rangeStart = ym.minusMonths(1).atDay(1),
        rangeEnd = ym.plusMonths(1).atEndOfMonth()
    )
    val (paydayBgHex, paydayBdHex, paydayFgHex) = UiStyleHelper.positiveColors(context)
    val paydayFgColor = UiStyleHelper.parseColorCached(paydayFgHex)
    val gridDensity = resources.displayMetrics.density.coerceAtLeast(1f)
    val screenWidthDp = resources.displayMetrics.widthPixels / gridDensity
    val approxCellInnerDp = if (isTwoPaneLandscape) {
        (screenWidthDp * 0.48f - 28f) / 7f - 4f
    } else {
        (screenWidthDp - 34f) / 7f - 4f
    }

    val monthHasBonusPayoutBanner = ShiftAllowanceHelper.isHolidayBonusPayoutMonth(context, ym)
    if (monthHasBonusPayoutBanner) {
        val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
        val pFgColor = UiStyleHelper.parseColorCached(pFg)
        val bonusBanner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(context, pBg, 10f, strokeHex = pBd)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val mName = NativeShiftsView.getMonthsFull(context)[ym.monthValue - 1]
                showAllowanceBottomSheet("$mName ${ym.year}", lastMonthAllowance)
            }
        }
        bonusBanner.addView(
            View(context).apply {
                background = UiStyleHelper.ovalBg(pFg)
            },
            LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
        )
        bonusBanner.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.month_bonus_banner_title)
                setTextColor(pFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        bonusBanner.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.month_bonus_banner_action)
                setTextColor(pFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        gridContainer.addView(
            bonusBanner,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        )
    }

    // Pehmeä viikonpäiväotsikkorivi ilman raskaita ristikon pystyviivoja
    val headerRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(0, dp(4), 0, dp(6))
    }
    val dayHeaders = arrayOf(DemoModeHelper.str(context, R.string.cal_wk_header)) + ShiftDomainUtils.getWeekdaysShort(context)
    for (i in dayHeaders.indices) {
        val isWeekendHeader = (i == 6 || i == 7)
        val tv = TextView(context).apply {
            text = dayHeaders[i]
            gravity = Gravity.CENTER
            setTextColor(
                when {
                    i == 0 -> textHintColor
                    isWeekendHeader -> weekendTextColor
                    else -> textMutedColor
                }
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (i == 0) 9.5f else 11.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val lp = if (i == 0) LayoutParams(dp(24), LayoutParams.WRAP_CONTENT) else LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        headerRow.addView(tv, lp)
    }
    gridContainer.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val headerDivider = View(context).apply { setBackgroundColor(dividerColor) }
    gridContainer.addView(headerDivider, LayoutParams(LayoutParams.MATCH_PARENT, 1))

    val firstOfMonth = ym.atDay(1)
    val lastOfMonth = ym.atEndOfMonth()
    val startMonday = firstOfMonth.with(DayOfWeek.MONDAY)
    val endSunday = lastOfMonth.with(DayOfWeek.SUNDAY)

    var weekStart = startMonday
    val weekFields = WeekFields.ISO

    val availableMonths = LinkedHashSet<String>().apply {
        if (currentMonthLoaded) add(ym.toString())
        addAll(adjacentLoadedMonths)
    }
    val isDemo = DemoModeHelper.isDemoEnabled(context)
    val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !isDemo
    val periodComparisonCache = HashMap<LocalDate, PeriodBalanceResult?>().apply {
        val preKey = buildPrecomputedBalancesKey(ym, currentMonthLoaded, adjacentLoadedMonths.size)
        if (precomputedBalancesKey == preKey) {
            putAll(precomputedPeriodBalances)
        }
    }
    fun getPeriodComparison(pStart: LocalDate, pEnd: LocalDate): PeriodBalanceResult? =
        periodComparisonCache.getOrPut(pStart) {
            if (isDemo) {
                DemoModeHelper.computeDemoPeriodBalance(context, pStart, pEnd, combinedMap)
            } else {
                PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = pStart,
                    periodEnd = pEnd,
                    combinedDayMap = combinedMap,
                    availableMonths = availableMonths,
                    requireBalanceEnabled = false
                )
            }
        }
    val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
    val openChangeIndicators = CalendarChangeTracker.getOpenChangeIndicators(context)

    // Kuukausikoosteen laskurit
    var shiftCount = 0
    var totalMinutes = 0
    var morningCount = 0
    var eveningCount = 0
    var nightCount = 0

    val dockedNow = LocalDate.now()
    val activeDockedStart = if (isTwoPaneLandscape) {
        selectedPeriodStart ?: resolvePeriodRange(
            if (YearMonth.from(dockedNow) == ym) dockedNow else ym.atDay(15),
            anchorMonday
        ).start
    } else {
        null
    }
    var dockedMatched: PeriodPanelData? = null
    var dockedCurrent: PeriodPanelData? = null
    var dockedBest: PeriodPanelData? = null
    var isFirstWeekRow = true
    var currentPeriodGroup: LinearLayout? = null

    while (!weekStart.isAfter(endSunday)) {
        val period = resolvePeriodRange(weekStart, anchorMonday)
        val periodStart = period.start
        val periodEnd = period.end
        val isPeriodStartRow = (weekStart == periodStart)
        val periodAccentHex = if (abs(period.index) % 2L == 0L) accentHex else accentAltHex
        val periodAccentColor = UiStyleHelper.parseColorCached(periodAccentHex)

        val periodComparison = getPeriodComparison(periodStart, periodEnd)
        val periodBalance = if (balanceEnabled) periodComparison else null

        // 3 viikon työvuorolistajakson otsikkopalkki
        if (showShiftPeriods && (isPeriodStartRow || weekStart == startMonday)) {
            val pStats = computePeriodStats(periodStart, periodEnd, combinedMap)
            val periodGroup = PeriodAccentGroup(
                context = context,
                accentRgb = periodAccentColor,
                alphaInt = if (isPeriodStartRow) 235 else 195
            )
            gridContainer.addView(
                periodGroup,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (isFirstWeekRow) dp(6) else dp(8)
                    bottomMargin = dp(2)
                }
            )
            currentPeriodGroup = periodGroup

            val pData = PeriodPanelData(periodStart, periodEnd, pStats, periodBalance)
            if (isTwoPaneLandscape) {
                if (activeDockedStart == periodStart) dockedMatched = pData
                if (!dockedNow.isBefore(periodStart) && !dockedNow.isAfter(periodEnd)) dockedCurrent = pData
                val curBest = dockedBest
                if (curBest == null || pStats.shiftCount > curBest.stats.shiftCount) dockedBest = pData
            }
            val isSelectedPeriod = isTwoPaneLandscape && isCenterWeekListActive && activeDockedStart == periodStart
            val periodBar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(
                    context = context,
                    fillHex = if (isPeriodStartRow || isSelectedPeriod) periodBarStartHex else periodBarMidHex,
                    radiusDp = 8f,
                    strokeHex = if (isSelectedPeriod) periodAccentHex else null
                )
                setPadding(dp(10), dp(6), dp(6), dp(5))
                setOnClickListener {
                    if (isTwoPaneLandscape && isCenterWeekListActive) {
                        selectedPeriodStart = periodStart
                        renderCalendarGridIfChanged(forceRender = true)
                    } else {
                        showPeriodSummaryDialog(periodStart, periodEnd, pStats, periodBalance, combinedMap)
                    }
                }
            }

            val periodContent = LinearLayout(context).apply {
                orientation = VERTICAL
            }

            val topLine = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val pNum = resolvePeriodNumbering(periodStart, anchorMonday)
            val shortRange = "${periodStart.format(NativeShiftsView.FMT_SHORT_DATE)}–${periodEnd.format(NativeShiftsView.FMT_SHORT_DATE)}"
            val listHeaderText = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, shortRange)
            val pTv = TextView(context).apply {
                text = listHeaderText
                setTextColor(if (isPeriodStartRow) periodAccentColor else textMutedColor)
                UiStyleHelper.applyCappedTextSize(this, 10.5f)
                setTypeface(typeface, if (isPeriodStartRow) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 1
                UiStyleHelper.applyTabularNums(this)
            }
            topLine.addView(pTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

            if (pStats.shiftCount > 0) {
                val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                val rightBox = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
                val hoursTv = TextView(context).apply {
                    text = "$pHours h"
                    setTextColor(if (isPeriodStartRow) textSoftColor else textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    UiStyleHelper.applyTabularNums(this)
                }
                rightBox.addView(hoursTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

                val hideFutureZeroBalance = periodBalance != null &&
                    periodStart.isAfter(today) &&
                    periodBalance.diffMinutes == 0 &&
                    periodBalance.creditedSickDays == 0
                if (periodBalance != null && !hideFutureZeroBalance) {
                    val signedStr = PeriodBalanceManager.formatSignedHours(context, periodBalance.diffMinutes)
                    val (pillBg, pillBd, pillFgColor) = when {
                        periodBalance.diffMinutes > 0 -> {
                            val (b, bd, _) = UiStyleHelper.positiveColors(context)
                            Triple(b, bd, positiveTextColor)
                        }
                        periodBalance.diffMinutes < 0 -> {
                            val (b, bd, _) = UiStyleHelper.negativeColors(context)
                            Triple(b, bd, negativeTextColor)
                        }
                        else -> Triple(cardAltHex, UiStyleHelper.hairlineHex(context), textMutedColor)
                    }
                    val balPill = TextView(context).apply {
                        text = signedStr
                        setTextColor(pillFgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                        setPadding(dp(6), dp(1), dp(6), dp(1))
                        UiStyleHelper.applyTabularNums(this)
                    }
                    rightBox.addView(
                        balPill,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(5)
                        }
                    )
                    if (periodBalance.creditedSickDays > 0) {
                        val (sBg, sBd, sFg) = UiStyleHelper.negativeColors(context)
                        val slPill = TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.grid_sick_badge_short)
                            setTextColor(UiStyleHelper.parseColorCached(sFg))
                            UiStyleHelper.applyCappedTextSize(this, 9f)
                            setTypeface(typeface, Typeface.BOLD)
                            maxLines = 1
                            background = UiStyleHelper.hairlineBg(context, sBg, 99f, sBd)
                            setPadding(dp(5), dp(1), dp(5), dp(1))
                        }
                        rightBox.addView(
                            slPill,
                            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                                marginStart = dp(4)
                            }
                        )
                    }
                }
                topLine.addView(
                    rightBox,
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                )
            } else {
                val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                if (periodDeadline != null && !today.isAfter(periodDeadline.deadlineDate)) {
                    val dlShort = periodDeadline.deadlineDate.format(NativeShiftsView.FMT_SHORT_DATE)
                    val dlLabel = DemoModeHelper.str(context, R.string.req_deadline_by_short, dlShort)
                    val dlColor = if (UiStyleHelper.isUrgentDeadline(periodDeadline.deadlineDate, today)) {
                        UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context))
                    } else {
                        periodAccentColor
                    }
                    val dlTv = TextView(context).apply {
                        text = dlLabel
                        gravity = Gravity.END
                        setTextColor(dlColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        dlTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
            }
            periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val workPctMismatch = if (pStats.shiftCount > 0) {
                ShiftAllowanceHelper.detectPeriodWorkPercentMismatch(
                    context = context,
                    periodStart = periodStart,
                    periodEnd = periodEnd,
                    totalWorkedMinutes = pStats.totalMinutes,
                    dayMap = combinedMap,
                    periodBalance = periodBalance,
                    availableMonths = availableMonths
                )
            } else {
                null
            }
            if (workPctMismatch != null) {
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                val wFgColor = UiStyleHelper.parseColorCached(wFg)
                val mismatchRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, wBg, 7f, strokeHex = wBd)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val fullRangeStr = "${periodStart.format(NativeShiftsView.FMT_DATE_SINGLE)} – ${periodEnd.format(NativeShiftsView.FMT_DATE_SINGLE)}"
                        val fullTitle = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, fullRangeStr)
                        ShiftSummaryCardsHelper.showPeriodWorkPercentDialog(
                            context = context,
                            periodLabel = fullTitle,
                            periodStart = periodStart,
                            suggestedPercent = workPctMismatch.suggestedPercent
                        ) {
                            renderCalendarGridIfChanged(forceRender = true)
                        }
                    }
                }
                mismatchRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            R.string.period_work_pct_grid_hint,
                            workPctMismatch.suggestedPercent,
                            workPctMismatch.configuredPercent
                        )
                        setTextColor(wFgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                )
                mismatchRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.period_work_pct_change_btn)
                        setTextColor(wFgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                    }
                )
                periodContent.addView(
                    mismatchRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                )
            }

            periodBar.addView(periodContent, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val periodArrow = ImageView(context).apply {
                setImageDrawable(
                    UiStyleHelper.tintedIconDrawable(
                        context,
                        R.drawable.ic_chevron_small,
                        textMutedHex
                    )
                )
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            periodBar.addView(
                periodArrow,
                LayoutParams(dp(14), dp(14)).apply {
                    marginStart = dp(4)
                }
            )

            periodGroup.addView(
                periodBar,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(3)
                }
            )
        } else if (!isFirstWeekRow) {
            val weekDivider = View(context).apply { setBackgroundColor(dividerColor) }
            val dividerTarget = currentPeriodGroup ?: gridContainer
            dividerTarget.addView(
                weekDivider,
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    if (currentPeriodGroup != null) marginStart = dp(4)
                }
            )
        }
        isFirstWeekRow = false

        // Kerää viikon säännölliset (ei-hyvitetyt) poissaolot ja yhdistä peräkkäiset päivät yhtenäisiksi palkeiksi
        val weekDates = Array(7) { off -> weekStart.plusDays(off.toLong()) }
        val weekDayData = Array(7) { off -> combinedMap[weekDates[off]] }
        val weekDayChanges = Array(7) { off -> periodComparison?.dayDetails?.get(weekDates[off]) }
        val weekDayBalances = Array(7) { off -> periodBalance?.dayDetails?.get(weekDates[off]) }
        fun normAbsenceKeyTitle(raw: String): String = ShiftDomainUtils.stripAnyAbsenceTimePrefix(raw)
            .replace(NativeShiftsView.MULTI_SPACE_REGEX, " ")
            .trim()
            .lowercase()

        fun isPerDayOnlyAbsence(absItem: CalendarDisplayAbsence, dayHasShifts: Boolean): Boolean =
            ShiftDomainUtils.parseAbsenceTimeRange(absItem.title) != null ||
                dayHasShifts ||
                ShiftDomainUtils.isPartialAbsence(absItem.title)

        val weekRegularKeysByDay = Array(7) { off ->
            val dd = weekDayData[off]
            val db = weekDayBalances[off]
            val map = LinkedHashMap<String, Pair<String, String>>()
            dd?.absences?.forEach { absItem ->
                val isCredited = absItem.kind == "sick" &&
                    db?.isCreditedSick == true &&
                    db.plannedStartText.isNotEmpty() &&
                    dd.shifts.isEmpty()
                if (!isCredited && !isPerDayOnlyAbsence(absItem, dd.shifts.isNotEmpty())) {
                    val k = "${absItem.kind}|${normAbsenceKeyTitle(absItem.title)}"
                    if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind
                }
            }
            map
        }
        val weekSpans = mutableListOf<WeekAbsenceSpan>()
        val spannedKeysByDay = Array(7) { HashSet<String>() }
        val seenRunKeys = HashSet<String>()
        val laneOccupancy = mutableListOf<BooleanArray>()

        for (startOff in 0..6) {
            for ((key, pair) in weekRegularKeysByDay[startOff]) {
                val runTag = "$startOff|$key"
                if (runTag in seenRunKeys) continue
                var endOff = startOff
                while (endOff + 1 <= 6 &&
                    weekRegularKeysByDay[endOff + 1].containsKey(key)
                ) {
                    endOff++
                    seenRunKeys.add("$endOff|$key")
                }
                val (spanTitle, spanKind) = pair
                val targetNorm = normAbsenceKeyTitle(spanTitle)
                val prevWeekDay = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)] else null
                val nextWeekDay = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)] else null
                val prevWeekAbs = prevWeekDay?.absences.orEmpty()
                val nextWeekAbs = nextWeekDay?.absences.orEmpty()
                val contLeft = startOff == 0 && prevWeekAbs.any {
                    !isPerDayOnlyAbsence(it, prevWeekDay?.shifts?.isNotEmpty() == true) &&
                        it.kind == spanKind && normAbsenceKeyTitle(it.title) == targetNorm
                }
                val contRight = endOff == 6 && nextWeekAbs.any {
                    !isPerDayOnlyAbsence(it, nextWeekDay?.shifts?.isNotEmpty() == true) &&
                        it.kind == spanKind && normAbsenceKeyTitle(it.title) == targetNorm
                }
                if (endOff > startOff || contLeft || contRight) {
                    var chosenLane = -1
                    for (l in laneOccupancy.indices) {
                        if ((startOff..endOff).none { laneOccupancy[l][it] }) {
                            chosenLane = l
                            break
                        }
                    }
                    if (chosenLane == -1) {
                        chosenLane = laneOccupancy.size
                        laneOccupancy.add(BooleanArray(7))
                    }
                    var anyInMonth = false
                    for (dOff in startOff..endOff) {
                        laneOccupancy[chosenLane][dOff] = true
                        spannedKeysByDay[dOff].add(key)
                        val d = weekDates[dOff]
                        if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true
                    }
                    weekSpans.add(
                        WeekAbsenceSpan(
                            key = key,
                            title = spanTitle,
                            kind = spanKind,
                            startOffset = startOff,
                            endOffset = endOff,
                            continuesLeft = contLeft,
                            continuesRight = contRight,
                            lane = chosenLane,
                            hasCurrentMonthDay = anyInMonth
                        )
                    )
                }
            }
        }
        val weekNightSpans = mutableListOf<WeekOvernightSpan>()
        val hasPeriodPlan = periodComparison != null
        val prevSunDate = weekDates[0].minusDays(1)
        val prevSunData = combinedMap[prevSunDate]
        val prevSunPeriod = resolvePeriodRange(prevSunDate, anchorMonday)
        val prevSunComparison = if (prevSunPeriod.start == periodStart) {
            periodComparison
        } else {
            getPeriodComparison(prevSunPeriod.start, prevSunPeriod.end)
        }
        val prevSunHasPlan = prevSunComparison != null
        val prevSunChange = prevSunComparison?.dayDetails?.get(prevSunDate)
        ShiftDomainUtils.bundleConsecutiveDisplayShifts(prevSunData?.shifts.orEmpty()).forEach { bundledPrev ->
            val prevSh = bundledPrev.primary
            if (ShiftDomainUtils.isOvernightShift(prevSh)) {
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isAddedFromPlan = prevSunChange?.changeKind == DayShiftChangeKind.ADDED ||
                    (!prevSunHasPlan && prevSunDate in openChangeIndicators.addedDates)
                val isModifiedShift = prevSunChange?.changeKind == DayShiftChangeKind.CHANGED ||
                    (!prevSunHasPlan && prevSunDate in openChangeIndicators.modifiedDates)
                val monInMonth = (weekDates[0].monthValue == ym.monthValue && weekDates[0].year == ym.year)
                val monAlpha = when {
                    !monInMonth -> 0.42f
                    weekDates[0].isBefore(today) -> 0.64f
                    else -> 1f
                }
                weekNightSpans.add(
                    WeekOvernightSpan(
                        startOffset = 0,
                        endOffset = 0,
                        startsAtMidpoint = false,
                        endsAtMidpoint = true,
                        label = "→\n${prevSh.endText}",
                        bgRgb = bgRgb,
                        fgColor = fgColor,
                        isAdded = isAddedFromPlan,
                        isModified = isModifiedShift,
                        isBundled = bundledPrev.isBundled,
                        alphaFactor = monAlpha
                    )
                )
            }
        }
        for (off in 0..6) {
            val d = weekDates[off]
            val dd = weekDayData[off]
            val dc = weekDayChanges[off]
            val curInMonth = (d.monthValue == ym.monthValue && d.year == ym.year)
            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dd?.shifts.orEmpty()).forEach { bundledSh ->
                val sh = bundledSh.primary
                if (ShiftDomainUtils.isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isAddedFromPlan = dc?.changeKind == DayShiftChangeKind.ADDED ||
                        (!hasPeriodPlan && d in openChangeIndicators.addedDates)
                    val isModifiedShift = dc?.changeKind == DayShiftChangeKind.CHANGED ||
                        (!hasPeriodPlan && d in openChangeIndicators.modifiedDates)
                    if (off < 6) {
                        val nextD = weekDates[off + 1]
                        val nextInMonth = (nextD.monthValue == ym.monthValue && nextD.year == ym.year)
                        val spanAlpha = when {
                            !(curInMonth || nextInMonth) -> 0.42f
                            nextD.isBefore(today) -> 0.64f
                            else -> 1f
                        }
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = off,
                                endOffset = off + 1,
                                startsAtMidpoint = true,
                                endsAtMidpoint = true,
                                label = "${sh.startText}\n${sh.endText}",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isAdded = isAddedFromPlan,
                                isModified = isModifiedShift,
                                isBundled = bundledSh.isBundled,
                                alphaFactor = spanAlpha
                            )
                        )
                    } else {
                        val spanAlpha = when {
                            !curInMonth -> 0.42f
                            d.isBefore(today) -> 0.64f
                            else -> 1f
                        }
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = 6,
                                endOffset = 6,
                                startsAtMidpoint = true,
                                endsAtMidpoint = false,
                                label = "${sh.startText}\n→",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isAdded = isAddedFromPlan,
                                isModified = isModifiedShift,
                                isBundled = bundledSh.isBundled,
                                alphaFactor = spanAlpha
                            )
                        )
                    }
                }
            }
        }

        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            minimumHeight = dp(if (isTwoPaneLandscape) 54 else 74)
            setPadding(0, dp(2), 0, dp(2))
        }

        // Viikkonumero (yhtenäinen jaksoraita piirretään PeriodAccentGroupin reunaan)
        val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
        val wkTv = TextView(context).apply {
            text = weekNum.toString()
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setTextColor(textMutedColor)
            UiStyleHelper.applyCappedTextSize(this, 9.5f)
            setPadding(dp(5), dp(5), dp(2), dp(4))
            UiStyleHelper.applyTabularNums(this)
        }
        row.addView(wkTv, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))

        val dayCells = arrayOfNulls<LinearLayout>(7)
        val dayClickActions = arrayOfNulls<() -> Unit>(7)
        val spanStartPlaceholders = HashMap<WeekAbsenceSpan, View>()
        val nightPlaceholders = arrayOfNulls<View>(7)

        for (offset in 0..6) {
            val date = weekDates[offset]
            val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
            val isToday = (date == today)
            val isPast = date.isBefore(today)
            val focusHl = activeFocusHighlight
            val isFocusHighlighted = focusHl?.contains(date) == true
            val contentAlpha = when {
                isFocusHighlighted -> if (!isCurrentMonth) 0.88f else 1f
                !isCurrentMonth -> 0.42f
                isPast -> 0.64f
                else -> 1f
            }
            val isWeekend = (offset == 5 || offset == 6)
            val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(context, date) else null
            val dayData = weekDayData[offset]
            val dayChange = weekDayChanges[offset]
            val dayBalance = weekDayBalances[offset]
            val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

            if (isCurrentMonth && dayData != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData.shifts)) {
                    shiftCount++
                    for (part in bundled.parts) {
                        totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                }
            }

            val cellBgColor = when {
                !isCurrentMonth -> otherMonthCellHex
                isToday -> todayCellHex
                holidayName != null -> holidayCellHex
                isWeekend -> weekendCellHex
                else -> cardHex
            }

            val clickAction: () -> Unit = {
                if (isTwoPaneLandscape && !isCenterWeekListActive) {
                    showWeekInLandscapePane(date, scrollToDate = date)
                } else {
                    showSurroundingDaysListSheet(date)
                }
            }
            dayClickActions[offset] = clickAction

            val cellHasOtherLoc = highlightOther && dayData?.shifts?.any { isOtherLocationShift(it, homeUnit) } == true
            val topAccentAlpha = when {
                isFocusHighlighted -> 1f
                !isCurrentMonth -> 0.44f
                isPast -> 0.74f
                else -> 1f
            }
            val cellTopPad = when {
                (isToday || isFocusHighlighted) && cellHasOtherLoc -> dp(6)
                cellHasOtherLoc -> dp(5)
                else -> dp(3)
            }
            val cell = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.softCalendarCellBg(
                    context = context,
                    fillHex = cellBgColor,
                    topAccentHex = if (cellHasOtherLoc) UiStyleHelper.otherLocationBarHex(context) else null,
                    topAccentAlpha = topAccentAlpha,
                    strokeHex = when {
                        isFocusHighlighted -> focusHl?.accentHex
                        isToday -> accentHex
                        else -> null
                    },
                    strokeDp = if (isFocusHighlighted) 1.8f else 1.5f,
                    fillTintHex = if (isFocusHighlighted) focusHl?.accentHex else null
                )
                setPadding(dp(2), cellTopPad, dp(2), dp(3))
                minimumHeight = dp(if (isTwoPaneLandscape) 52 else 72)
                setOnClickListener { clickAction() }
                setOnLongClickListener { v ->
                    UiStyleHelper.performTickHaptic(v)
                    showDayQuickActionsDialog(date)
                    true
                }
            }
            dayCells[offset] = cell

            // 0. Päivänumero (tänään kirkas korostusympyrä) + varoitusikoni + kommenttipallukka
            val topRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(3))
            }

            val numWrap = FrameLayout(context)
            val numTv = TextView(context).apply {
                text = date.dayOfMonth.toString()
                gravity = Gravity.CENTER
                includeFontPadding = false
                UiStyleHelper.applyTabularNums(this)
                if (isToday) {
                    setTextColor(todayCircleTextColor)
                    UiStyleHelper.applyCappedTextSize(this, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.ovalBg(accentColor)
                } else {
                    setTextColor(
                        when {
                            !isCurrentMonth && holidayName != null -> otherMonthHolidayTextColor
                            !isCurrentMonth && isWeekend -> otherMonthWeekendTextColor
                            !isCurrentMonth -> otherMonthTextColor
                            holidayName != null -> holidayTextColor
                            isWeekend -> weekendTextColor
                            else -> textSoftColor
                        }
                    )
                    UiStyleHelper.applyCappedTextSize(this, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(2), 0, 0, 0)
                    if (isCurrentMonth && isPast) alpha = 0.68f
                }
            }
            val numReserveDp = if (isToday) 22f else if (date.dayOfMonth >= 10) 18f else 13f
            numWrap.minimumWidth = dp(if (isToday) 21 else if (date.dayOfMonth >= 10) 17 else 12)
            if (isToday) {
                numWrap.addView(numTv, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
            } else {
                numWrap.addView(numTv, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
            }
            topRow.addView(numWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val hasWorkForMedal = dayData?.shifts?.isNotEmpty() == true ||
                combinedMap[date.minusDays(1)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
            val dayMedal = if (showHolidays && hasWorkForMedal) {
                HolidayMedalHelper.getCachedMedalForDate(context, date, hasWorkShift = true)
            } else {
                null
            }
            val rareDay = if (!isToday) CareerEasterEggHelper.detectRareDay(context, date) else null

            // Prioriteetti tilan loppuessa: 1) lyhyt lepoväli, 2) tilipäivä, 3) pyhämitali, 4) harvinainen päivä
            var remBadgeDp = (approxCellInnerDp - numReserveDp).coerceAtLeast(0f)
            var badgesPlanned = 0
            val showWarnBadge = shortRestMins != null
            if (showWarnBadge) {
                remBadgeDp -= 13f
                badgesPlanned++
            }
            val showPaydayBadge = date in paydayDatesInGrid
            val tightPrimaryPair = showWarnBadge && showPaydayBadge && remBadgeDp < 15f
            if (showPaydayBadge) {
                remBadgeDp -= if (tightPrimaryPair) 13f else 15f
                badgesPlanned++
            }
            val showMedalBadge = dayMedal != null && badgesPlanned < 2 && remBadgeDp >= 15f
            if (showMedalBadge) {
                remBadgeDp -= 15f
                badgesPlanned++
            }
            val showRareBadge = rareDay != null && badgesPlanned < 2 && remBadgeDp >= 14f
            val badgeGapPx = dp(if (tightPrimaryPair) 1 else 2)

            if (showPaydayBadge) {
                val paydaySizePx = dp(if (tightPrimaryPair) 12 else 13)
                val paydayBadge = TextView(context).apply {
                    text = "€"
                    setTextColor(paydayFgColor)
                    UiStyleHelper.applyCappedTextSize(this, if (tightPrimaryPair) 8.5f else 9f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    background = UiStyleHelper.hairlineBg(context, paydayBgHex, 99f, paydayBdHex)
                    alpha = if (isCurrentMonth) contentAlpha else (contentAlpha * 0.72f)
                }
                topRow.addView(
                    paydayBadge,
                    LayoutParams(paydaySizePx, paydaySizePx).apply {
                        marginEnd = badgeGapPx
                    }
                )
            }

            if (showMedalBadge && dayMedal != null) {
                topRow.addView(
                    HolidayMedalHelper.createGridMedalBadge(context, dayMedal, contentAlpha),
                    LayoutParams(dp(13), dp(13)).apply {
                        marginEnd = badgeGapPx
                    }
                )
            }

            if (showRareBadge && rareDay != null) {
                val rareTv = TextView(context).apply {
                    text = rareDay.glyph
                    setTextColor(accentColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    alpha = contentAlpha
                }
                topRow.addView(
                    rareTv,
                    LayoutParams(dp(12), dp(12)).apply {
                        marginEnd = badgeGapPx
                    }
                )
            }

            if (showWarnBadge) {
                val warnIv = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, warningIconHex))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    alpha = contentAlpha
                }
                topRow.addView(
                    warnIv,
                    LayoutParams(dp(11), dp(11)).apply {
                        marginEnd = badgeGapPx
                    }
                )
            }


            cell.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
            if (weekNightSpans.any { offset in it.startOffset..it.endOffset }) {
                val nightPlaceholder = TextView(context).apply {
                    text = "21:00\n7:00"
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    includeFontPadding = false
                    setLineSpacing(dp(1).toFloat(), 1f)
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    visibility = View.INVISIBLE
                }
                cell.addView(
                    nightPlaceholder,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(2)
                    }
                )
                nightPlaceholders[offset] = nightPlaceholder
            }

            val dayTimeItems = ArrayList<Triple<Int, Int, Any>>()
            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData?.shifts.orEmpty())
                .filter { !ShiftDomainUtils.isOvernightShift(it.primary) }
                .forEach { bundled ->
                    dayTimeItems.add(Triple(bundled.primary.startMinutes, 0, bundled))
                }
            dayData?.absences?.forEach { absItem ->
                val isCredited = absItem.kind == "sick" &&
                    dayBalance?.isCreditedSick == true &&
                    dayBalance.plannedStartText.isNotEmpty() &&
                    dayData.shifts.isEmpty()
                val parsedAbsTime = if (!isCredited) ShiftDomainUtils.parseAbsenceTimeRange(absItem.title) else null
                if (parsedAbsTime != null) {
                    dayTimeItems.add(Triple(parsedAbsTime.startMinutes, 1, absItem to parsedAbsTime))
                }
            }
            dayTimeItems.sortWith(compareBy<Triple<Int, Int, Any>> { it.first }.thenBy { it.second })

            dayTimeItems.forEach { (_, itemType, payload) ->
                if (itemType == 0) {
                    val bundled = payload as ShiftDomainUtils.BundledDisplayShift
                    val shift = bundled.primary
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isAddedFromPlan = dayChange?.changeKind == DayShiftChangeKind.ADDED ||
                        (!hasPeriodPlan && date in openChangeIndicators.addedDates)
                    val isModifiedShift = dayChange?.changeKind == DayShiftChangeKind.CHANGED ||
                        (!hasPeriodPlan && date in openChangeIndicators.modifiedDates)
                    val label = "${shift.startText}\n${shift.endText}"
                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                    val badge = TextView(context).apply {
                        text = label
                        setTextColor(fgColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = UiStyleHelper.decorateShiftBadgeDrawable(
                            context = context,
                            baseDrawable = baseBadgeBg,
                            isAdded = isAddedFromPlan,
                            isModified = isModifiedShift,
                            isBundled = bundled.isBundled,
                            shiftRgb = bgRgb
                        )
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                } else {
                    @Suppress("UNCHECKED_CAST")
                    val timedPair = payload as Pair<CalendarDisplayAbsence, ShiftDomainUtils.ParsedAbsenceTime>
                    val (absItem, parsedTime) = timedPair
                    val isSickStyled = ShiftDomainUtils.isSickStyledAbsence(absItem.kind, absItem.title)
                    val isLightCell = UiStyleHelper.isLight(context)
                    val (boxBgDrawable, mainCol, subCol) = when {
                        absItem.kind == "vacation" -> Triple(
                            UiStyleHelper.hairlineBg(context, UiStyleHelper.vacationBadgeBgHex(context), 6f, strokeHex = null),
                            Color.WHITE,
                            Color.WHITE
                        )
                        isSickStyled -> {
                            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                            if (isLightCell) {
                                val fgC = UiStyleHelper.parseColorCached(negFg)
                                Triple(UiStyleHelper.hairlineBg(context, negBg, 6f, negBd), fgC, fgC)
                            } else {
                                Triple(
                                    UiStyleHelper.hairlineBg(context, UiStyleHelper.sickPlannedCellBgHex(context), 6f, UiStyleHelper.sickPlannedCellBorderHex(context)),
                                    Color.WHITE,
                                    sickSubTextColor
                                )
                            }
                        }
                        else -> Triple(
                            UiStyleHelper.hairlineBg(context, UiStyleHelper.otherAbsenceBadgeBgHex(context), 6f, strokeHex = null),
                            otherAbsFgColor,
                            otherAbsFgColor
                        )
                    }
                    val subLabel = ShiftDomainUtils.compactAbsenceCellLabel(context, absItem.title, hasTimeRange = true)
                    val timedAbsBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        background = boxBgDrawable
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    timedAbsBox.addView(
                        TextView(context).apply {
                            text = "${parsedTime.startText}\n${parsedTime.endText}"
                            setTextColor(mainCol)
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            maxLines = 2
                            includeFontPadding = false
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    if (subLabel.isNotEmpty()) {
                        timedAbsBox.addView(
                            TextView(context).apply {
                                text = subLabel
                                setTextColor(subCol)
                                UiStyleHelper.applyCappedTextSize(this, 8f)
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                includeFontPadding = false
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                    }
                    cell.addView(
                        timedAbsBox,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }
            }

            // 1b. ALKUPERÄISESTÄ LISTASTA POISTUNUT / SIIRTYNYT VUORO (haalea yliviivattu alkuperäinen aika)
            val removedTimes = when {
                dayChange?.changeKind == DayShiftChangeKind.REMOVED && dayChange.plannedStartText.isNotEmpty() ->
                    dayChange.plannedStartText to dayChange.plannedEndText
                !hasPeriodPlan -> openChangeIndicators.removedByDate[date]
                else -> null
            }
            if (dayData?.shifts.isNullOrEmpty() &&
                dayData?.absences.isNullOrEmpty() &&
                removedTimes != null &&
                removedTimes.first.isNotEmpty()
            ) {
                val removedBadge = TextView(context).apply {
                    text = "${removedTimes.first}\n${removedTimes.second}"
                    setTextColor(textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 9.5f)
                    setTypeface(typeface, Typeface.NORMAL)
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

            // 2. POISSAOLOT (hyvitetty sairausloma / tilavaraukset yhtenäisille lomapalkeille / yksittäispäivät)
            dayData?.absences?.forEach { absItem ->
                if (absItem.kind == "sick" &&
                    dayBalance?.isCreditedSick == true &&
                    dayBalance.plannedStartText.isNotEmpty() &&
                    dayData.shifts.isEmpty()
                ) {
                    val isLightSick = UiStyleHelper.isLight(context)
                    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                    val sickMainColor = if (isLightSick) UiStyleHelper.parseColorCached(negFg) else Color.WHITE
                    val sickLabelColor = if (isLightSick) sickMainColor else sickSubTextColor
                    val sickBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        background = if (isLightSick) {
                            UiStyleHelper.hairlineBg(context, negBg, 6f, negBd)
                        } else {
                            UiStyleHelper.hairlineBg(context, UiStyleHelper.sickPlannedCellBgHex(context), 6f, UiStyleHelper.sickPlannedCellBorderHex(context))
                        }
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    sickBox.addView(
                        TextView(context).apply {
                            text = "${dayBalance.plannedStartText}\n${dayBalance.plannedEndText}"
                            setTextColor(sickMainColor)
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            maxLines = 2
                            includeFontPadding = false
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    sickBox.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.ui_12b7fd53)
                            setTextColor(sickLabelColor)
                            UiStyleHelper.applyCappedTextSize(this, 8f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            maxLines = 1
                            includeFontPadding = false
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    cell.addView(
                        sickBox,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }
            }

            val maxLaneForDay = weekSpans
                .filter { offset in it.startOffset..it.endOffset }
                .maxOfOrNull { it.lane } ?: -1
            if (maxLaneForDay >= 0) {
                for (laneIdx in 0..maxLaneForDay) {
                    val placeholder = TextView(context).apply {
                        text = "A"
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(0, dp(2), 0, dp(2))
                        visibility = View.INVISIBLE
                    }
                    cell.addView(
                        placeholder,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                    val startingSpan = weekSpans.firstOrNull { it.lane == laneIdx && it.startOffset == offset }
                    if (startingSpan != null) {
                        spanStartPlaceholders[startingSpan] = placeholder
                    }
                }
            }

            val prevDate = date.minusDays(1)
            val nextDate = date.plusDays(1)
            val prevAbsences = combinedMap[prevDate]?.absences.orEmpty()
            val nextAbsences = combinedMap[nextDate]?.absences.orEmpty()

            dayData?.absences?.forEach { absItem ->
                val isCredited = absItem.kind == "sick" &&
                    dayBalance?.isCreditedSick == true &&
                    dayBalance.plannedStartText.isNotEmpty() &&
                    dayData.shifts.isEmpty()
                val hasTimeRange = ShiftDomainUtils.parseAbsenceTimeRange(absItem.title) != null
                val itemNormTitle = normAbsenceKeyTitle(absItem.title)
                val itemKey = "${absItem.kind}|$itemNormTitle"
                if (!isCredited && !hasTimeRange && itemKey !in spannedKeysByDay[offset]) {
                    val perDayOnly = isPerDayOnlyAbsence(absItem, dayData.shifts.isNotEmpty())
                    val connectedLeft = !perDayOnly && prevAbsences.any {
                        !isPerDayOnlyAbsence(it, combinedMap[prevDate]?.shifts?.isNotEmpty() == true) &&
                            normAbsenceKeyTitle(it.title) == itemNormTitle
                    }
                    val connectedRight = !perDayOnly && nextAbsences.any {
                        !isPerDayOnlyAbsence(it, combinedMap[nextDate]?.shifts?.isNotEmpty() == true) &&
                            normAbsenceKeyTitle(it.title) == itemNormTitle
                    }
                    val (bgColor, fgColor) = when {
                        absItem.kind == "vacation" -> vacBgColor to Color.WHITE
                        ShiftDomainUtils.isSickStyledAbsence(absItem.kind, absItem.title) -> sickBgColor to Color.WHITE
                        else -> otherAbsBgColor to otherAbsFgColor
                    }
                    val compactTitle = ShiftDomainUtils.compactAbsenceCellLabel(context, absItem.title, hasTimeRange = false, isSpan = false)
                    val r = dp(5).toFloat()
                    val rL = if (connectedLeft) 0f else r
                    val rR = if (connectedRight) 0f else r
                    val badge = TextView(context).apply {
                        text = if (connectedLeft && offset > 0) " " else compactTitle
                        setTextColor(fgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            setColor(bgColor)
                            cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                        }
                        setPadding(if (connectedLeft && offset > 0) 0 else dp(3), dp(2), if (connectedRight && offset < 6) 0 else dp(3), dp(2))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }
            }


            // 3. ARKIPYHÄ MAHDOLLISEN TYÖVUORON ALLA
            if (holidayName != null) {
                val holTv = TextView(context).apply {
                    text = holidayName
                    setTextColor(holidaySubTextColor)
                    UiStyleHelper.applyCappedTextSize(this, 8.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setPadding(dp(2), dp(1), dp(1), dp(1))
                    alpha = contentAlpha
                }
                cell.addView(
                    holTv,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(2)
                    }
                )
            }

            // 4. ALARIVIN MERKIT: toiveet (✦), yhdistetty kommentti/muistiinpanopiste sekä kertakorvauspiste
            val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(
                date = date,
                displayRequests = dayData?.requests.orEmpty(),
                cachedRequests = cachedUserRequests
            )
            val hasNoteOrComment = dayData?.hasCommentCircle == true || DayNotesManager.hasNote(context, date)
            val hasComp = DayNotesManager.hasCompensation(context, date)
            if (mergedReqBadges.isNotEmpty() || hasNoteOrComment || hasComp) {
                val markerRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(1), dp(2), dp(1))
                }
                val posColors = UiStyleHelper.positiveColors(context)
                val warnColors = UiStyleHelper.warningColors(context)
                val negColors = UiStyleHelper.negativeColors(context)
                val infoColors = UiStyleHelper.infoColors(context)
                mergedReqBadges.forEach { (_, matchedReq) ->
                    val (_, _, markerFgHex) = when {
                        matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)
                        matchedReq.statusCode == 50 -> posColors
                        matchedReq.statusCode == 40 -> warnColors
                        matchedReq.statusCode == 80 -> negColors
                        else -> infoColors
                    }
                    val starTv = TextView(context).apply {
                        text = "✦"
                        setTextColor(UiStyleHelper.parseColorCached(markerFgHex))
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(0, 0, dp(2), 0)
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        starTv,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                if (hasNoteOrComment) {
                    val dot = View(context).apply {
                        background = UiStyleHelper.ovalBg(commentDotColor)
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        dot,
                        LayoutParams(dp(5), dp(5)).apply {
                            marginEnd = dp(3)
                        }
                    )
                }
                if (hasComp) {
                    val compDot = View(context).apply {
                        background = UiStyleHelper.ovalBg(compDotColor)
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        compDot,
                        LayoutParams(dp(5), dp(5)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }
                cell.addView(
                    markerRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
            }
            row.addView(
                cell,
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(1)
                    marginEnd = dp(1)
                }
            )
        }

        val weekTarget = currentPeriodGroup ?: gridContainer
        if (weekSpans.isEmpty() && weekNightSpans.isEmpty()) {
            weekTarget.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            val weekFrame = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
            }
            weekFrame.addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val spanBindings = mutableListOf<Triple<WeekAbsenceSpan, TextView, View>>()
            for (span in weekSpans) {
                val placeholder = spanStartPlaceholders[span] ?: continue
                val (bgColor, fgColor) = when {
                    span.kind == "vacation" -> vacBgColor to Color.WHITE
                    ShiftDomainUtils.isSickStyledAbsence(span.kind, span.title) -> sickBgColor to Color.WHITE
                    else -> otherAbsBgColor to otherAbsFgColor
                }
                val r = dp(5).toFloat()
                val rL = if (span.continuesLeft) 0f else r
                val rR = if (span.continuesRight) 0f else r
                var lastTapX = -1f
                val spanTv = TextView(context).apply {
                    text = ShiftDomainUtils.compactAbsenceCellLabel(context, span.title, hasTimeRange = false, isSpan = true)
                    setTextColor(fgColor)
                    UiStyleHelper.applyCappedTextSize(this, 9.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(bgColor)
                        cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                    }
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    alpha = if (span.hasCurrentMonthDay) 1f else 0.45f
                    visibility = View.INVISIBLE
                    setOnTouchListener { _, ev ->
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> lastTapX = ev.x
                            MotionEvent.ACTION_CANCEL -> lastTapX = -1f
                        }
                        false
                    }
                    setOnClickListener { v ->
                        val spanDays = (span.endOffset - span.startOffset + 1).coerceAtLeast(1)
                        val frac = if (v.width > 0 && lastTapX >= 0f) (lastTapX / v.width.toFloat()).coerceIn(0f, 0.9999f) else 0f
                        val tappedOffset = (span.startOffset + (frac * spanDays).toInt()).coerceIn(span.startOffset, span.endOffset)
                        dayClickActions[tappedOffset]?.invoke()
                    }
                    setOnLongClickListener { v ->
                        val spanDays = (span.endOffset - span.startOffset + 1).coerceAtLeast(1)
                        val frac = if (v.width > 0 && lastTapX >= 0f) (lastTapX / v.width.toFloat()).coerceIn(0f, 0.9999f) else 0f
                        val tappedOffset = (span.startOffset + (frac * spanDays).toInt()).coerceIn(span.startOffset, span.endOffset)
                        UiStyleHelper.performTickHaptic(v)
                        showDayQuickActionsDialog(weekDates[tappedOffset])
                        true
                    }
                }
                weekFrame.addView(
                    spanTv,
                    FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                )
                spanBindings.add(Triple(span, spanTv, placeholder))
            }

            val nightSpanBindings = mutableListOf<Pair<WeekOvernightSpan, TextView>>()
            for (nSpan in weekNightSpans) {
                val r = dp(6).toFloat()
                val rL = if (nSpan.startsAtMidpoint) r else 0f
                val rR = if (nSpan.endsAtMidpoint) r else 0f
                val baseBg = if (nSpan.startsAtMidpoint && nSpan.endsAtMidpoint) {
                    UiStyleHelper.shiftBadgeDrawable(context, nSpan.bgRgb, 6f)
                } else {
                    buildSplitOvernightDrawable(context, nSpan.bgRgb, rL, rR)
                }
                val isHalfSegment = (nSpan.startOffset == nSpan.endOffset)
                var lastNightTapX = -1f
                val nightTv = TextView(context).apply {
                    text = nSpan.label
                    setTextColor(nSpan.fgColor)
                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 7.5f else 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    if (isHalfSegment) letterSpacing = -0.04f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(1).toFloat(), 1f)
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = UiStyleHelper.decorateShiftBadgeDrawable(
                        context = context,
                        baseDrawable = baseBg,
                        isAdded = nSpan.isAdded,
                        isModified = nSpan.isModified,
                        isBundled = nSpan.isBundled,
                        shiftRgb = nSpan.bgRgb,
                        topLeftRadiusPx = rL,
                        topRightRadiusPx = rR
                    )
                    setPadding(if (isHalfSegment) 0 else dp(2), dp(3), if (isHalfSegment) 0 else dp(2), dp(3))
                    alpha = nSpan.alphaFactor
                    visibility = View.INVISIBLE
                    setOnTouchListener { _, ev ->
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> lastNightTapX = ev.x
                            MotionEvent.ACTION_CANCEL -> lastNightTapX = -1f
                        }
                        false
                    }
                    setOnClickListener { v ->
                        val spanDays = (nSpan.endOffset - nSpan.startOffset + 1).coerceAtLeast(1)
                        val frac = if (v.width > 0 && lastNightTapX >= 0f) {
                            (lastNightTapX / v.width.toFloat()).coerceIn(0f, 0.9999f)
                        } else {
                            0f
                        }
                        val tappedOffset = (nSpan.startOffset + (frac * spanDays).toInt())
                            .coerceIn(nSpan.startOffset, nSpan.endOffset)
                        dayClickActions[tappedOffset]?.invoke()
                    }
                    setOnLongClickListener { v ->
                        val spanDays = (nSpan.endOffset - nSpan.startOffset + 1).coerceAtLeast(1)
                        val frac = if (v.width > 0 && lastNightTapX >= 0f) {
                            (lastNightTapX / v.width.toFloat()).coerceIn(0f, 0.9999f)
                        } else {
                            0f
                        }
                        val tappedOffset = (nSpan.startOffset + (frac * spanDays).toInt())
                            .coerceIn(nSpan.startOffset, nSpan.endOffset)
                        UiStyleHelper.performTickHaptic(v)
                        showDayQuickActionsDialog(weekDates[tappedOffset])
                        true
                    }
                }
                weekFrame.addView(
                    nightTv,
                    FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                )
                nightSpanBindings.add(nSpan to nightTv)
            }

            val applySpanBounds: () -> Unit = {
                if (row.width > 0) {
                    val insetPx = dp(2)
                    val halfGapPx = dp(2)
                    val edgePx = dp(1)

                    fun placeOverlayView(tv: TextView, leftPx: Int, topPx: Int, targetW: Int, targetH: Int) {
                        if (targetW <= 0 || targetH <= 0) return
                        val lp = tv.layoutParams as FrameLayout.LayoutParams
                        val lpChanged = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                        val needsMeasure = lpChanged || tv.visibility != View.VISIBLE ||
                            tv.left != leftPx || tv.top != topPx || tv.width != targetW || tv.height != targetH
                        if (!needsMeasure) return
                        if (lpChanged) {
                            lp.width = targetW
                            lp.height = targetH
                            lp.leftMargin = leftPx
                            lp.topMargin = topPx
                            tv.layoutParams = lp
                        }
                        tv.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                        )
                        tv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                        if (tv.visibility != View.VISIBLE) {
                            tv.visibility = View.VISIBLE
                        }
                    }

                    for ((nSpan, nightTv) in nightSpanBindings) {
                        val startCell = dayCells[nSpan.startOffset] ?: continue
                        val endCell = dayCells[nSpan.endOffset] ?: continue
                        val placeholder = nightPlaceholders[nSpan.startOffset] ?: nightPlaceholders[nSpan.endOffset] ?: continue
                        val leftPx = if (nSpan.startsAtMidpoint) {
                            startCell.left + (startCell.width / 2) + halfGapPx
                        } else {
                            startCell.left + edgePx
                        }
                        val rightPx = if (nSpan.endsAtMidpoint) {
                            endCell.left + (endCell.width / 2) - halfGapPx
                        } else {
                            endCell.right - edgePx
                        }
                        placeOverlayView(
                            tv = nightTv,
                            leftPx = leftPx,
                            topPx = row.top + startCell.top + placeholder.top,
                            targetW = (rightPx - leftPx).coerceAtLeast(0),
                            targetH = placeholder.height
                        )
                    }
                    for ((span, spanTv, placeholder) in spanBindings) {
                        val startCell = dayCells[span.startOffset] ?: continue
                        val endCell = dayCells[span.endOffset] ?: continue
                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx
                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx
                        placeOverlayView(
                            tv = spanTv,
                            leftPx = leftPx,
                            topPx = row.top + startCell.top + placeholder.top,
                            targetW = (rightPx - leftPx).coerceAtLeast(0),
                            targetH = placeholder.height
                        )
                    }
                }
            }
            row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applySpanBounds()
            }
            weekFrame.post { applySpanBounds() }
            weekTarget.addView(weekFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        weekStart = weekStart.plusWeeks(1)
    }

    if (isTwoPaneLandscape) {
        if (isCenterWeekListActive) {
            val picked = dockedMatched ?: dockedCurrent ?: dockedBest ?: run {
                val refDate = activeWeekAnchorDate
                    ?: if (YearMonth.from(dockedNow) == ym) dockedNow else ym.atDay(15)
                val pr = resolvePeriodRange(refDate, anchorMonday)
                val ps = computePeriodStats(pr.start, pr.end, combinedMap)
                val pb = if (balanceEnabled) {
                    getPeriodComparison(pr.start, pr.end)
                } else {
                    null
                }
                PeriodPanelData(pr.start, pr.end, ps, pb)
            }
            selectedPeriodStart = picked.start
            updateDockedPeriodDetail(picked, combinedMap)
        } else {
            ensureLandscapeSideWeekList(ym)
        }
    }

    // Kaksiosainen kuukausikooste + SOTE-TES lisälaskenta tai pelkät toiveet / tyhjä tila
    val sumPrimaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val sumMutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val monthVacDays = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(firstOfMonth, lastOfMonth, combinedMap).size
    val hasMonthlySalary = ShiftAllowanceHelper.hasMonthlySalaryForDate(context, lastOfMonth)
    val monthHasBonusPayout = ShiftAllowanceHelper.isHolidayBonusPayoutMonth(context, ym)
    val canShowMonthVacEstimate = hasMonthlySalary && (monthVacDays > 0 || monthHasBonusPayout)
    lastMonthCanShowVacEstimate = canShowMonthVacEstimate

    if (shiftCount > 0) {
        lastMonthAllowance = ShiftAllowanceHelper.computeRangeAllowances(context, firstOfMonth, lastOfMonth, combinedMap)
        lastMonthRequestCount = 0
        val hoursStr = ScheduleShareHelper.formatHours(totalMinutes, en)
        val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount)
        val vacPart = if (monthVacDays > 0) {
            if (monthVacDays == 1) DemoModeHelper.str(context, R.string.vac_day_one)
            else DemoModeHelper.str(context, R.string.vac_day_many, monthVacDays)
        } else {
            ""
        }
        val bonusPart = if (monthHasBonusPayout) DemoModeHelper.str(context, R.string.month_bonus_badge_short) else ""
        val subCombined = listOf(breakdown, vacPart, bonusPart).filter { it.isNotBlank() }.joinToString(" • ")

        val shiftWord = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        txtSummaryMain.text = "$shiftCount $shiftWord  •  $hoursStr h"
        txtSummaryMain.setTextColor(sumPrimaryColor)
        if (subCombined.isNotEmpty()) {
            txtSummarySub.text = subCombined
            txtSummarySub.visibility = View.VISIBLE
        } else {
            txtSummarySub.visibility = View.GONE
        }

        txtSummaryHint.text = DemoModeHelper.str(context, R.string.ui_56d5a02a)
        txtSummaryHint.visibility = View.VISIBLE
        sumArrow.visibility = View.VISIBLE
        monthSummaryCard.isClickable = true
        monthSummaryCard.background = UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
        monthSummaryCard.visibility = View.VISIBLE
    } else {
        lastMonthAllowance = null
        val monthReqs = ShiftSummaryCardsHelper.collectRangeRequests(context, firstOfMonth, lastOfMonth, combinedMap)
        lastMonthRequestCount = monthReqs.size
        if (canShowMonthVacEstimate || monthReqs.isNotEmpty()) {
            val mainParts = ArrayList<String>(3)
            if (monthVacDays > 0) {
                mainParts.add(
                    if (monthVacDays == 1) DemoModeHelper.str(context, R.string.vac_day_one)
                    else DemoModeHelper.str(context, R.string.vac_day_many, monthVacDays)
                )
            }
            if (monthHasBonusPayout) {
                mainParts.add(
                    DemoModeHelper.str(
                        context,
                        if (monthVacDays > 0) R.string.month_bonus_badge_short else R.string.yearly_vac_bonus_label
                    )
                )
            }
            if (monthReqs.isNotEmpty()) {
                mainParts.add(
                    if (monthReqs.size == 1) DemoModeHelper.str(context, R.string.req_count_one)
                    else DemoModeHelper.str(context, R.string.req_count_many, monthReqs.size)
                )
            }
            txtSummaryMain.text = mainParts.joinToString("  •  ")
            txtSummaryMain.setTextColor(sumPrimaryColor)
            val reqBreakdown = if (monthReqs.isNotEmpty()) {
                ShiftSummaryCardsHelper.formatRequestStatusBreakdown(context, monthReqs)
            } else {
                ""
            }
            val subText = when {
                reqBreakdown.isNotEmpty() -> reqBreakdown
                monthHasBonusPayout && monthVacDays > 0 -> DemoModeHelper.str(context, R.string.month_vac_summary_sub)
                monthHasBonusPayout -> DemoModeHelper.str(context, R.string.month_bonus_summary_sub)
                canShowMonthVacEstimate -> DemoModeHelper.str(context, R.string.month_vac_only_summary_sub)
                else -> ""
            }
            if (subText.isNotEmpty()) {
                txtSummarySub.text = subText
                txtSummarySub.visibility = View.VISIBLE
            } else {
                txtSummarySub.visibility = View.GONE
            }
            txtSummaryHint.text = DemoModeHelper.str(
                context,
                when {
                    monthHasBonusPayout && monthVacDays == 0 -> R.string.month_bonus_badge_short
                    canShowMonthVacEstimate && !monthHasBonusPayout -> R.string.month_vac_only_summary_hint
                    canShowMonthVacEstimate -> R.string.month_vac_summary_hint
                    else -> R.string.nav_requests
                }
            )
            txtSummaryHint.visibility = View.VISIBLE
            sumArrow.visibility = View.VISIBLE
            monthSummaryCard.isClickable = true
            monthSummaryCard.background = UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
            monthSummaryCard.visibility = View.VISIBLE
        } else if (monthVacDays > 0) {
            txtSummaryMain.text = if (monthVacDays == 1) {
                DemoModeHelper.str(context, R.string.vac_day_one)
            } else {
                DemoModeHelper.str(context, R.string.vac_day_many, monthVacDays)
            }
            txtSummaryMain.setTextColor(sumPrimaryColor)
            txtSummarySub.visibility = View.GONE
            txtSummaryHint.visibility = View.GONE
            sumArrow.visibility = View.GONE
            monthSummaryCard.isClickable = false
            monthSummaryCard.background = UiStyleHelper.hairlineBg(context, cardHex, 16f)
            monthSummaryCard.visibility = View.VISIBLE
        } else {
            txtSummaryMain.text = DemoModeHelper.str(context, R.string.shifts_month_empty)
            txtSummaryMain.setTextColor(sumMutedColor)
            txtSummarySub.visibility = View.GONE
            txtSummaryHint.visibility = View.GONE
            sumArrow.visibility = View.GONE
            monthSummaryCard.isClickable = false
            monthSummaryCard.background = UiStyleHelper.hairlineBg(context, cardHex, 16f)
            monthSummaryCard.visibility = View.VISIBLE
        }
    }
}
