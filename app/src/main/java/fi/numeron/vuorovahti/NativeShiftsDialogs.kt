package fi.numeron.vuorovahti

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE
import fi.numeron.vuorovahti.NativeShiftsView.PeriodStats
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import android.content.Context
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import android.widget.ProgressBar
import android.text.TextUtils
import android.content.res.ColorStateList

internal data class PeriodPanelData(
    val start: LocalDate,
    val end: LocalDate,
    val stats: PeriodStats,
    val balance: PeriodBalanceResult?
)

internal fun NativeShiftsView.showPeriodSummaryDialog(
    periodStart: LocalDate,
    periodEnd: LocalDate,
    stats: PeriodStats,
    periodBalance: PeriodBalanceResult?,
    combinedMap: Map<LocalDate, CalendarDisplayDay>,
    onDismissReturn: (() -> Unit)? = null
) {
    var navigatingToChild = false
    var returnedToParent = false
    var dialogDismissed = false
    var otherReqFetchJob: Job? = null
    var periodNavJob: Job? = null
    var dialogRef: android.app.Dialog? = null

    var activeStart = periodStart
    var activeEnd = periodEnd
    var activeStats = stats
    var activeBalance = periodBalance
    val workingMap = LinkedHashMap<LocalDate, CalendarDisplayDay>(combinedMap)
    val loadedMonthKeys = HashSet<String>().apply {
        if (currentMonthLoaded) add(displayedMonth.toString())
        addAll(adjacentLoadedMonths)
    }

    val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

    val outerRoot = LinearLayout(context).apply {
        orientation = VERTICAL
    }
    val navRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(4))
    }
    val navTitleTv = TextView(context).apply {
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, Typeface.BOLD)
        isAllCaps = true
        letterSpacing = 0.05f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        UiStyleHelper.applyTabularNums(this)
    }
    val contentHost = LinearLayout(context).apply {
        orientation = VERTICAL
    }

    lateinit var navigatePeriod: (Int) -> Unit

    val btnPrevPeriod = UiStyleHelper.createSheetNavArrowButton(context, "◀") {
        UiStyleHelper.performTickHaptic(it)
        navigatePeriod(-1)
    }
    val btnNextPeriod = UiStyleHelper.createSheetNavArrowButton(context, "▶") {
        UiStyleHelper.performTickHaptic(it)
        navigatePeriod(1)
    }
    navRow.addView(btnPrevPeriod, LayoutParams(dp(38), dp(32)))
    navRow.addView(navTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
        marginStart = dp(8)
        marginEnd = dp(8)
    })
    navRow.addView(btnNextPeriod, LayoutParams(dp(38), dp(32)))
    outerRoot.addView(navRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.72f)
        .toInt()
        .coerceAtLeast(dp(280))
    val periodScroll = UiStyleHelper.createMaxHeightScrollView(context, maxScrollH, contentHost)
    val swipeHost = UiStyleHelper.HorizontalSwipeFrameLayout(context) { dir ->
        navigatePeriod(dir)
        true
    }
    swipeHost.addView(
        UiStyleHelper.wrapScrollWithTopEdgeFade(context, periodScroll),
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    )
    outerRoot.addView(swipeHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    fun renderActivePeriod(slideDir: Int) {
        otherReqFetchJob?.cancel()
        otherReqFetchJob = null
        val pNum = resolvePeriodNumbering(activeStart, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
        val fullRange = "${activeStart.format(FMT_DATE_SINGLE)} – ${activeEnd.format(FMT_DATE_SINGLE)}"
        navTitleTv.text = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, fullRange)

        val built = buildPeriodSummaryContent(
            periodStart = activeStart,
            periodEnd = activeEnd,
            stats = activeStats,
            periodBalance = activeBalance,
            combinedMap = workingMap,
            isDocked = false,
            loadedMonthsOverride = loadedMonthKeys,
            onCloseOrNavigate = { dialogRef?.dismiss() },
            isStillActive = { !dialogDismissed && dialogRef?.isShowing == true },
            onJobCreated = { otherReqFetchJob = it },
            onRefreshParent = { renderCalendarGridIfChanged(forceRender = true) },
            onBeforeChildNavigation = {
                navigatingToChild = true
                dialogRef?.dismiss()
            },
            onReturnAfterChild = {
                showPeriodSummaryDialog(activeStart, activeEnd, activeStats, activeBalance, workingMap, onDismissReturn)
            }
        )
        if (built.childCount > 0 && built.getChildAt(0) is TextView) {
            built.getChildAt(0).visibility = View.GONE
        }
        contentHost.removeAllViews()
        contentHost.addView(built, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        periodScroll.scrollTo(0, 0)
        if (slideDir != 0 && animEnabled) {
            contentHost.animate().cancel()
            contentHost.translationX = dp(24 * slideDir).toFloat()
            contentHost.alpha = 0.72f
            contentHost.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(150L)
                .start()
        }
    }

    navigatePeriod = { dir ->
        periodNavJob?.cancel()
        activeStart = activeStart.plusDays(dir * 21L)
        activeEnd = activeStart.plusDays(20L)
        val reqStart = activeStart
        val reqEnd = activeEnd
        val appCtx = context.applicationContext
        val balanceEnabled = PeriodBalanceManager.isEnabled(appCtx) && !DemoModeHelper.isDemoEnabled(appCtx)

        val startYm = YearMonth.from(reqStart)
        val endYm = YearMonth.from(reqEnd)
        val neededMonths = if (startYm == endYm) listOf(startYm) else listOf(startYm, endYm)
        val missingMonths = neededMonths.filter { it.toString() !in loadedMonthKeys }
        if (missingMonths.isEmpty()) {
            activeStats = computePeriodStats(reqStart, reqEnd, workingMap)
            activeBalance = if (balanceEnabled) {
                PeriodBalanceManager.computePeriodBalance(
                    context = appCtx,
                    periodStart = reqStart,
                    periodEnd = reqEnd,
                    combinedDayMap = workingMap,
                    availableMonths = loadedMonthKeys
                )
            } else {
                null
            }
            renderActivePeriod(dir)
        } else {
            periodNavJob = scope.launch {
                val loadedPairs = withContext(Dispatchers.IO) {
                    val isDemo = DemoModeHelper.isDemoEnabled(appCtx)
                    val demoShifts = lazy { DemoModeHelper.generateDemoWorkShifts(appCtx) }
                    val fallbackShifts = lazy { CalendarSyncHelper.loadCachedShifts(appCtx).orEmpty() }
                    missingMonths.map { ym ->
                        ym to YearDataLoader.loadMonthDetailed(appCtx, ym.year, ym.monthValue, isDemo, demoShifts, fallbackShifts)
                    }
                }
                if (dialogRef?.isShowing != true || activeStart != reqStart) return@launch
                for ((ym, res) in loadedPairs) {
                    res.data?.days?.let { workingMap.putAll(it) }
                    if (res.hasPrimarySource || (res.data != null && res.data.days.isNotEmpty())) {
                        loadedMonthKeys.add(ym.toString())
                    }
                }
                activeStats = computePeriodStats(reqStart, reqEnd, workingMap)
                activeBalance = if (balanceEnabled) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = appCtx,
                        periodStart = reqStart,
                        periodEnd = reqEnd,
                        combinedDayMap = workingMap,
                        availableMonths = loadedMonthKeys
                    )
                } else {
                    null
                }
                renderActivePeriod(dir)
            }
        }
    }

    val dialog = UiStyleHelper.createBottomSheetDialog(
        context = context,
        contentView = outerRoot,
        wrapInScrollView = false,
        dragHeaderExtraPx = dp(48),
        canChildScrollUp = { periodScroll.scrollY > 0 || periodScroll.canScrollVertically(-1) }
    )
    dialogRef = dialog

    fun returnOnce() {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }
    dialog.setOnDismissListener {
        dialogDismissed = true
        otherReqFetchJob?.cancel()
        otherReqFetchJob = null
        periodNavJob?.cancel()
        periodNavJob = null
        if (!navigatingToChild) {
            returnOnce()
        }
    }

    outerRoot.addView(
        createDialogCloseButton {
            navigatingToChild = false
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(6)
            marginStart = dp(20)
            marginEnd = dp(20)
            bottomMargin = dp(6)
        }
    )
    dialog.show()
    renderActivePeriod(slideDir = 0)
}

