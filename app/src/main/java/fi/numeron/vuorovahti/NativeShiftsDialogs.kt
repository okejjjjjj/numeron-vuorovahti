package fi.numeron.vuorovahti

import android.graphics.Color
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
import kotlinx.coroutines.Job
import android.widget.ProgressBar
import android.text.TextUtils
import android.content.res.ColorStateList

internal fun NativeShiftsView.showMoreActionsSheet() {
    val altBg = UiStyleHelper.cardAltHex(context)
    val accentHex = UiStyleHelper.accentHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }

    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_791b57fd)
            setTextColor(UiStyleHelper.parseColorCached(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )

    if (lastStatusText.isNotBlank()) {
        root.addView(
            TextView(context).apply {
                text = lastStatusText
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(3), 0, dp(12))
                UiStyleHelper.applyTabularNums(this)
            }
        )
    } else {
        root.addView(View(context), LayoutParams(1, dp(10)))
    }

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    fun addActionRow(label: String, iconRes: Int?, iconTintHex: String, onClick: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
            setPadding(dp(14), dp(12), dp(12), dp(12))
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
                onClick()
            }
        }
        if (iconRes != null) {
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, iconTintHex, 18))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
            )
        }
        row.addView(
            TextView(context).apply {
                text = label
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            ImageView(context).apply {
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context)))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            },
            LayoutParams(dp(16), dp(16))
        )
        root.addView(
            row,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    if (!isOnCurrentMonth()) {
        addActionRow(
            label = DemoModeHelper.str(context, R.string.ui_c19b91c2),
            iconRes = R.drawable.ic_nav_shifts,
            iconTintHex = accentHex
        ) {
            jumpToCurrentMonth()
        }
    }

    addActionRow(
        label = DemoModeHelper.str(context, R.string.ui_d3ad06ae),
        iconRes = R.drawable.ic_refresh,
        iconTintHex = accentHex
    ) {
        loadMonth(forceNetwork = true, fromSwipe = false)
    }

    addActionRow(
        label = DemoModeHelper.str(context, R.string.ui_1940a576),
        iconRes = R.drawable.ic_share,
        iconTintHex = UiStyleHelper.textSecondaryHex(context)
    ) {
        openShareMenu()
    }

    addActionRow(
        label = DemoModeHelper.str(context, R.string.yearly_menu_action),
        iconRes = R.drawable.ic_list,
        iconTintHex = accentHex
    ) {
        YearlyReportHelper.showDialog(context, displayedMonth.year)
    }

    addActionRow(
        label = DemoModeHelper.str(context, R.string.hof_menu_action),
        iconRes = R.drawable.ic_list,
        iconTintHex = UiStyleHelper.warningIconHex(context)
    ) {
        YearlyShowcaseHelper.showHallOfFameDialog(context)
    }

    addActionRow(
        label = if (DemoModeHelper.isEnglish(context)) "Absurd career stats" else "Absurdit uratilastot",
        iconRes = R.drawable.ic_list,
        iconTintHex = UiStyleHelper.positiveAccentHex(context)
    ) {
        CareerEasterEggHelper.showAbsurdCareerStatsSheet(context)
    }

    root.addView(
        createDialogCloseButton { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(2) }
    )
    dialog.show()
}

internal fun NativeShiftsView.showPeriodSummaryDialog(
    periodStart: LocalDate,
    periodEnd: LocalDate,
    stats: PeriodStats,
    periodBalance: PeriodBalanceResult?,
    combinedMap: Map<LocalDate, CalendarDisplayDay>,
    onDismissReturn: (() -> Unit)? = null
) {
    val en = DemoModeHelper.isEnglish(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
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

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
        val balBox = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        if (periodBalance != null) {
            val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
            val effH = PeriodBalanceManager.formatHoursDecimal(periodBalance.effectiveMinutes, en)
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
                val sickH = PeriodBalanceManager.formatHoursDecimal(periodBalance.creditedSickMinutes, en)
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
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_55e9c185),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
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
                val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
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
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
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

    // SOTE-TES haittatyölisäerittely 3 viikon jaksolta
    val periodAllow = ShiftAllowanceHelper.computeRangeAllowances(periodStart, periodEnd, combinedMap)
    if (periodAllow.shiftCount > 0) {
        val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, referenceDate = periodEnd, rangeStart = periodStart, rangeEnd = periodEnd)
        root.addView(
            allowBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

    var navigatingToChild = false
    var returnedToParent = false
    var otherReqFetchJob: Job? = null
    fun returnOnce() {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }
    dialog.setOnDismissListener {
        otherReqFetchJob?.cancel()
        otherReqFetchJob = null
        if (!navigatingToChild) {
            returnOnce()
        }
    }

    val periodReqBox = ShiftSummaryCardsHelper.buildRequestsSummaryCardView(
            context = context,
        rangeStart = periodStart,
        rangeEnd = periodEnd,
        combinedMap = combinedMap,
        onRequestClick = { reqStart, _ ->
            navigatingToChild = true
            dialog.dismiss()
            openTargetFromRequest(reqStart) {
                showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)
            }
        }
    )
    if (periodReqBox != null) {
        root.addView(
            periodReqBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

    val canLoadOtherRequests = stats.shiftCount == 0 &&
        !periodEnd.isBefore(LocalDate.now()) &&
        (DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank())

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
        val showHolidaysPref = context.numeronPrefs().getBoolean("show_finnish_holidays", true)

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
                        navigatingToChild = true
                        dialog.dismiss()
                        openTargetFromRequest(dayItem.date) {
                            showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)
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

            otherReqHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_tap_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, dp(2), 0, 0)
                }
            )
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

            otherReqFetchJob = scope.launch {
                val fetched = NumeronApiClient.fetchPeriodOtherRequests(context, periodStart, periodEnd)
                if (dialog.isShowing) {
                    bindOtherRequestsCard(fetched)
                }
            }
        }

        root.addView(
            otherReqHost,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

    if (stats.shiftCount > 0) {
        val shareRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnShareImg = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_11049dad)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                dialog.dismiss()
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
                dialog.dismiss()
                ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = false)
            }
        }
        shareRow.addView(btnShareImg, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        shareRow.addView(btnShareTxt, LayoutParams(0, dp(44), 1f))
        root.addView(shareRow)
    }

    root.addView(
        createDialogCloseButton {
            navigatingToChild = false
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(6)
        }
    )

    dialog.show()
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
                    setTextColor(if (isSelected) Color.WHITE else UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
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
    val btnCancel = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_10cb154e)
        isAllCaps = false
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    footer.addView(btnNow, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
    footer.addView(btnCancel, LayoutParams(0, dp(42), 1f))
    root.addView(footer)

    renderMonths()
    dialog.show()
}
