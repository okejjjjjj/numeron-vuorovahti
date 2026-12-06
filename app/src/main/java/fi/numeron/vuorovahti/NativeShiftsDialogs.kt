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
import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_SHORT_MONTHS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_SHORT_MONTHS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.PeriodStats
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE

internal fun NativeShiftsView.showMoreActionsSheet() {
    val en = DemoModeHelper.isEnglish(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val accentHex = UiStyleHelper.accentHex(context)
    val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
    val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }

    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_791b57fd)
            setTextColor(Color.parseColor(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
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
                setTypeface(null, Typeface.BOLD)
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

    root.addView(
        createDialogCloseButton(en) { dialog.dismiss() },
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

    val pNum = resolvePeriodNumbering(periodStart, periodEnd, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
    val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
    val cardTitleText = if (en) {
        "List ${pNum.number}/${pNum.year} ($fullRange)"
    } else {
        "Lista ${pNum.number}/${pNum.year} ($fullRange)"
    }
    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_8e6557bb)
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    root.addView(
        TextView(context).apply {
            text = cardTitleText
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(12))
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
        val word = if (en) {
            if (stats.shiftCount == 1) "shift" else "shifts"
        } else {
            if (stats.shiftCount == 1) "vuoro" else "vuoroa"
        }
        summaryBox.addView(
            TextView(context).apply {
                text = "${stats.shiftCount} $word  •  $hoursStr h"
                setTextColor(Color.parseColor(UiStyleHelper.textStrongHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(null, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        val breakdown = formatShiftBreakdown(stats.morningCount, stats.eveningCount, stats.nightCount, en)
        if (breakdown.isNotEmpty()) {
            summaryBox.addView(
                TextView(context).apply {
                    text = breakdown
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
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
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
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
                if (en) "Request deadline: today ($dlDateStr)"
                else "Toiveiden jättöaika: tänään ($dlDateStr)"
            } else {
                if (en) "Request deadline: $dlDateStr ($daysLeft d left)"
                else "Toiveiden jättöaika: $dlDateStr mennessä ($daysLeft pv jäljellä)"
            }
            val dlColorHex = if (daysLeft <= 3L) {
                UiStyleHelper.warningIconHex(context)
            } else {
                UiStyleHelper.accentHex(context)
            }
            summaryBox.addView(
                TextView(context).apply {
                    text = dlText
                    setTextColor(Color.parseColor(dlColorHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, Typeface.BOLD)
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
            val diffExact = PeriodBalanceManager.formatSignedExact(periodBalance.diffMinutes, en)
            val diffColor = when {
                periodBalance.diffMinutes > 0 -> UiStyleHelper.positiveTextHex(context)
                periodBalance.diffMinutes < 0 -> UiStyleHelper.negativeTextHex(context)
                else -> UiStyleHelper.textSecondaryHex(context)
            }

            balBox.addView(
                TextView(context).apply {
                    val frozenTag = if (periodBalance.isFrozenSummary) (DemoModeHelper.str(context, R.string.ui_8bc33fe1)) else ""
                    text = (if (en) "Period balance: $diffExact" else "Jakson saldo: $diffExact") + frozenTag
                    setTextColor(Color.parseColor(diffColor))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val sickNote = if (periodBalance.creditedSickDays > 0) {
                val sickH = PeriodBalanceManager.formatHoursDecimal(periodBalance.creditedSickMinutes, en)
                if (en) " (incl. ${periodBalance.creditedSickDays} sick leave credited: $sickH h)"
                else " (sis. ${periodBalance.creditedSickDays} hyvitetty SL: $sickH h)"
            } else {
                ""
            }
            balBox.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Published plan: $planH h  •  Credited total: $effH h$sickNote"
                    } else {
                        "Julkaistu lista: $planH h  •  Hyväksiluettu: $effH h$sickNote"
                    }
                    setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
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
                val cRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                cRoot.addView(
                    TextView(context).apply {
                        text = if (isRemove) {
                            DemoModeHelper.str(context, R.string.ui_cd7983f8)
                        } else {
                            DemoModeHelper.str(context, R.string.ui_f4804d6a)
                        }
                        setTextColor(
                            Color.parseColor(
                                if (isRemove) UiStyleHelper.negativeTextHex(context) else UiStyleHelper.accentHex(context)
                            )
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        letterSpacing = 0.06f
                    }
                )
                cRoot.addView(
                    TextView(context).apply {
                        text = if (isRemove) {
                            DemoModeHelper.str(context, R.string.ui_949e0355)
                        } else {
                            DemoModeHelper.str(context, R.string.ui_5a92e504)
                        }
                        setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setPadding(0, dp(8), 0, dp(14))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val cDialog = UiStyleHelper.createBottomSheetDialog(context, cRoot)
                val cRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                }
                val btnConfirm = Button(context).apply {
                    text = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_c97714bb)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_23e7274c)
                    }
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = if (isRemove) {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#991B1B", 12f)
                    } else {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                    }
                    setOnClickListener {
                        cDialog.dismiss()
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
                }
                val btnCancel = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                    isAllCaps = false
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                    setOnClickListener { cDialog.dismiss() }
                }
                cRow.addView(btnConfirm, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                cRow.addView(btnCancel, LayoutParams(0, dp(42), 1f))
                cRoot.addView(cRow)
                cDialog.show()
            }

            val btnResetBase = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_2d6c7cd3)
                isAllCaps = false
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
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
                setTextColor(Color.parseColor(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)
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
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            if (stats.shiftCount > 0) {
                val btnStartNow = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_21efdda2)
                    isAllCaps = false
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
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
        val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, en)
        root.addView(
            allowBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

    var navigatingToChild = false
    var returnedToParent = false
    fun returnOnce() {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }
    dialog.setOnDismissListener {
        if (!navigatingToChild) {
            returnOnce()
        }
    }

    val periodReqBox = ShiftSummaryCardsHelper.buildRequestsSummaryCardView(
            context = context,
        rangeStart = periodStart,
        rangeEnd = periodEnd,
        combinedMap = combinedMap,
        en = en,
        onRequestClick = { reqStart, reqEnd ->
            navigatingToChild = true
            dialog.dismiss()
            openTargetFromRequest(reqStart, reqEnd, combinedMap) {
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

    val shareRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    val btnShareImg = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_11049dad)
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, Typeface.BOLD)
        background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
        UiStyleHelper.attachPressScale(this)
        setOnClickListener {
            dialog.dismiss()
            ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = true)
        }
    }
    val btnShareTxt = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_5405c6fd)
        isAllCaps = false
        setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
        setOnClickListener {
            dialog.dismiss()
            ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = false)
        }
    }
    shareRow.addView(btnShareImg, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
    shareRow.addView(btnShareTxt, LayoutParams(0, dp(44), 1f))
    root.addView(shareRow)

    root.addView(
        createDialogCloseButton(en) {
            navigatingToChild = false
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(6)
        }
    )

    dialog.show()
}

internal fun NativeShiftsView.getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =
    ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)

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

internal fun formatShiftDurationExact(minutes: Int, en: Boolean): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> if (en) "${h}h ${m}m" else "$h h $m min"
        h > 0 -> if (en) "${h}h" else "$h h"
        else -> if (en) "${m}m" else "$m min"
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
    val en = DemoModeHelper.isEnglish(context)
    val shortNames = if (en) EN_SHORT_MONTHS else FI_SHORT_MONTHS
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
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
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
        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTypeface(null, Typeface.BOLD)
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
                    setTextColor(if (isSelected) Color.WHITE else Color.parseColor(UiStyleHelper.textSoftHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = if (isSelected) {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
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
        setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
        setOnClickListener {
            dialog.dismiss()
            jumpToCurrentMonth()
        }
    }
    val btnCancel = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_10cb154e)
        isAllCaps = false
        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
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