internal fun NativeShiftsView.showDayQuickActionsDialog(date: LocalDate) {
    val en = DemoModeHelper.isEnglish(context)
    val existingNote = DayNotesManager.getNote(context, date)
    val existingComp = DayNotesManager.getCompensation(context, date)
    val blockReason = getNewRequestBlockReason(date)
    val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    val altBg = UiStyleHelper.cardAltHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
    val dow = weekdaysShort[date.dayOfWeek.value - 1]

    val qRoot = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(6), dp(20), dp(10))
    }
    qRoot.addView(
        TextView(context).apply {
            text = "$dow ${date.format(FMT_DATE_SINGLE)} • ${DemoModeHelper.str(context, R.string.day_quick_actions_title)}"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
    )

    val qDialog = UiStyleHelper.createBottomSheetDialog(context, qRoot)

    fun addQuickRow(title: String, sub: String, dotHex: String, enabled: Boolean = true, onPick: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            alpha = if (enabled) 1f else 0.55f
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                qDialog.dismiss()
                onPick()
            }
        }
        row.addView(
            View(context).apply { background = UiStyleHelper.ovalBg(dotHex) },
            LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(12) }
        )
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        col.addView(
            TextView(context).apply {
                text = title
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        col.addView(
            TextView(context).apply {
                text = sub
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
        )
        row.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        qRoot.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
    }

    addQuickRow(
        title = DemoModeHelper.str(
            context,
            if (existingNote.isNotEmpty()) R.string.day_add_opt_note_edit else R.string.day_add_opt_note
        ),
        sub = if (existingNote.isNotEmpty()) existingNote else DemoModeHelper.str(context, R.string.day_add_opt_note_sub),
        dotHex = UiStyleHelper.commentDotHex(context)
    ) {
        DayExtrasDialogs.showNoteEditorDialog(context, date) {
            renderCalendarGridIfChanged(forceRender = true)
        }
    }

    addQuickRow(
        title = DemoModeHelper.str(
            context,
            if (existingComp != null) R.string.day_add_opt_comp_edit else R.string.day_add_opt_comp
        ),
        sub = if (existingComp != null) {
            val amtStr = ShiftAllowanceHelper.formatEuros(existingComp.amountEuros, en)
            if (existingComp.label.isNotBlank()) "$amtStr • ${existingComp.label}" else amtStr
        } else {
            DemoModeHelper.str(context, R.string.day_add_opt_comp_sub)
        },
        dotHex = UiStyleHelper.compensationDotHex(context)
    ) {
        DayExtrasDialogs.showCompensationEditorDialog(context, date) {
            renderCalendarGridIfChanged(forceRender = true)
        }
    }

    addQuickRow(
        title = DemoModeHelper.str(context, R.string.day_quick_opt_request),
        sub = blockReason ?: DemoModeHelper.str(context, R.string.day_quick_opt_request_sub),
        dotHex = UiStyleHelper.requestColors(context).third,
        enabled = blockReason == null
    ) {
        if (blockReason != null) {
            Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
        } else {
            val reqView = MainActivity.findIn(context)?.ensureNativeRequestsViewForRequest()
            if (reqView != null) {
                reqView.openRequestFormSheet(
                    requestId = null,
                    preselectedDate = date,
                    preselectedTypeId = null
                )
            } else {
                openTargetFromRequest(date) {}
            }
        }
    }

    qRoot.addView(
        UiStyleHelper.createSheetCloseButton(context, qDialog),
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(2) }
    )
    qDialog.show()
}

