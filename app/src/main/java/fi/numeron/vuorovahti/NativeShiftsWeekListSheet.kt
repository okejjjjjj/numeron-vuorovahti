package fi.numeron.vuorovahti

import android.content.res.ColorStateList
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import android.view.animation.DecelerateInterpolator
import android.graphics.drawable.GradientDrawable
import android.animation.ValueAnimator
import android.animation.AnimatorListenerAdapter
import android.animation.Animator
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import android.view.KeyEvent
import java.time.temporal.WeekFields
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val GENERIC_SHIFT_NAMES = setOf(
    "aamu", "aamuvuoro", "ilta", "iltavuoro", "yö", "yövuoro",
    "päivä", "päivävuoro", "väli", "välivuoro",
    "morning", "evening", "night", "day", "work shift", "työvuoro"
)

internal fun NativeShiftsView.buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
    val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
    val monthCache = HashMap<YearMonth, MonthDisplayData?>()
    val entries = ArrayList<DayListEntry>(7)
    for (off in 0L..6L) {
        val d = wkMon.plusDays(off)
        val ym = YearMonth.from(d)
        val monthData = monthCache.getOrPut(ym) {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
        }
        val dayData = monthData?.days?.get(d)
        val comments = if (d == LocalDate.now()) {
            listOf(DemoModeHelper.str(context, R.string.ui_84aaccd8))
        } else {
            emptyList()
        }
        entries.add(
            DayListEntry(
                date = d,
                shifts = dayData?.shifts.orEmpty(),
                absences = dayData?.absences.orEmpty(),
                comments = comments,
                otherDepartmentTitle = "",
                otherRequests = emptyList()
            )
        )
    }
    return entries
}

internal fun NativeShiftsView.isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean =
    ShiftDomainUtils.isNewRequestBlockedForPeriod(context, targetDate)

internal class EmbeddedWeekListHandle(
    val rootView: LinearLayout,
    val listScrollView: ScrollView,
    val loadWeek: (targetAnchor: LocalDate, scrollToDate: LocalDate?) -> Unit,
    val cancel: () -> Unit,
    val getAnchor: () -> LocalDate
)

internal fun NativeShiftsView.showSurroundingDaysListSheet(initialDate: LocalDate, onDismissReturn: (() -> Unit)? = null) {
    val accentHex = UiStyleHelper.accentHex(context)
    var dialogRef: android.app.Dialog? = null
    var returnedToParent = false

    val handle = buildWeekListCore(
        initialDate = initialDate,
        isEmbedded = false,
        isActive = { dialogRef?.isShowing == true },
        onDismissForAction = { dialogRef?.dismiss() },
        onBeforeReturnAction = {
            returnedToParent = true
            dialogRef?.dismiss()
        },
        onWeekChanged = null
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(
        context = context,
        contentView = handle.rootView,
        accentHex = accentHex,
        wrapInScrollView = false,
        dragHeaderExtraPx = dp(64),
        canChildScrollUp = { handle.listScrollView.scrollY > 0 }
    )
    dialogRef = dialog

    dialog.setOnDismissListener {
        handle.cancel()
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    handle.rootView.addView(
        createDialogCloseButton {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    val initMondayRef = initialDate.with(DayOfWeek.MONDAY)
    dialog.setOnKeyListener { _, keyCode, event ->
        if (keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_UP &&
            handle.getAnchor().with(DayOfWeek.MONDAY) != initMondayRef
        ) {
            UiStyleHelper.performTickHaptic(handle.listScrollView)
            handle.loadWeek(initialDate, initialDate)
            true
        } else {
            false
        }
    }

    dialog.show()
    handle.loadWeek(initialDate, initialDate)
}

internal fun NativeShiftsView.buildWeekListCore(
    initialDate: LocalDate,
    isEmbedded: Boolean,
    isActive: () -> Boolean,
    onDismissForAction: (() -> Unit)? = null,
    onBeforeReturnAction: (() -> Unit)? = null,
    onWeekChanged: ((LocalDate) -> Unit)? = null
): EmbeddedWeekListHandle {
    val en = DemoModeHelper.isEnglish(context)
    val accentHex = UiStyleHelper.accentHex(context)
    val accentColor = UiStyleHelper.parseColorCached(accentHex)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val softColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val holidayColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context))
    val prefs = context.numeronPrefs()
    val (morningRgb, eveningRgb, nightRgb) = UiStyleHelper.shiftCategoryColors(prefs)
    val showHolidays = prefs.getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)
    val showShortRest = prefs.getBoolean(PrefKeys.SHOW_SHORT_REST_WARNING, true)
    val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
    val homeUnit = DemoModeHelper.resolveHomeUnitName(context)

    val screenH = resources.displayMetrics.heightPixels
    val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        if (isEmbedded) {
            setPadding(dp(12), dp(10), dp(12), dp(8))
        } else {
            setPadding(dp(18), dp(2), dp(18), dp(6))
        }
    }

    val initMonday = initialDate.with(DayOfWeek.MONDAY)
    val initSunday = initMonday.plusDays(6)
    val headerTitleTv = TextView(context).apply {
        text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, Typeface.BOLD)
        isAllCaps = true
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
        UiStyleHelper.applyTabularNums(this)
    }
    root.addView(headerTitleTv)

    val rangeNavRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val btnEarlier = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_448458fe)
        isAllCaps = false
        setTextColor(softColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        minHeight = 0
        minimumHeight = dp(36)
    }
    val btnLater = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_ccadf1b8)
        isAllCaps = false
        setTextColor(softColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        minHeight = 0
        minimumHeight = dp(36)
    }
    rangeNavRow.addView(btnEarlier, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })
    rangeNavRow.addView(btnLater, LayoutParams(0, dp(36), 1f))
    root.addView(
        rangeNavRow,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
    )

    var onWeekSwipe: ((Int) -> Unit)? = null
    val listScroll = object : ScrollView(context) {
        private var downX = 0f
        private var downY = 0f
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > dp(64) && abs(dx) > abs(dy) * 1.4f) {
                        val cancelEv = MotionEvent.obtain(ev)
                        cancelEv.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancelEv)
                        cancelEv.recycle()
                        UiStyleHelper.performTickHaptic(this)
                        onWeekSwipe?.invoke(if (dx < 0f) 1 else -1)
                        return true
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }.apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    val itemsHost = LinearLayout(context).apply {
        orientation = VERTICAL
    }
    listScroll.addView(
        itemsHost,
        FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    )
    val scrollWrap = UiStyleHelper.wrapScrollWithTopEdgeFade(context, listScroll)
    if (isEmbedded) {
        root.addView(scrollWrap, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    } else {
        root.addView(scrollWrap, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))
    }

    var activeAnchor = initialDate
    var activeJob: Job? = null

    val weekFields = WeekFields.ISO

    var lastPaydayGroupsByDate: Map<LocalDate, PaydayPayoutGroup> = emptyMap()
    var lastPaydayDayMap: Map<LocalDate, CalendarDisplayDay> = emptyMap()
    var reloadWeekAction: ((LocalDate, LocalDate?) -> Unit)? = null

    suspend fun computeWeekPaydayData(
        wkMon: LocalDate,
        wkSun: LocalDate,
        baseDayMap: Map<LocalDate, CalendarDisplayDay>
    ): Pair<Map<LocalDate, PaydayPayoutGroup>, Map<LocalDate, CalendarDisplayDay>> {
        val payMap = LinkedHashMap<LocalDate, PaydayPayoutGroup>()
        val paydayDayMap = LinkedHashMap<LocalDate, CalendarDisplayDay>(baseDayMap)
        if (!ShiftAllowanceHelper.isSalaryEstimatesActive(context) || !ShiftAllowanceHelper.isPaydayConfigured(context)) {
            return payMap to paydayDayMap
        }
        val weekYms = linkedSetOf(YearMonth.from(wkMon), YearMonth.from(wkSun))
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val loadedMonths = HashSet<String>()
        val countsByYm = HashMap<YearMonth, Int>()
        for (d in paydayDayMap.keys) {
            val ym = YearMonth.from(d)
            countsByYm[ym] = (countsByYm[ym] ?: 0) + 1
        }
        for ((ym, cnt) in countsByYm) {
            if (cnt >= ym.lengthOfMonth()) loadedMonths.add(ym.toString())
        }
        val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        for (ym in weekYms) {
            if (ym.toString() !in loadedMonths) {
                val res = YearDataLoader.loadMonthDetailed(context, ym.year, ym.monthValue, isDemo, demoLazy, fallbackLazy)
                if (res.data != null && res.data.days.isNotEmpty()) {
                    paydayDayMap.putAll(res.data.days)
                }
                if (res.hasPrimarySource || (res.data != null && res.data.days.isNotEmpty())) {
                    loadedMonths.add(ym.toString())
                }
            }
            val mStart = ym.atDay(1)
            val mEnd = ym.atEndOfMonth()
            val hasMonthly = ShiftAllowanceHelper.hasMonthlySalaryForDate(context, mEnd)
            val vacCount = if (hasMonthly) {
                ShiftAllowanceHelper.collectAnnualVacationDatesInRange(mStart, mEnd, paydayDayMap).size
            } else {
                0
            }
            val isBonusMo = ym.monthValue == bonusMonth && ShiftAllowanceHelper.resolveHolidayBonusRuleForYear(context, ym.year).let { it.effectiveMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE && it.creditMonths > 0 }
            val vacEst = if (hasMonthly && (vacCount > 0 || isBonusMo)) {
                YearlyReportExtrasHelper.computeRangeVacationPayEstimate(context, mStart, mEnd, paydayDayMap)
            } else {
                null
            }
            val est = ShiftAllowanceHelper.computeMonthlyPaydayEstimate(
                context = context,
                targetYm = ym,
                initialDayMap = paydayDayMap,
                vacEst = vacEst,
                vacDaysCount = vacCount,
                isBonusPayoutMonth = isBonusMo,
                initialLoadedMonths = loadedMonths
            )
            est?.groups?.forEach { grp ->
                if (!grp.payoutDate.isBefore(wkMon) && !grp.payoutDate.isAfter(wkSun)) {
                    payMap[grp.payoutDate] = grp
                }
            }
        }
        return payMap to paydayDayMap
    }

    fun renderEntries(
        entries: List<DayListEntry>,
        focusDate: LocalDate?,
        cachedUserRequests: List<PersonRequestItem>,
        paydayGroupsByDate: Map<LocalDate, PaydayPayoutGroup> = lastPaydayGroupsByDate,
        paydayDayMap: Map<LocalDate, CalendarDisplayDay> = lastPaydayDayMap
    ) {
        lastPaydayGroupsByDate = paydayGroupsByDate
        lastPaydayDayMap = paydayDayMap
        itemsHost.removeAllViews()
        var targetView: View? = null
        val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
        val combinedMap = buildCombinedDayMap()
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val isDemoMode = DemoModeHelper.isDemoEnabled(context)
        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !isDemoMode
        val availableMonths = combinedMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
        val periodComparisonCache = HashMap<LocalDate, PeriodBalanceResult?>()
        val openChangeIndicators = CalendarChangeTracker.getOpenChangeIndicators(context)

        val today = LocalDate.now()
        val todayBgHex = UiStyleHelper.todayCellHex(context)
        val (todayPillBgHex, todayPillBdHex, todayPillFgHex) = UiStyleHelper.infoColors(context)
        val entryShiftsByDate = entries.associate { it.date to it.shifts }
        for (entry in entries) {
            val isToday = entry.date == today
            val isSelectedDay = entry.date == focusDate
            val dayHasOtherLoc = highlightOther && entry.shifts.any { isOtherLocationShift(it, homeUnit) }
            val baseDayCardBg = when {
                isSelectedDay -> UiStyleHelper.roundedBg(context, todayBgHex, accentHex, 14f, 2)
                isToday -> UiStyleHelper.roundedBg(context, todayBgHex, accentHex, 14f, 1)
                else -> UiStyleHelper.hairlineBg(context, altBg, 14f)
            }
            val dayCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = if (dayHasOtherLoc) {
                    UiStyleHelper.withTopAccentBar(
                        context = context,
                        baseDrawable = baseDayCardBg,
                        barHex = UiStyleHelper.otherLocationBarHex(context),
                        barHeightDp = 3f,
                        insetHorizontalDp = 12f,
                        insetTopDp = 1f,
                        alphaFactor = if (entry.date.isBefore(today)) 0.78f else 1f
                    )
                } else {
                    baseDayCardBg
                }
                setPadding(dp(13), if (dayHasOtherLoc) dp(13) else dp(11), dp(13), dp(11))
            }
            if (isSelectedDay || (focusDate == null && isToday)) {
                targetView = dayCard
            }

            val dow = ShiftDomainUtils.getWeekdaysShort(context)[entry.date.dayOfWeek.value - 1]
            val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, entry.date) else null

            val dayHeaderRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dayHeaderRow.addView(
                TextView(context).apply {
                    text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"
                    setTextColor(if (isToday || isSelectedDay) accentColor else primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (isToday) {
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_0f2d125f)
                        setTextColor(UiStyleHelper.parseColorCached(todayPillFgHex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, todayPillBgHex, 99f, todayPillBdHex)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(8)
                    }
                )
            }
            val rareDay = CareerEasterEggHelper.detectRareDay(context, entry.date)
            if (rareDay != null) {
                val (rBg, rBd, rFg) = UiStyleHelper.infoColors(context)
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = "${rareDay.glyph} ${rareDay.shortLabel}"
                        setTextColor(UiStyleHelper.parseColorCached(rFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, rBg, 99f, rBd)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6)
                    }
                )
            }

            if (holiday != null) {
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = holiday
                        setTextColor(holidayColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(dp(8), 0, 0, 0)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
            } else {
                dayHeaderRow.addView(
                    View(context),
                    LayoutParams(0, 1, 1f)
                )
            }
            val existingPersonalNote = DayNotesManager.getNote(context, entry.date)
            val existingCompensation = DayNotesManager.getCompensation(context, entry.date)

            val hasDayExtra = existingPersonalNote.isNotEmpty() || existingCompensation != null
            val addExtraBtn = TextView(context).apply {
                text = "+"
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(if (hasDayExtra) accentColor else mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                alpha = if (hasDayExtra) 0.95f else 0.72f
                contentDescription = DemoModeHelper.str(context, R.string.day_add_menu_title)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DayExtrasDialogs.showAddChooserDialog(context, entry.date) {
                        renderCalendarGridIfChanged()
                        renderEntries(entries, entry.date, cachedUserRequests)
                        if (ShiftAllowanceHelper.isSalaryEstimatesActive(context) && ShiftAllowanceHelper.isPaydayConfigured(context)) {
                            val refreshAnchor = activeAnchor
                            val wkMonRef = refreshAnchor.with(DayOfWeek.MONDAY)
                            val wkSunRef = wkMonRef.plusDays(6)
                            val baseMap = buildCombinedDayMap()
                            scope.launch {
                                val (freshPay, freshMap) = withContext(Dispatchers.IO) {
                                    computeWeekPaydayData(wkMonRef, wkSunRef, baseMap)
                                }
                                if (isActive() && activeAnchor == refreshAnchor) {
                                    renderEntries(entries, entry.date, cachedUserRequests, freshPay, freshMap)
                                }
                            }
                        }
                    }
                }
            }
            dayHeaderRow.addView(
                addExtraBtn,
                LayoutParams(dp(28), dp(28)).apply {
                    marginStart = dp(6)
                }
            )

            if ((DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()) &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {
                val quickAddChip = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_0e466331)
                    setTextColor(softColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onBeforeReturnAction?.invoke()
                        onOpenRequestSheet(
                            entry.date,
                            null,
                            DemoModeHelper.str(context, R.string.req_new_for_date, entry.date.format(FMT_DATE_PADDED))
                        )
                    }
                }
                dayHeaderRow.addView(
                    quickAddChip,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6)
                    }
                )
            }
            dayCard.addView(dayHeaderRow)

            val paydayGroup = paydayGroupsByDate[entry.date]
            val hasPaydayChip = paydayGroup != null && paydayGroup.grossEuros > 0.0
            if (paydayGroup != null && paydayGroup.grossEuros > 0.0) {
                val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
                val pFgColor = UiStyleHelper.parseColorCached(pFg)
                val isNet = paydayGroup.netEuros != null
                val amountVal = paydayGroup.netEuros ?: paydayGroup.grossEuros
                val amountStr = ShiftAllowanceHelper.formatEuros(amountVal, en)
                val paydayLabel = when {
                    paydayGroup.isMainPayday && isNet ->
                        DemoModeHelper.str(context, R.string.week_payday_main_net, amountStr)
                    paydayGroup.isMainPayday ->
                        DemoModeHelper.str(context, R.string.week_payday_main_gross, amountStr)
                    isNet ->
                        DemoModeHelper.str(context, R.string.week_payday_extra_net, amountStr)
                    else ->
                        DemoModeHelper.str(context, R.string.week_payday_extra_gross, amountStr)
                }
                val paydayRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, pBg, 8f, strokeHex = pBd)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val targetYm = YearMonth.from(entry.date)
                        val mName = NativeShiftsView.getMonthsFull(context)[targetYm.monthValue - 1]
                        if (targetYm == displayedMonth) {
                            onDismissForAction?.invoke()
                            showAllowanceBottomSheet("$mName ${targetYm.year}", lastMonthAllowance)
                        } else {
                            val sheetDayMap = if (lastPaydayDayMap.isNotEmpty()) lastPaydayDayMap else combinedMap
                            val mStart = targetYm.atDay(1)
                            val mEnd = targetYm.atEndOfMonth()
                            val mSum = ShiftAllowanceHelper.computeRangeAllowances(context, mStart, mEnd, sheetDayMap)
                                .takeIf { s -> s.shiftCount > 0 }
                            onDismissForAction?.invoke()
                            ShiftSummaryCardsHelper.showAllowanceBottomSheet(
                                context = context,
                                periodTitle = "$mName ${targetYm.year}",
                                summary = mSum,
                                rangeStart = mStart,
                                rangeEnd = mEnd,
                                combinedMap = sheetDayMap,
                                onSalaryUpdated = {
                                    renderCalendarGridIfChanged(forceRender = true)
                                    if (isActive()) {
                                        reloadWeekAction?.invoke(activeAnchor, entry.date)
                                    }
                                }
                            )
                        }
                    }
                }
                paydayRow.addView(
                    TextView(context).apply {
                        text = "€"
                        setTextColor(pFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setPadding(0, 0, dp(6), 0)
                    }
                )
                paydayRow.addView(
                    TextView(context).apply {
                        text = paydayLabel
                        setTextColor(pFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                paydayRow.addView(
                    TextView(context).apply {
                        text = "›"
                        setTextColor(pFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        alpha = 0.8f
                    }
                )
                dayCard.addView(
                    paydayRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            val entryPeriod = resolvePeriodRange(entry.date, anchorMonday)
            val entryPeriodComparison = periodComparisonCache.getOrPut(entryPeriod.start) {
                if (isDemoMode) {
                    DemoModeHelper.computeDemoPeriodBalance(context, entryPeriod.start, entryPeriod.end, combinedMap)
                } else {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = entryPeriod.start,
                        periodEnd = entryPeriod.end,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths,
                        requireBalanceEnabled = false
                    )
                }
            }
            val entryDayChange = entryPeriodComparison?.dayDetails?.get(entry.date)
            val entryDayBalance = if (balanceEnabled) entryDayChange else null

            var dayHasContent = hasPaydayChip
            val entryShortRestMins = if (showShortRest) computeShortRestMinutes(entry.date, combinedMap) else null
            if (entryShortRestMins != null) {
                dayHasContent = true
                val rh = entryShortRestMins / 60L
                val rm = entryShortRestMins % 60L
                val durStr = if (rm > 0L) {
                    DemoModeHelper.str(context, R.string.dur_hm, rh, rm)
                } else {
                    DemoModeHelper.str(context, R.string.dur_h, rh)
                }
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.short_rest_banner, durStr)
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        compoundDrawablePadding = dp(6)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context), 14),
                            null,
                            null,
                            null
                        )
                        background = UiStyleHelper.hairlineBg(context, wBg, 8f, wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }
            if (entryDayBalance != null && entryDayBalance.isCreditedSick) {
                dayHasContent = true
                val credMin = (entryDayBalance.plannedMinutes - entryDayBalance.actualMinutes).coerceAtLeast(0)
                val credH = ShiftDomainUtils.formatHoursDecimal(credMin, en)
                val timesPart = if (entryDayBalance.plannedStartText.isNotEmpty()) {
                    " ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                } else {
                    ""
                }
                val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.credited_sick_banner, timesPart, credH)
                        setTextColor(UiStyleHelper.parseColorCached(nFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, nBg, 8f, nBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }
            fun formatShiftLocationWithTag(rawLocation: String, isOtherLoc: Boolean): String {
                val locRawClean = rawLocation.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)
                return if (isOtherLoc) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
                    if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                } else {
                    locClean
                }
            }

            val prevDayDate = entry.date.minusDays(1)
            val prevDayShifts = entryShiftsByDate[prevDayDate] ?: combinedMap[prevDayDate]?.shifts.orEmpty()
            val incomingOvernightShifts = ShiftDomainUtils.bundleConsecutiveDisplayShifts(prevDayShifts)
                .map { it.primary }
                .filter { ShiftDomainUtils.isOvernightShift(it) }
            for (prevSh in incomingOvernightShifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb, tintedOverride = true)
                val isOtherLocList = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val locWithTag = formatShiftLocationWithTag(prevSh.location, isOtherLocList)
                val endLabel = DemoModeHelper.str(
                    context,
                    R.string.night_shift_ends_morning,
                    prevSh.endText,
                    prevSh.startText
                )
                val detailLine = listOf(
                    "↳ $endLabel",
                    locWithTag
                ).filter { it.isNotBlank() }.joinToString(" • ")
                val basePrevBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)

                dayCard.addView(
                    TextView(context).apply {
                        text = detailLine
                        setTextColor(fgCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = basePrevBg
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        alpha = 0.88f
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            fun addWeekAbsenceRow(absItem: CalendarDisplayAbsence) {
                dayHasContent = true
                val (abBg, abBd, abFg) = when {
                    absItem.kind == "vacation" -> UiStyleHelper.positiveColors(context)
                    ShiftDomainUtils.isSickStyledAbsence(absItem.kind, absItem.title) -> UiStyleHelper.negativeColors(context)
                    else -> UiStyleHelper.infoColors(context)
                }
                dayCard.addView(
                    TextView(context).apply {
                        text = ShiftDomainUtils.stripZeroAbsenceTimePrefix(absItem.title)
                        setTextColor(UiStyleHelper.parseColorCached(abFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, abBg, 8f, abBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            val timedWeekAbsences = ArrayList<Pair<Int, CalendarDisplayAbsence>>()
            val untimedWeekAbsences = ArrayList<CalendarDisplayAbsence>()
            for (absItem in entry.absences) {
                val parsedT = ShiftDomainUtils.parseAbsenceTimeRange(absItem.title)
                if (parsedT != null) {
                    timedWeekAbsences.add(parsedT.startMinutes to absItem)
                } else {
                    untimedWeekAbsences.add(absItem)
                }
            }

            val bundledWeekShifts = ShiftDomainUtils.bundleConsecutiveDisplayShifts(entry.shifts)
            val chronoWeekItems = ArrayList<Triple<Int, Int, Any>>()
            for (bundled in bundledWeekShifts) {
                chronoWeekItems.add(Triple(bundled.primary.startMinutes, 0, bundled))
            }
            for ((sMin, absItem) in timedWeekAbsences) {
                chronoWeekItems.add(Triple(sMin, 1, absItem))
            }
            chronoWeekItems.sortWith(compareBy<Triple<Int, Int, Any>> { it.first }.thenBy { it.second })

            for ((_, itemType, payload) in chronoWeekItems) {
                if (itemType == 0) {
                    val bundled = payload as ShiftDomainUtils.BundledDisplayShift
                    val sh = bundled.primary
                    dayHasContent = true
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val locWithTag = bundled.parts
                        .map { part ->
                            formatShiftLocationWithTag(
                                part.location,
                                highlightOther && isOtherLocationShift(part, homeUnit)
                            )
                        }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(" • ")
                    val cleanShiftName = sh.shiftName.trim()
                    val cleanRole = sh.role.trim()
                    val specialTag = when {
                        cleanRole.equals("k-vuoro", ignoreCase = true) -> cleanRole
                        cleanShiftName.isNotEmpty() && cleanShiftName.lowercase() !in GENERIC_SHIFT_NAMES -> cleanShiftName
                        locWithTag.isBlank() -> cleanShiftName.ifBlank { cleanRole }
                        else -> ""
                    }
                    val detailLine = listOf(
                        "${sh.startText}–${sh.endText}",
                        locWithTag,
                        specialTag
                    ).filter { it.isNotBlank() }.joinToString(" • ")
                    val baseListBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)

                    dayCard.addView(
                        TextView(context).apply {
                            text = detailLine
                            setTextColor(fgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = baseListBg
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                } else {
                    addWeekAbsenceRow(payload as CalendarDisplayAbsence)
                }
            }

            val hasDemoPastOrTodayDiff = isDemoMode &&
                entryDayChange != null &&
                !entryDayChange.isCreditedSick &&
                !entryDayChange.isCreditedOtherAbsence &&
                entryDayChange.plannedMinutes > 0 &&
                entryDayChange.actualMinutes > 0 &&
                entry.shifts.isNotEmpty() &&
                !entry.date.isAfter(today) &&
                entryDayChange.plannedStartText.isNotBlank() &&
                entryDayChange.plannedEndText.isNotBlank() && (
                    normalizeShiftCompareTime(entry.shifts.first().startText) != normalizeShiftCompareTime(entryDayChange.plannedStartText) ||
                        normalizeShiftCompareTime(entry.shifts.last().endText) != normalizeShiftCompareTime(entryDayChange.plannedEndText) ||
                        entryDayChange.actualMinutes != entryDayChange.plannedMinutes
                    )
            val showPastWeekComparison = (balanceEnabled &&
                hasPastPlannedVsActualDiff(entry.date, entry.shifts, entryDayBalance)) ||
                hasDemoPastOrTodayDiff
            var showedPastPlannedOnlyLine = false
            if (showPastWeekComparison && entryDayChange != null) {
                dayHasContent = true
                val diffMin = entryDayChange.actualMinutes - entryDayChange.plannedMinutes
                val diffStr = PeriodBalanceManager.formatSignedExact(context, diffMin)
                val plannedDur = formatShiftDurationExact(context, entryDayChange.plannedMinutes)
                val actualDur = formatShiftDurationExact(context, entryDayChange.actualMinutes)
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
                        text = DemoModeHelper.str(context, R.string.week_planned_line, entryDayChange.plannedStartText, entryDayChange.plannedEndText, plannedDur)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                cmpBox.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.week_actual_line, entry.shifts.first().startText, entry.shifts.last().endText, actualDur, diffStr)
                        setTextColor(UiStyleHelper.parseColorCached(cFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, dp(1), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                dayCard.addView(
                    cmpBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            } else if (!balanceEnabled && !isDemoMode &&
                entry.date.isBefore(today) && entry.shifts.isNotEmpty()
            ) {
                val plannedOnly = PeriodBalanceManager.getPlannedDayBaseline(context, entryPeriod.start, entry.date)
                if (plannedOnly != null && plannedOnly.minutes > 0 &&
                    plannedOnly.startText.isNotBlank() && plannedOnly.endText.isNotBlank()
                ) {
                    val actualStart = entry.shifts.first().startText
                    val actualEnd = entry.shifts.last().endText
                    val actualMins = entry.shifts.sumOf { sh ->
                        ShiftDomainUtils.shiftDurationMinutes(entry.date, sh)
                    }
                    val startDiff = normalizeShiftCompareTime(actualStart) != normalizeShiftCompareTime(plannedOnly.startText)
                    val endDiff = normalizeShiftCompareTime(actualEnd) != normalizeShiftCompareTime(plannedOnly.endText)
                    if (startDiff || endDiff || actualMins != plannedOnly.minutes) {
                        dayHasContent = true
                        showedPastPlannedOnlyLine = true
                        val plannedDur = formatShiftDurationExact(context, plannedOnly.minutes)
                        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                        dayCard.addView(
                            TextView(context).apply {
                                text = DemoModeHelper.str(context, R.string.week_planned_line, plannedOnly.startText, plannedOnly.endText, plannedDur)
                                setTextColor(UiStyleHelper.parseColorCached(iFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTypeface(typeface, Typeface.BOLD)
                                background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                                setPadding(dp(10), dp(6), dp(10), dp(6))
                                UiStyleHelper.applyTabularNums(this)
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                        )
                    }
                }
            }

            val resolvedChangeKind = when {
                entryPeriodComparison != null -> when {
                    entryDayChange == null || entryDayChange.isCreditedSick -> DayShiftChangeKind.NONE
                    else -> entryDayChange.changeKind
                }
                entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.date in openChangeIndicators.removedByDate -> DayShiftChangeKind.REMOVED
                entry.shifts.isNotEmpty() && entry.date in openChangeIndicators.addedDates -> DayShiftChangeKind.ADDED
                entry.shifts.isNotEmpty() && entry.date in openChangeIndicators.modifiedDates -> DayShiftChangeKind.CHANGED
                else -> DayShiftChangeKind.NONE
            }
            if (resolvedChangeKind != DayShiftChangeKind.NONE &&
                !((showPastWeekComparison || showedPastPlannedOnlyLine) && resolvedChangeKind == DayShiftChangeKind.CHANGED)
            ) {
                val relDate = if (entryPeriodComparison != null) {
                    entryDayChange?.relatedMoveDate
                } else {
                    openChangeIndicators.relatedMoveDates[entry.date]
                }
                val relLabel = if (relDate != null) {
                    val relDow = ShiftDomainUtils.getWeekdaysShort(context)[relDate.dayOfWeek.value - 1]
                    "$relDow ${relDate.format(FMT_SHORT_DATE)}"
                } else {
                    ""
                }
                val chNote = when (resolvedChangeKind) {
                    DayShiftChangeKind.CHANGED -> {
                        val origPair = if (entryDayChange != null && entryDayChange.plannedStartText.isNotEmpty()) {
                            entryDayChange.plannedStartText to entryDayChange.plannedEndText
                        } else {
                            openChangeIndicators.modifiedPrevTimesByDate[entry.date]
                        }
                        if (origPair != null) {
                            DemoModeHelper.str(context, R.string.week_changed_from_orig, origPair.first, origPair.second)
                        } else {
                            ""
                        }
                    }
                    DayShiftChangeKind.REMOVED -> {
                        val remPair = if (entryDayChange != null && entryDayChange.plannedStartText.isNotEmpty()) {
                            entryDayChange.plannedStartText to entryDayChange.plannedEndText
                        } else {
                            openChangeIndicators.removedByDate[entry.date]
                        }
                        if (remPair != null) {
                            val base = DemoModeHelper.str(context, R.string.week_orig_removed, remPair.first, remPair.second)
                            if (relLabel.isNotEmpty()) "$base • → $relLabel" else base
                        } else {
                            ""
                        }
                    }
                    DayShiftChangeKind.ADDED -> {
                        val base = DemoModeHelper.str(context, R.string.ui_8ae24e96)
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
                            setTextColor(UiStyleHelper.parseColorCached(iFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                            setPadding(dp(10), dp(5), dp(10), dp(5))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }
            }

            for (absItem in untimedWeekAbsences) {
                addWeekAbsenceRow(absItem)
            }

            if (entry.comments.isNotEmpty()) {
                dayHasContent = true
                val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = (DemoModeHelper.str(context, R.string.ui_ab145813)) + entry.comments.joinToString("; ")
                        setTextColor(UiStyleHelper.parseColorCached(cFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            val dayDisplayRequests = (
                combinedMap[entry.date]
                    ?: getMemoryMonth(YearMonth.from(entry.date))?.first?.days?.get(entry.date)
                )?.requests.orEmpty()
            val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
                date = entry.date,
                displayRequests = dayDisplayRequests,
                cachedRequests = cachedUserRequests
            )
            mergedDayRequests.forEach { (reqTitle, matchedReq) ->
                dayHasContent = true
                val statusText = ShiftRequestsHelper.resolveStatusLabel(context, matchedReq)
                val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)
                val prefix = DemoModeHelper.str(context, R.string.ui_08f75b9d)
                val shownReqTitle = ShiftRequestsHelper.translateRequestTypeLabel(context, reqTitle)
                val displayText = if (statusText.isNotEmpty()) {
                    "$prefix$shownReqTitle$timeRangeText • $statusText"
                } else {
                    "$prefix$shownReqTitle$timeRangeText"
                }
                val (rBg, rBd, rFg) = when {
                    matchedReq == null -> UiStyleHelper.requestColors(context)
                    matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)
                    matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)
                    matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)
                    else -> UiStyleHelper.infoColors(context)
                }
                val editReqId = matchedReq?.id?.takeIf { it > 0 }
                val canEditReq = editReqId != null && onEditRequest != null
                dayCard.addView(
                    TextView(context).apply {
                        text = displayText
                        setTextColor(UiStyleHelper.parseColorCached(rFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = if (canEditReq) {
                            UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)
                        } else {
                            UiStyleHelper.hairlineBg(context, rBg, 8f, rBd)
                        }
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                        if (canEditReq && editReqId != null) {
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                onDismissForAction?.invoke()
                                onEditRequest?.invoke(editReqId)
                            }
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (!weekHasWorkOrAbsence && entry.otherRequests.isNotEmpty()) {
                dayHasContent = true
                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)
                val reqSub = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(0, dp(6), 0, 0)
                }
                if (entry.otherDepartmentTitle.isNotEmpty()) {
                    reqSub.addView(
                        TextView(context).apply {
                            text = entry.otherDepartmentTitle
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            setPadding(0, 0, 0, dp(4))
                        }
                    )
                }
                for (oReq in entry.otherRequests) {
                    val rRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            val blockReason = getNewRequestBlockReason(entry.date)
                            if (blockReason != null) {
                                Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            UiStyleHelper.performTickHaptic(it)
                            onBeforeReturnAction?.invoke()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                        }
                    }
                    rRow.addView(
                        TextView(context).apply {
                            text = oReq.typeName
                            setTextColor(UiStyleHelper.parseColorCached(rFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    rRow.addView(
                        TextView(context).apply {
                            text = oReq.count.toString()
                            setTextColor(UiStyleHelper.parseColorCached(rFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    reqSub.addView(
                        rRow,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                    )
                }
                dayCard.addView(reqSub)
            }

            if (existingPersonalNote.isNotEmpty()) {
                dayHasContent = true
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_prefix, existingPersonalNote)
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, wBg, 8f, strokeHex = wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            DayExtrasDialogs.showNoteEditorDialog(context, entry.date) {
                                renderCalendarGridIfChanged()
                                renderEntries(entries, entry.date, cachedUserRequests)
                            }
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (existingCompensation != null) {
                dayHasContent = true
                val enComp = DemoModeHelper.isEnglish(context)
                val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
                val amountStr = "+${ShiftAllowanceHelper.formatEuros(existingCompensation.amountEuros, enComp)}"
                val compText = if (existingCompensation.label.isNotEmpty()) {
                    "$amountStr • ${existingCompensation.label}"
                } else {
                    DemoModeHelper.str(context, R.string.day_comp_card_prefix, amountStr)
                }
                dayCard.addView(
                    TextView(context).apply {
                        text = compText
                        setTextColor(UiStyleHelper.parseColorCached(pFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, pBg, 8f, strokeHex = pBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            DayExtrasDialogs.showCompensationEditorDialog(context, entry.date) {
                                renderCalendarGridIfChanged()
                                renderEntries(entries, entry.date, cachedUserRequests)
                                if (ShiftAllowanceHelper.isSalaryEstimatesActive(context) && ShiftAllowanceHelper.isPaydayConfigured(context)) {
                                    val refreshAnchor = activeAnchor
                                    val wkMonRef = refreshAnchor.with(DayOfWeek.MONDAY)
                                    val wkSunRef = wkMonRef.plusDays(6)
                                    val baseMap = buildCombinedDayMap()
                                    scope.launch {
                                        val (freshPay, freshMap) = withContext(Dispatchers.IO) {
                                            computeWeekPaydayData(wkMonRef, wkSunRef, baseMap)
                                        }
                                        if (isActive() && activeAnchor == refreshAnchor) {
                                            renderEntries(entries, entry.date, cachedUserRequests, freshPay, freshMap)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            val hasWorkForMedal = entry.shifts.isNotEmpty() || incomingOvernightShifts.isNotEmpty()
            val entryMedal = if (showHolidays && hasWorkForMedal) {
                HolidayMedalHelper.getCachedMedalForDate(context, entry.date, hasWorkShift = true)
            } else {
                null
            }
            if (entryMedal != null) {
                dayHasContent = true
                dayCard.addView(
                    HolidayMedalHelper.createWeekMedalRow(context, entryMedal),
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (!hasPaydayChip && existingPersonalNote.isEmpty() && existingCompensation == null && incomingOvernightShifts.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_be5b76af)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, 0)
                    }
                )
            } else if (!dayHasContent) {
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_a638e01a)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, 0)
                    }
                )
            }

            itemsHost.addView(
                dayCard,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            )
        }

        if (targetView != null) {
            val focusCard = targetView
            listScroll.post {
                if (isActive()) {
                    val yPos = (focusCard.top - dp(8)).coerceAtLeast(0)
                    listScroll.scrollTo(0, yPos)
                    if (UiStyleHelper.areAnimationsEnabled(context)) {
                        val pulseDrawable = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = UiStyleHelper.dpF(context, 14f)
                            setColor(ColorUtils.setAlphaComponent(accentColor, 88))
                        }
                        focusCard.foreground = pulseDrawable
                        val focusPulseAnimator = ValueAnimator.ofInt(88, 0).apply {
                            duration = 850L
                            startDelay = 100L
                            interpolator = DecelerateInterpolator()
                            addUpdateListener { anim ->
                                if (!isActive()) {
                                    anim.cancel()
                                    return@addUpdateListener
                                }
                                pulseDrawable.setColor(ColorUtils.setAlphaComponent(accentColor, anim.animatedValue as Int))
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    focusCard.foreground = null
                                }

                                override fun onAnimationCancel(animation: Animator) {
                                    focusCard.foreground = null
                                }
                            })
                        }
                        focusPulseAnimator.start()
                    }
                }
            }
        }
    }

    fun loadWeek(targetAnchor: LocalDate, scrollToDate: LocalDate?, slideDirection: Int = 0) {
        activeAnchor = targetAnchor
        onWeekChanged?.invoke(targetAnchor)
        val wkMon = targetAnchor.with(DayOfWeek.MONDAY)
        val wkSun = wkMon.plusDays(6)
        val wkNum = wkMon.get(weekFields.weekOfWeekBasedYear())
        val wkPrefix = DemoModeHelper.str(context, R.string.week_prefix_short, wkNum)
        headerTitleTv.text = "$wkPrefix • ${wkMon.format(FMT_SHORT_DATE)}–${wkSun.format(FMT_DATE_SINGLE)}"

        itemsHost.removeAllViews()
        itemsHost.addView(
            ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(accentColor)
                setPadding(0, dp(24), 0, dp(24))
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )
        activeJob?.cancel()
        activeJob = scope.launch {
            val list = if (DemoModeHelper.isDemoEnabled(context)) {
                buildDemoWeekEntries(wkMon)
            } else {
                NumeronApiClient.fetchDayListEntries(context, targetAnchor)
            }
            val initialCombinedForPayday = buildCombinedDayMap()
            val (cachedUserRequests, paydayResult) = withContext(Dispatchers.IO) {
                NumeronCacheStore.saveNumeronComments(context, list)
                HolidayMedalHelper.preloadYears(context, listOf(wkMon.year, wkSun.year))
                val reqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
                val payRes = computeWeekPaydayData(wkMon, wkSun, initialCombinedForPayday)
                reqs to payRes
            }
            if (!DemoModeHelper.isDemoEnabled(context)) {
                mergeDayListAbsencesFromWeek(list)
            }
            if (isActive() && activeAnchor == targetAnchor) {
                renderEntries(list, scrollToDate, cachedUserRequests, paydayResult.first, paydayResult.second)
                if (slideDirection != 0) {
                    UiStyleHelper.animateHorizontalSlideIn(itemsHost, slideDirection)
                } else {
                    UiStyleHelper.animateFadeIn(itemsHost, 125L)
                }
            }
        }
    }
    reloadWeekAction = { target, scrollTo -> loadWeek(target, scrollTo) }

    btnEarlier.setOnClickListener {
        UiStyleHelper.performTickHaptic(it)
        loadWeek(activeAnchor.minusWeeks(1), scrollToDate = null, slideDirection = -1)
    }
    btnLater.setOnClickListener {
        UiStyleHelper.performTickHaptic(it)
        loadWeek(activeAnchor.plusWeeks(1), scrollToDate = null, slideDirection = 1)
    }

    onWeekSwipe = { dir ->
        val nextAnchor = if (dir > 0) activeAnchor.plusWeeks(1) else activeAnchor.minusWeeks(1)
        loadWeek(nextAnchor, scrollToDate = null, slideDirection = dir)
    }

    return EmbeddedWeekListHandle(
        rootView = root,
        listScrollView = listScroll,
        loadWeek = { target, scrollTo -> loadWeek(target, scrollTo) },
        cancel = {
            activeJob?.cancel()
            activeJob = null
        },
        getAnchor = { activeAnchor }
    )
}