internal fun NativeShiftsView.buildPeriodSummaryContent(
    periodStart: LocalDate,
    periodEnd: LocalDate,
    stats: PeriodStats,
    periodBalance: PeriodBalanceResult?,
    combinedMap: Map<LocalDate, CalendarDisplayDay>,
    isDocked: Boolean = false,
    loadedMonthsOverride: Set<String>? = null,
    onCloseOrNavigate: (() -> Unit)? = null,
    isStillActive: () -> Boolean = { true },
    onJobCreated: ((Job) -> Unit)? = null,
    onRefreshParent: (() -> Unit)? = null,
    onBeforeChildNavigation: (() -> Unit)? = null,
    onReturnAfterChild: (() -> Unit)? = null
): LinearLayout {
    val en = DemoModeHelper.isEnglish(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        if (isDocked) {
            setPadding(dp(14), dp(12), dp(14), dp(14))
        } else {
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
    }

    val pNum = resolvePeriodNumbering(periodStart, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
    val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
    val cardTitleText = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, fullRange)
    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(12))
            UiStyleHelper.applyTabularNums(this)
        }
    )

    val summaryBox = LinearLayout(context).apply {
        orientation = VERTICAL
        background = UiStyleHelper.hairlineBg(context, altBg, 14f)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    if (stats.shiftCount > 0) {
        val hoursStr = ScheduleShareHelper.formatHours(stats.totalMinutes, en)
        val word = DemoModeHelper.str(context, if (stats.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        summaryBox.addView(
            TextView(context).apply {
                text = "${stats.shiftCount} $word  •  $hoursStr h"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        val breakdown = formatShiftBreakdown(stats.morningCount, stats.eveningCount, stats.nightCount)
        if (breakdown.isNotEmpty()) {
            summaryBox.addView(
                TextView(context).apply {
                    text = breakdown
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setPadding(0, dp(4), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
    } else {
        summaryBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_9829ac52)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
        )
    }
    val periodWeekdayHolidays = ShiftSummaryCardsHelper.collectWeekdayHolidays(context, periodStart, periodEnd)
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
    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
    if (periodDeadline != null) {
        val today = LocalDate.now()
        if (!today.isAfter(periodDeadline.deadlineDate)) {
            val dlDateStr = periodDeadline.deadlineDate.format(FMT_DATE_SINGLE)
            val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
            val dlText = if (daysLeft == 0L) {
                DemoModeHelper.str(context, R.string.req_deadline_today, dlDateStr)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_days_left, dlDateStr, daysLeft)
            }
            val dlColorHex = if (daysLeft <= 3L) {
                UiStyleHelper.warningIconHex(context)
            } else {
                UiStyleHelper.accentHex(context)
            }
            summaryBox.addView(
                TextView(context).apply {
                    text = dlText
                    setTextColor(UiStyleHelper.parseColorCached(dlColorHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, dp(6), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
    }
    var reloadAllowCardFn: (() -> Unit)? = null
    var reloadVacCardFn: (() -> Unit)? = null
    var refreshWorkPctPillFn: (() -> Unit)? = null
    if (ShiftAllowanceHelper.hasMonthlySalaryForDate(context, periodEnd)) {
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)
        val warnFgColor = UiStyleHelper.parseColorCached(wFg)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val availMonthsForMismatch = loadedMonthsOverride ?: LinkedHashSet<String>().apply {
            if (currentMonthLoaded) add(displayedMonth.toString())
            addAll(adjacentLoadedMonths)
        }
        var currentMismatch: PeriodWorkPercentMismatch? = null

        val workPctRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        val workPctTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        val tvWorkPctLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        val tvWorkPctHint = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, 0)
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        workPctTextCol.addView(tvWorkPctLabel)
        workPctTextCol.addView(tvWorkPctHint)
        val tvWorkPctAction = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.period_work_pct_change_btn)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        workPctRow.addView(workPctTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        workPctRow.addView(tvWorkPctAction)

        fun refreshWorkPctRow() {
            val ov = ShiftAllowanceHelper.getPeriodWorkPercentOverride(context, periodStart)
            val resolved = ov ?: ShiftAllowanceHelper.resolveBaseWorkTimePercentForDate(context, periodStart)
            val mismatch = if (stats.shiftCount > 0) {
                ShiftAllowanceHelper.detectPeriodWorkPercentMismatch(
                    context = context,
                    periodStart = periodStart,
                    periodEnd = periodEnd,
                    totalWorkedMinutes = stats.totalMinutes,
                    dayMap = combinedMap,
                    periodBalance = periodBalance,
                    availableMonths = availMonthsForMismatch.takeIf { it.isNotEmpty() }
                )
            } else {
                null
            }
            currentMismatch = mismatch
            if (ov != null) {
                tvWorkPctLabel.text = DemoModeHelper.str(context, R.string.period_work_pct_pill_override, resolved)
                tvWorkPctLabel.setTextColor(infoFgColor)
                tvWorkPctHint.visibility = View.GONE
                workPctRow.background = UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                tvWorkPctAction.setTextColor(infoFgColor)
            } else if (mismatch != null) {
                tvWorkPctLabel.text = DemoModeHelper.str(context, R.string.period_work_pct_pill_default, resolved)
                tvWorkPctLabel.setTextColor(warnFgColor)
                tvWorkPctHint.text = DemoModeHelper.str(
                    context,
                    R.string.period_work_pct_dialog_mismatch_sub,
                    ScheduleShareHelper.formatHours(mismatch.actualMinutes, en),
                    mismatch.suggestedPercent
                )
                tvWorkPctHint.setTextColor(warnFgColor)
                tvWorkPctHint.visibility = View.VISIBLE
                workPctRow.background = UiStyleHelper.rippleHairlineBg(context, wBg, 9f, strokeHex = wBd)
                tvWorkPctAction.setTextColor(warnFgColor)
            } else {
                tvWorkPctLabel.text = DemoModeHelper.str(context, R.string.period_work_pct_pill_default, resolved)
                tvWorkPctLabel.setTextColor(secondaryColor)
                tvWorkPctHint.visibility = View.GONE
                workPctRow.background = UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                tvWorkPctAction.setTextColor(accentColor)
            }
            workPctRow.visibility = if (ShiftAllowanceHelper.hasMonthlySalaryForDate(context, periodEnd)) View.VISIBLE else View.GONE
        }
        refreshWorkPctPillFn = ::refreshWorkPctRow
        refreshWorkPctRow()

        workPctRow.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            ShiftSummaryCardsHelper.showPeriodWorkPercentDialog(
                context = context,
                periodLabel = cardTitleText,
                periodStart = periodStart,
                suggestedPercent = currentMismatch?.suggestedPercent
            ) {
                refreshWorkPctRow()
                reloadAllowCardFn?.invoke()
                reloadVacCardFn?.invoke()
                onRefreshParent?.invoke()
            }
        }
        summaryBox.addView(
            workPctRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        )
    }

    root.addView(
        summaryBox,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
    )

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
    }

    val isPastWithoutBaseline = periodBalance == null && periodEnd.isBefore(LocalDate.now())
    if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context) && !isPastWithoutBaseline) {
        val balBox = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        if (periodBalance != null) {
            val planH = ShiftDomainUtils.formatHoursDecimal(periodBalance.plannedMinutes, en)
            val effH = ShiftDomainUtils.formatHoursDecimal(periodBalance.effectiveMinutes, en)
            val diffExact = PeriodBalanceManager.formatSignedExact(context, periodBalance.diffMinutes)
            val diffColor = when {
                periodBalance.diffMinutes > 0 -> UiStyleHelper.positiveTextHex(context)
                periodBalance.diffMinutes < 0 -> UiStyleHelper.negativeTextHex(context)
                else -> UiStyleHelper.textSecondaryHex(context)
            }

            balBox.addView(
                TextView(context).apply {
                    val frozenTag = if (periodBalance.isFrozenSummary) (DemoModeHelper.str(context, R.string.ui_8bc33fe1)) else ""
                    text = DemoModeHelper.str(context, R.string.period_balance_title, diffExact) + frozenTag
                    setTextColor(UiStyleHelper.parseColorCached(diffColor))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val sickNote = if (periodBalance.creditedSickDays > 0) {
                val sickH = ShiftDomainUtils.formatHoursDecimal(periodBalance.creditedSickMinutes, en)
                DemoModeHelper.str(context, R.string.period_balance_sick_note, periodBalance.creditedSickDays, sickH)
            } else {
                ""
            }
            balBox.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_balance_detail, planH, effH, sickNote)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(4), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            periodBalance.capturedMidPeriodDate?.let { capDate ->
                balBox.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            R.string.period_balance_mid_capture_note,
                            capDate.format(FMT_SHORT_DATE)
                        )
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            val balActions = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            fun showBalanceConfirmDialog(isRemove: Boolean) {
                UiStyleHelper.showConfirmBottomSheet(
                    context = context,
                    header = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_cd7983f8)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_f4804d6a)
                    },
                    message = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_949e0355)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_5a92e504)
                    },
                    positiveLabel = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_c97714bb)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_23e7274c)
                    },
                    style = if (isRemove) UiStyleHelper.ConfirmStyle.DANGER else UiStyleHelper.ConfirmStyle.ACCENT,
                    onPositive = {
                        if (isRemove) {
                            PeriodBalanceManager.removeBaseline(context, periodStart)
                            onCloseOrNavigate?.invoke()
                            onRefreshParent?.let { cb -> post { if (isAttachedToWindow) cb() } }
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_55e9c185),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            onCloseOrNavigate?.invoke()
                            onRefreshParent?.let { cb -> post { if (isAttachedToWindow) cb() } }
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_b05daec9),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }

            val btnResetBase = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_2d6c7cd3)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                minHeight = 0
                minimumHeight = dp(36)
                setOnClickListener { showBalanceConfirmDialog(isRemove = false) }
            }
            val btnClearBase = Button(context).apply {
                val (_, _, negFg) = UiStyleHelper.negativeColors(context)
                text = DemoModeHelper.str(context, R.string.ui_00da0f83)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.dangerOutlineButtonBg(context, 10f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                minHeight = 0
                minimumHeight = dp(36)
                setOnClickListener { showBalanceConfirmDialog(isRemove = true) }
            }
            balActions.addView(btnResetBase, LayoutParams(0, dp(36), 1.3f).apply { marginEnd = dp(8) })
            balActions.addView(btnClearBase, LayoutParams(0, dp(36), 1f))
            balBox.addView(balActions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            val isFuture = periodStart.isAfter(LocalDate.now())
            balBox.addView(
                TextView(context).apply {
                    text = if (isFuture) {
                        DemoModeHelper.str(context, R.string.ui_37c91299)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_63619efe)
                    }
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            if (stats.shiftCount > 0) {
                val btnStartNow = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_21efdda2)
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    minHeight = 0
                    minimumHeight = dp(38)
                    setOnClickListener {
                        if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            onCloseOrNavigate?.invoke()
                            onRefreshParent?.let { cb -> post { if (isAttachedToWindow) cb() } }
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_2df31d8a),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                balBox.addView(
                    btnStartNow,
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(38)).apply {
                        topMargin = dp(8)
                    }
                )
            }
        }

        root.addView(
            balBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )
    }

    // SOTE-TES haittatyölisäerittely ja ylityöarvio 3 viikon jaksolta
    val periodAllow = ShiftAllowanceHelper.computeRangeAllowances(context, periodStart, periodEnd, combinedMap)
    if (periodAllow.shiftCount > 0) {
        val allowBoxHost = LinearLayout(context).apply { orientation = VERTICAL }
        fun populateAllowHost() {
            allowBoxHost.removeAllViews()
            val freshPeriodAllow = ShiftAllowanceHelper.computeRangeAllowances(context, periodStart, periodEnd, combinedMap)
            val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(
                context = context,
                summary = freshPeriodAllow,
                referenceDate = periodEnd,
                rangeStart = periodStart,
                rangeEnd = periodEnd,
                dayMap = combinedMap,
                periodBalance = periodBalance,
                onSalaryChanged = {
                    refreshWorkPctPillFn?.invoke()
                    reloadVacCardFn?.invoke()
                    onRefreshParent?.invoke()
                },
                periodLabel = cardTitleText,
                periodTag = "${pNum.number}/${pNum.year}"
            )
            allowBoxHost.addView(
                allowBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }
        reloadAllowCardFn = ::populateAllowHost
        populateAllowHost()
        root.addView(
            allowBoxHost,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )
    }

    val periodVacCount = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(periodStart, periodEnd, combinedMap).size
    if (periodVacCount > 0 && ShiftAllowanceHelper.hasMonthlySalaryForDate(context, periodEnd)) {
        val periodVacHost = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        root.addView(periodVacHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val appCtxVac = context.applicationContext
        fun loadPeriodVacCard() {
            scope.launch {
                val est = withContext(Dispatchers.IO) {
                    YearlyReportExtrasHelper.computeRangeVacationPayEstimate(
                        context = appCtxVac,
                        rangeStart = periodStart,
                        rangeEnd = periodEnd,
                        dayMap = combinedMap
                    )
                }
                if (!isStillActive()) return@launch
                periodVacHost.removeAllViews()
                val card = ShiftSummaryCardsHelper.buildRangeVacationCardView(
                    context = context,
                    vacEst = est,
                    rangeEnd = periodEnd,
                    showHolidayBonus = false,
                    showEditButton = periodAllow.shiftCount <= 0,
                    onEditSalary = {
                        refreshWorkPctPillFn?.invoke()
                        reloadAllowCardFn?.invoke()
                        loadPeriodVacCard()
                        onRefreshParent?.invoke()
                    }
                )
                if (card != null) {
                    periodVacHost.addView(
                        card,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(10)
                        }
                    )
                    periodVacHost.visibility = View.VISIBLE
                } else {
                    periodVacHost.visibility = View.GONE
                }
            }
        }
        reloadVacCardFn = ::loadPeriodVacCard
        periodVacHost.post {
            if (isStillActive()) {
                loadPeriodVacCard()
            }
        }
    }

    val periodReqBox = ShiftSummaryCardsHelper.buildRequestsSummaryCardView(
        context = context,
        rangeStart = periodStart,
        rangeEnd = periodEnd,
        combinedMap = combinedMap,
        onRequestClick = { reqStart, _ ->
            onBeforeChildNavigation?.invoke()
            openTargetFromRequest(reqStart) {
                onReturnAfterChild?.invoke()
            }
        }
    )
    if (periodReqBox != null) {
        root.addView(
            periodReqBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )
    }

    val isUnpublishedUpcomingPeriod = stats.shiftCount == 0 && !periodEnd.isBefore(LocalDate.now())
    val canCheckPeriodConflicts = isUnpublishedUpcomingPeriod && CalendarSyncHelper.isConflictCheckEnabled(context)
    val periodConflictHost = if (canCheckPeriodConflicts) {
        LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }.also { host ->
            root.addView(
                host,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }
    } else {
        null
    }

    val canLoadOtherRequests = isUnpublishedUpcomingPeriod &&
        (DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank())

    var needOtherReqAsyncFetch = false
    var bindOtherRequestsCallback: ((PeriodOtherRequestsSummary?) -> Unit)? = null

    if (canLoadOtherRequests) {
        val otherReqHost = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val trackBgHex = UiStyleHelper.hairlineHex(context)
        val showHolidaysPref = context.numeronPrefs().getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)

        fun bindOtherRequestsCard(summary: PeriodOtherRequestsSummary?) {
            otherReqHost.removeAllViews()
            if (summary == null) {
                otherReqHost.visibility = View.GONE
                return
            }
            otherReqHost.visibility = View.VISIBLE

            val headerRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(if (summary.days.isEmpty()) 4 else 8))
            }
            headerRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.06f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            if (summary.days.isNotEmpty()) {
                val (iBg, iBd, iFg) = UiStyleHelper.requestColors(context)
                headerRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.period_other_req_days_pill, summary.days.size)
                        setTextColor(UiStyleHelper.parseColorCached(iFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, iBg, 99f, iBd)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            otherReqHost.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (summary.days.isEmpty()) {
                otherReqHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.period_other_req_empty)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    }
                )
                return
            }

            val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
            val reqColors = UiStyleHelper.requestColors(context)
            val warnColors = UiStyleHelper.warningColors(context)
            val negColors = UiStyleHelper.negativeColors(context)
            val maxCount = summary.days.maxOf { it.totalCount }.coerceAtLeast(1)
            val avgCount = summary.days.map { it.totalCount }.average()

            for (dayItem in summary.days) {
                val isBusy = dayItem.totalCount >= 5 ||
                    (summary.days.size >= 3 && dayItem.totalCount >= 4 && dayItem.totalCount >= avgCount * 1.55)
                val isElevated = !isBusy && dayItem.totalCount >= 3
                val (rowBg, rowBd, rowFg) = when {
                    isBusy -> negColors
                    isElevated -> warnColors
                    else -> reqColors
                }
                val rowFgColor = UiStyleHelper.parseColorCached(rowFg)

                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, rowBg, 10f, strokeHex = rowBd)
                    setPadding(dp(10), dp(7), dp(8), dp(7))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onBeforeChildNavigation?.invoke()
                        openTargetFromRequest(dayItem.date) {
                            onReturnAfterChild?.invoke()
                        }
                    }
                }

                val dow = weekdaysShort[dayItem.date.dayOfWeek.value - 1]
                val holName = if (showHolidaysPref) FinnishHolidays.getHolidayName(context, dayItem.date) else null
                val dateLabel = if (!holName.isNullOrBlank()) {
                    "$dow ${dayItem.date.format(FMT_SHORT_DATE)} • $holName"
                } else {
                    "$dow ${dayItem.date.format(FMT_SHORT_DATE)}"
                }
                row.addView(
                    TextView(context).apply {
                        text = dateLabel
                        setTextColor(rowFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                )

                // Suhteellinen ruuhkapalkki (kun maksimi >= 2)
                if (maxCount >= 2) {
                    val ratio = (dayItem.totalCount.toFloat() / maxCount.toFloat()).coerceIn(0.18f, 1f)
                    val rest = (1f - ratio).coerceAtLeast(0f)
                    val meter = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        background = UiStyleHelper.roundedBg(context, trackBgHex, UiStyleHelper.transparentHex(), 99f, 0)
                    }
                    meter.addView(
                        View(context).apply {
                            background = UiStyleHelper.roundedBg(context, rowFg, UiStyleHelper.transparentHex(), 99f, 0)
                        },
                        LayoutParams(0, LayoutParams.MATCH_PARENT, ratio)
                    )
                    if (rest > 0f) {
                        meter.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, rest))
                    }
                    row.addView(
                        meter,
                        LayoutParams(dp(34), dp(4)).apply {
                            marginEnd = dp(8)
                        }
                    )
                }

                val countLabel = if (dayItem.totalCount == 1) {
                    DemoModeHelper.str(context, R.string.period_other_req_count_one)
                } else {
                    DemoModeHelper.str(context, R.string.period_other_req_count_many, dayItem.totalCount)
                }
                val rightLabel = if (isBusy) {
                    "$countLabel • ${DemoModeHelper.str(context, R.string.period_other_req_busy_tag)}"
                } else {
                    countLabel
                }
                row.addView(
                    TextView(context).apply {
                        text = rightLabel
                        setTextColor(rowFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, rowFg))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(16), dp(16)).apply {
                        marginStart = dp(4)
                    }
                )

                otherReqHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                )
            }

        }

        val cachedOther = NumeronApiClient.getCachedPeriodOtherRequests(context, periodStart, periodEnd)
        if (cachedOther != null) {
            bindOtherRequestsCard(cachedOther)
        } else {
            // Kompakti latausrivi kunnes 3 viikon tiedot on haettu taustalla
            val loadRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            loadRow.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                },
                LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
            )
            loadRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_loading)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
            )
            otherReqHost.addView(loadRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            needOtherReqAsyncFetch = true
            bindOtherRequestsCallback = ::bindOtherRequestsCard
        }

        root.addView(
            otherReqHost,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

    if (needOtherReqAsyncFetch || periodConflictHost != null) {
        val appCtxPeriod = context.applicationContext
        val periodAsyncJob = scope.launch {
            if (needOtherReqAsyncFetch) {
                launch {
                    val fetched = NumeronApiClient.fetchPeriodOtherRequests(context, periodStart, periodEnd)
                    if (isStillActive()) {
                        bindOtherRequestsCallback?.invoke(fetched)
                    }
                }
            }
            if (periodConflictHost != null) {
                launch conflictJob@{
                    val summary = NativeBulletinsSheet.loadPeriodConflictsSummary(
                        appCtx = appCtxPeriod,
                        rangeStart = periodStart,
                        rangeEnd = periodEnd
                    )
                    if (!isStillActive() || summary.conflicts.isEmpty()) return@conflictJob
                    periodConflictHost.removeAllViews()
                    val card = NativeBulletinsSheet.buildPeriodConflictsCardView(
                        context = context,
                        summary = summary,
                        onConflictClick = { ev, existingReq ->
                            if (!isDocked) onBeforeChildNavigation?.invoke()
                            val reqView = (context as? MainActivity)?.ensureNativeRequestsViewForRequest()
                            if (reqView != null) {
                                reqView.openRequestFormSheet(
                                    requestId = existingReq?.id?.takeIf { id -> id > 0 },
                                    preselectedDate = ev.date,
                                    preselectedTypeId = null
                                )
                            } else {
                                openTargetFromRequest(ev.date) {
                                    onReturnAfterChild?.invoke()
                                }
                            }
                        }
                    )
                    periodConflictHost.addView(
                        card,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(12)
                        }
                    )
                    periodConflictHost.visibility = View.VISIBLE
                }
            }
        }
        onJobCreated?.invoke(periodAsyncJob)
    }

    if (stats.shiftCount > 0) {
        val shareRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnShareImg = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_11049dad)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                if (!isDocked) onCloseOrNavigate?.invoke()
                ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = true)
            }
        }
        val btnShareTxt = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5405c6fd)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                if (!isDocked) onCloseOrNavigate?.invoke()
                ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = false)
            }
        }
        shareRow.addView(btnShareImg, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        shareRow.addView(btnShareTxt, LayoutParams(0, dp(44), 1f))
        root.addView(shareRow)
    }

    return root
}

internal fun NativeShiftsView.updateDockedPeriodDetail(
    data: PeriodPanelData,
    combinedMap: Map<LocalDate, CalendarDisplayDay>
) {
    val host = detailPaneCard ?: return
    detailOtherReqJob?.cancel()
    detailOtherReqJob = null
    val targetStart = data.start
    val samePeriod = (host.tag == targetStart)
    host.tag = targetStart
    host.removeAllViews()
    val content = buildPeriodSummaryContent(
        periodStart = data.start,
        periodEnd = data.end,
        stats = data.stats,
        periodBalance = data.balance,
        combinedMap = combinedMap,
        isDocked = true,
        onCloseOrNavigate = null,
        isStillActive = { detailPaneCard != null && selectedPeriodStart == targetStart && isAttachedToWindow },
        onJobCreated = { job -> detailOtherReqJob = job },
        onRefreshParent = { renderCalendarGridIfChanged(forceRender = true) },
        onBeforeChildNavigation = null,
        onReturnAfterChild = { renderCalendarGridIfChanged(forceRender = true) }
    )
    host.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    if (!samePeriod) {
        detailPaneScroll?.scrollTo(0, 0)
    }
}

internal fun NativeShiftsView.getNewRequestBlockReason(targetDate: LocalDate): String? =
    ShiftDomainUtils.getNewRequestBlockReason(context, targetDate)

internal fun normalizeShiftCompareTime(raw: String): String {
    val clean = raw.trim().replace('.', ':')
    val parts = clean.split(":")
    return if (parts.size == 2) {
        val h = parts[0].toIntOrNull()
        if (h != null) "$h:${parts[1]}" else clean
    } else {
        clean
    }
}

internal fun formatShiftDurationExact(context: Context, minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
        h > 0 -> DemoModeHelper.str(context, R.string.dur_h, h)
        else -> DemoModeHelper.str(context, R.string.dur_m, m)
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

internal fun NativeShiftsView.showMonthJumpDialog() {
    val shortNames = NativeShiftsView.getMonthsShort(context)
    var selectedYear = displayedMonth.year
    val realNow = YearMonth.now()
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }

    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_994ab9b1)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
    )

    val yearRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiStyleHelper.hairlineBg(context, altBg, 14f)
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }

    val yearLabel = TextView(context).apply {
        text = selectedYear.toString()
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        UiStyleHelper.applyTabularNums(this)
    }

    val gridHost = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(0, dp(12), 0, dp(12))
    }

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    fun renderMonths() {
        yearLabel.text = selectedYear.toString()
        gridHost.removeAllViews()
        for (r in 0..3) {
            val mRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
            }
            for (c in 0..2) {
                val mVal = r * 3 + c + 1
                val isSelected = (selectedYear == displayedMonth.year && mVal == displayedMonth.monthValue)
                val isCurrent = (selectedYear == realNow.year && mVal == realNow.monthValue)
                val btn = Button(context).apply {
                    text = shortNames[mVal - 1]
                    isAllCaps = false
                    setTextColor(if (isSelected) UiStyleHelper.onAccentColor() else UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = if (isSelected) {
                        UiStyleHelper.primaryButtonBg(context, 10f)
                    } else if (isCurrent) {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 10f, strokeHex = UiStyleHelper.accentHex(context))
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 10f, strokeHex = null)
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        displayedMonth = YearMonth.of(selectedYear, mVal)
                        syncFocusHighlightForDisplayedMonth()
                        loadMonth(forceNetwork = false, fromSwipe = false)
                    }
                }
                mRow.addView(
                    btn,
                    LayoutParams(0, dp(42), 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    }
                )
            }
            gridHost.addView(mRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    val btnPrevYear = ImageButton(context).apply {
        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_left, UiStyleHelper.accentHex(context)))
        scaleType = ImageView.ScaleType.CENTER
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f, strokeHex = null)
        setOnClickListener {
            selectedYear -= 1
            renderMonths()
        }
    }
    val btnNextYear = ImageButton(context).apply {
        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_right, UiStyleHelper.accentHex(context)))
        scaleType = ImageView.ScaleType.CENTER
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f, strokeHex = null)
        setOnClickListener {
            selectedYear += 1
            renderMonths()
        }
    }

    yearRow.addView(btnPrevYear, LayoutParams(dp(42), dp(38)))
    yearRow.addView(yearLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    yearRow.addView(btnNextYear, LayoutParams(dp(42), dp(38)))

    root.addView(yearRow)
    root.addView(gridHost)

    val footer = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    val btnNow = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_7693efb2)
        isAllCaps = false
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
        setOnClickListener {
            dialog.dismiss()
            jumpToCurrentMonth()
        }
    }
    val btnClose = UiStyleHelper.createSheetCloseButton(context, dialog)
    footer.addView(btnNow, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
    footer.addView(btnClose, LayoutParams(0, dp(42), 1f))
    root.addView(footer)

    renderMonths()
    dialog.show()
}
