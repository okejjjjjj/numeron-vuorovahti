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
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_TIME
import fi.numeron.vuorovahti.NativeShiftsView.PeriodStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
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
            text = if (en) "CALENDAR ACTIONS" else "KALENTERIN TOIMINNOT"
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
            label = if (en) "Jump to today" else "Siirry tähän kuukauteen",
            iconRes = R.drawable.ic_nav_shifts,
            iconTintHex = accentHex
        ) {
            jumpToCurrentMonth()
        }
    }

    addActionRow(
        label = if (en) "Refresh month" else "Päivitä kuukausi",
        iconRes = R.drawable.ic_refresh,
        iconTintHex = accentHex
    ) {
        loadMonth(forceNetwork = true, fromSwipe = false)
    }

    addActionRow(
        label = if (en) "Share shifts" else "Jaa työvuorot",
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

    val pNum = resolvePeriodNumbering(periodStart, periodEnd, resolvePeriodAnchorMonday())
    val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
    val cardTitleText = if (en) {
        "List ${pNum.number}/${pNum.year} ($fullRange)"
    } else {
        "Lista ${pNum.number}/${pNum.year} ($fullRange)"
    }
    root.addView(
        TextView(context).apply {
            text = if (en) "3-WEEK SHIFT PERIOD" else "3 VIIKON TYÖVUOROLISTA"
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
                text = if (en) "No shifts loaded for this period yet" else "Ei ladattuja vuoroja tälle jaksolle"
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
                    val frozenTag = if (periodBalance.isFrozenSummary) (if (en) " (archived)" else " (arkistoitu)") else ""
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
                            if (en) "REMOVE BALANCE TRACKING" else "POISTA SALDOSEURANTA"
                        } else {
                            if (en) "UPDATE COMPARISON HOURS" else "PÄIVITÄ VERTAILUTUNNIT"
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
                            if (en) {
                                "Removes saved comparison hours and balance tracking for this list only. Shifts and hours in the calendar remain unchanged."
                            } else {
                                "Poistaa tallennetut vertailutunnit ja saldoseurannan vain tästä listasta. Kalenterin vuorot ja tunnit säilyvät ennallaan."
                            }
                        } else {
                            if (en) {
                                "Overwrites saved comparison hours for this list with the currently loaded hours and resets the balance difference to ±0."
                            } else {
                                "Korvaa tämän listan tallennetut vertailutunnit nyt näkyvillä tunneilla ja nollaa saldon erotuksen (±0)."
                            }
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
                        if (en) "Remove" else "Poista"
                    } else {
                        if (en) "Update" else "Päivitä"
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
                                if (en) "Period balance cleared" else "Jakson saldoseuranta poistettu",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                if (en) "Comparison hours updated" else "Vertailutunnit päivitetty",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                val btnCancel = Button(context).apply {
                    text = if (en) "Cancel" else "Peruuta"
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
                text = if (en) "Update comparison hours" else "Päivitä vertailutunnit"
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
                text = if (en) "Remove tracking" else "Poista seuranta"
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
                        if (en) "Comparison hours will be saved automatically once the period's shifts are loaded."
                        else "Vertailutunnit tallentuvat automaattisesti, kun listan vuorot on ladattu."
                    } else {
                        if (en) "No original comparison hours are saved for this period. Tracking starts automatically from the next new schedule."
                        else "Tälle jaksolle ei ole tallennettu alkuperäisiä vertailutunteja. Seuranta alkaa automaattisesti seuraavasta uudesta listasta."
                    }
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            if (stats.shiftCount > 0) {
                val btnStartNow = Button(context).apply {
                    text = if (en) "Start tracking with these shifts" else "Aloita seuranta näillä vuoroilla"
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
                                if (en) "Comparison hours saved for this period" else "Vertailutunnit tallennettu tälle jaksolle",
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
        val allowBox = buildAllowanceCardView(periodAllow, en)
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

    val periodReqBox = buildRequestsSummaryCardView(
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
        text = if (en) "Share PNG" else "Jaa kuvana"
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
        text = if (en) "Share text" else "Jaa tekstinä"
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

internal fun NativeShiftsView.showDayDetailsDialog(
    date: LocalDate,
    dayData: CalendarDisplayDay?,
    holidayName: String?,
    shortRestMins: Long?,
    dayBalance: DayBalanceInfo?,
    onDismissReturn: (() -> Unit)? = null
) {
    val en = DemoModeHelper.isEnglish(context)
    val dowStr = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[date.dayOfWeek.value - 1]
    val dateStr = date.format(FMT_DATE_PADDED)

    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }

    val titleTv = TextView(context).apply {
        text = "$dowStr $dateStr"
        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        setTypeface(null, Typeface.BOLD)
        UiStyleHelper.applyTabularNums(this)
    }
    root.addView(titleTv)

    val contentBox = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(0, dp(12), 0, dp(10))
    }

    if (shortRestMins != null) {
        val h = shortRestMins / 60L
        val m = shortRestMins % 60L
        val durStr = if (en) {
            if (m > 0L) "${h}h ${m}m" else "${h}h"
        } else {
            if (m > 0L) "$h h $m min" else "$h h"
        }
        contentBox.addView(
            TextView(context).apply {
                text = if (en) {
                    "Short rest: $durStr since previous shift"
                } else {
                    "Lyhyt lepoaika: $durStr edellisestä vuorosta"
                }
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                setTextColor(Color.parseColor(wFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                compoundDrawablePadding = dp(7)
                setCompoundDrawables(
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context), 15),
                    null,
                    null,
                    null
                )
                background = UiStyleHelper.hairlineBg(context, wBg, 12f, wBd)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                UiStyleHelper.applyTabularNums(this)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    val balanceTrackingOn = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
    val effectiveDayBalance = if (balanceTrackingOn) dayBalance else null
    val dayShiftsList = dayData?.shifts.orEmpty()
    val showPastComparison = hasPastPlannedVsActualDiff(date, dayShiftsList, effectiveDayBalance)

    if (effectiveDayBalance != null) {
        val dayBalance = effectiveDayBalance
        if (dayBalance.isCreditedSick) {
            val credMin = (dayBalance.plannedMinutes - dayBalance.actualMinutes).coerceAtLeast(0)
            val credH = PeriodBalanceManager.formatHoursDecimal(credMin, en)
            val timesPart = if (dayBalance.plannedStartText.isNotEmpty()) {
                " ${dayBalance.plannedStartText}–${dayBalance.plannedEndText}"
            } else {
                ""
            }
            contentBox.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Credited sick leave:$timesPart ($credH h) — no negative balance"
                    } else {
                        "Hyvitetty sairausloma:$timesPart ($credH h) — ei kerrytä miinussaldoa"
                    }
                    val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
                    setTextColor(Color.parseColor(nFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, nBg, 12f, nBd)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        } else {
            val hasScheduleChangeBanner = dayBalance.changeKind != DayShiftChangeKind.NONE &&
                !(showPastComparison && dayBalance.changeKind == DayShiftChangeKind.CHANGED)
            if (hasScheduleChangeBanner) {
                val relDate = dayBalance.relatedMoveDate
                val relDateLabel = if (relDate != null) {
                    val relDow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[relDate.dayOfWeek.value - 1]
                    val relDayStr = relDate.format(FMT_SHORT_DATE)
                    val relTimesPart = if (dayBalance.relatedMoveTimes.isNotEmpty()) " (${dayBalance.relatedMoveTimes})" else ""
                    "$relDow $relDayStr$relTimesPart"
                } else {
                    ""
                }
                val changeMsg = when (dayBalance.changeKind) {
                    DayShiftChangeKind.CHANGED -> {
                        if (dayBalance.plannedStartText.isNotEmpty() && dayBalance.actualStartText.isNotEmpty()) {
                            val oldRange = "${dayBalance.plannedStartText}–${dayBalance.plannedEndText}"
                            val newRange = "${dayBalance.actualStartText}–${dayBalance.actualEndText}"
                            if (en) "Changed from original: $oldRange → $newRange"
                            else "Muuttunut alkuperäisestä: $oldRange → $newRange"
                        } else {
                            if (en) "Shift changed from original schedule" else "Vuoro muuttunut alkuperäisestä listasta"
                        }
                    }
                    DayShiftChangeKind.REMOVED -> {
                        val oldRange = if (dayBalance.plannedStartText.isNotEmpty()) {
                            " (${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                        } else {
                            ""
                        }
                        val mainLine = if (en) "Original shift removed$oldRange" else "Alkuperäinen vuoro poistunut$oldRange"
                        if (relDateLabel.isNotEmpty()) {
                            val hintLine = if (en) "Possibly moved → $relDateLabel" else "Mahdollisesti siirtynyt → $relDateLabel"
                            "$mainLine\n$hintLine"
                        } else {
                            mainLine
                        }
                    }
                    DayShiftChangeKind.ADDED -> {
                        val mainLine = if (en) "Added shift (originally off)" else "Lisätty vuoro (alkup. vapaa)"
                        if (relDateLabel.isNotEmpty()) {
                            val hintLine = if (en) "Possibly moved ← $relDateLabel" else "Mahdollisesti siirtynyt ← $relDateLabel"
                            "$mainLine\n$hintLine"
                        } else {
                            mainLine
                        }
                    }
                    DayShiftChangeKind.NONE -> ""
                }
                if (changeMsg.isNotEmpty()) {
                    val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                    contentBox.addView(
                        TextView(context).apply {
                            text = changeMsg
                            setTextColor(Color.parseColor(iFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)
                            setPadding(dp(12), dp(9), dp(12), dp(9))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(8)
                        }
                    )
                }
            }
            if (dayBalance.diffMinutes != 0 && !showPastComparison) {
                val diffStr = PeriodBalanceManager.formatSignedExact(dayBalance.diffMinutes, en)
                val planInfo = if (hasScheduleChangeBanner) {
                    ""
                } else if (dayBalance.plannedMinutes > 0 && dayBalance.plannedStartText.isNotEmpty()) {
                    if (en) " (plan ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                    else " (alkup. ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                } else if (dayBalance.plannedMinutes == 0) {
                    if (en) " (added shift)" else " (lisävuoro)"
                } else {
                    ""
                }
                val isPos = dayBalance.diffMinutes > 0
                contentBox.addView(
                    TextView(context).apply {
                        val (bBg, bBd, bFg) = if (isPos) UiStyleHelper.positiveColors(context) else UiStyleHelper.negativeColors(context)
                        text = (if (en) "Balance impact: " else "Saldovaikutus: ") + diffStr + planInfo
                        setTextColor(Color.parseColor(bFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, bBg, 12f, bBd)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
        }
    }

    var hasAny = false
    dayData?.shifts?.forEach { shift ->
        hasAny = true
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = true
            )
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(
            TextView(context).apply {
                text = "${shift.startText} – ${shift.endText}"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        val cleanLoc = shift.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
        if (cleanLoc.isNotEmpty()) {
            card.addView(
                TextView(context).apply {
                    text = cleanLoc
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(3), 0, 0)
                }
            )
        }
        val sub = listOf(shift.shiftName, shift.role).filter { it.isNotBlank() }.joinToString(" • ")
        if (sub.isNotEmpty()) {
            card.addView(
                TextView(context).apply {
                    text = sub
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dp(2), 0, 0)
                }
            )
        }
        if (showPastComparison && dayShiftsList.size == 1 && effectiveDayBalance != null) {
            val diffMin = effectiveDayBalance.actualMinutes - effectiveDayBalance.plannedMinutes
            val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
            val plannedDur = formatShiftDurationExact(effectiveDayBalance.plannedMinutes, en)
            val actualDur = formatShiftDurationExact(effectiveDayBalance.actualMinutes, en)
            val diffColorHex = when {
                diffMin > 0 -> UiStyleHelper.positiveTextHex(context)
                diffMin < 0 -> UiStyleHelper.negativeTextHex(context)
                else -> UiStyleHelper.textSoftHex(context)
            }
            card.addView(
                View(context).apply {
                    setBackgroundColor(Color.parseColor(UiStyleHelper.hairlineHex(context)))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = dp(9)
                    bottomMargin = dp(8)
                }
            )
            card.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Planned: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                    } else {
                        "Suunniteltu: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                    }
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            card.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Actual: ${shift.startText}–${shift.endText} ($actualDur) • $diffStr"
                    } else {
                        "Toteutunut: ${shift.startText}–${shift.endText} ($actualDur) • $diffStr"
                    }
                    setTextColor(Color.parseColor(diffColorHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        contentBox.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    if (showPastComparison && dayShiftsList.size > 1 && effectiveDayBalance != null) {
        val diffMin = effectiveDayBalance.actualMinutes - effectiveDayBalance.plannedMinutes
        val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
        val plannedDur = formatShiftDurationExact(effectiveDayBalance.plannedMinutes, en)
        val actualDur = formatShiftDurationExact(effectiveDayBalance.actualMinutes, en)
        val (cBg, cBd, cFg) = when {
            diffMin > 0 -> UiStyleHelper.positiveColors(context)
            diffMin < 0 -> UiStyleHelper.negativeColors(context)
            else -> UiStyleHelper.infoColors(context)
        }
        val summaryCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cBg, 12f, cBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        summaryCard.addView(
            TextView(context).apply {
                text = if (en) {
                    "Planned: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                } else {
                    "Suunniteltu: ${effectiveDayBalance.plannedStartText}–${effectiveDayBalance.plannedEndText} ($plannedDur)"
                }
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        summaryCard.addView(
            TextView(context).apply {
                text = if (en) {
                    "Actual: ${dayShiftsList.first().startText}–${dayShiftsList.last().endText} ($actualDur) • $diffStr"
                } else {
                    "Toteutunut: ${dayShiftsList.first().startText}–${dayShiftsList.last().endText} ($actualDur) • $diffStr"
                }
                setTextColor(Color.parseColor(cFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        contentBox.addView(
            summaryCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    dayData?.absences?.forEach { absItem ->
        hasAny = true
        val borderHex = when (absItem.kind) {
            "vacation" -> "#5522C55E"
            "sick" -> "#55F87171"
            else -> "#4464748B"
        }
        val tv = TextView(context).apply {
            text = absItem.title
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, altBg, 12f, borderHex)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        contentBox.addView(
            tv,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    if (holidayName != null) {
        contentBox.addView(
            TextView(context).apply {
                val (hBg, hBd, hFg) = UiStyleHelper.negativeColors(context)
                text = holidayName
                setTextColor(Color.parseColor(hFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, hBg, 12f, hBd)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
        date = date,
        displayRequests = dayData?.requests.orEmpty(),
        cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
    )
    mergedDayRequests.forEach { (reqTitle, matchedReq) ->
        hasAny = true
        val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)
        val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)
        val prefix = if (en) "My request: " else "Oma toive: "
        val displayText = if (statusText.isNotEmpty()) {
            "$prefix$reqTitle$timeRangeText • $statusText"
        } else {
            "$prefix$reqTitle$timeRangeText"
        }
        val (rBg, rBd, rFg) = when {
            matchedReq == null -> UiStyleHelper.requestColors(context)
            matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)
            matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)
            matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)
            else -> UiStyleHelper.infoColors(context)
        }
        val tv = TextView(context).apply {
            text = displayText
            setTextColor(Color.parseColor(rFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
        contentBox.addView(
            tv,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }
    if (!hasAny) {
        contentBox.addView(
            TextView(context).apply {
                text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(2), dp(2), dp(2), dp(4))
            }
        )
    }

    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
    val commentTv = TextView(context).apply {
        setTextColor(Color.parseColor(cFg))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        background = UiStyleHelper.hairlineBg(context, cBg, 12f, cBd)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        visibility = if (dayData?.hasCommentCircle == true && !DemoModeHelper.isDemoEnabled(context)) View.VISIBLE else View.GONE
        text = if (en) "Loading shift comment..." else "Haetaan vuorokommenttia..."
    }
    contentBox.addView(
        commentTv,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    )

    val otherRequestsBox = LinearLayout(context).apply {
        orientation = VERTICAL
        background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = altBg,
            radiusDp = 14f,
            accentHex = UiStyleHelper.accentHex(context),
            strong = false
        )
        setPadding(dp(12), dp(10), dp(12), dp(10))
        visibility = View.GONE
    }
    contentBox.addView(
        otherRequestsBox,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    )

    val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {
        val sysZone = ZoneId.systemDefault()
        CalendarChangeTracker.getLastChanges(context).filter { ch ->
            val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone
            val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()
            val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()
            val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw
            val onNewSpan = !date.isBefore(sDate) && !date.isAfter(eDate)
            val onOldDate = ch.prevStartMs?.let { pStart ->
                date == Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate()
            } == true
            onNewSpan || onOldDate
        }
    } else {
        emptyList()
    }

    if (dayChanges.isNotEmpty()) {
        val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)
        val chCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        chCard.addView(
            TextView(context).apply {
                text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"
                setTextColor(Color.parseColor(iFgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.05f
            }
        )
        for (ch in dayChanges) {
            val baseDisplay = CalendarChangeTracker.formatChangeDisplay(ch, en)
            val extraMoveInfo = if (!ch.isAllDay && ch.prevStartMs != null && ch.prevEndMs != null) {
                val zone = ZoneId.systemDefault()
                val oldStart = Instant.ofEpochMilli(ch.prevStartMs).atZone(zone).toLocalDateTime()
                val oldEnd = Instant.ofEpochMilli(ch.prevEndMs).atZone(zone).toLocalDateTime()
                val newStart = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()
                val newEnd = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()
                if (oldStart.toLocalDate() != newStart.toLocalDate() || oldEnd.toLocalDate() != newEnd.toLocalDate()) {
                    val oldStr = "${oldStart.format(FMT_DATE_PADDED)} ${oldStart.format(FMT_TIME)}–${oldEnd.format(FMT_TIME)}"
                    val newStr = "${newStart.format(FMT_DATE_PADDED)} ${newStart.format(FMT_TIME)}–${newEnd.format(FMT_TIME)}"
                    if (en) "Moved: $oldStr → $newStr" else "Siirtynyt: $oldStr → $newStr"
                } else {
                    null
                }
            } else {
                null
            }
            val fullDisplay = if (extraMoveInfo != null && extraMoveInfo !in baseDisplay) {
                "$baseDisplay\n$extraMoveInfo"
            } else {
                baseDisplay
            }
            chCard.addView(
                TextView(context).apply {
                    text = fullDisplay
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(4), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        contentBox.addView(
            chCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
    }

    root.addView(contentBox)

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    if (dayChanges.isNotEmpty()) {
        val btnManageChanges = Button(context).apply {
            text = if (en) "Manage changes" else "Hallitse muutoksia"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
                CalendarChangeTracker.showManageChangesDialog(context) {
                    renderCalendarGridIfChanged(forceRender = true)
                }
            }
        }
        root.addView(
            btnManageChanges,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(6)
            }
        )
    }

    if (!DemoModeHelper.isDemoEnabled(context)) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)

        val requestBlockReason = getNewRequestBlockReason(date, en)
        val isRequestDayAllowed = (requestBlockReason == null)
        val btnAddReq = Button(context).apply {
            text = if (en) "Add Request" else "Lisää toive"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            compoundDrawablePadding = dp(5)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),
                null,
                null,
                null
            )
            alpha = if (isRequestDayAllowed) 1f else 0.38f
            if (isRequestDayAllowed) {
                UiStyleHelper.attachPressScale(this)
            }
            setOnClickListener {
                if (!isRequestDayAllowed) {
                    Toast.makeText(context, requestBlockReason, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                if (baseUrl.isNotBlank()) {
                    onOpenRequestSheet(
                        date,
                        null,
                        if (en) "New request ($dateStr)" else "Uusi toive ($dateStr)"
                    )
                }
            }
        }
        val btnShowDay = Button(context).apply {
        text = if (en) "Show week" else "Näytä viikko"
        isAllCaps = false
        setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
        setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            dialog.dismiss()
            showSurroundingDaysListSheet(date)
        }
    }
    val dayDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, date)
    if (dayDeadline != null && isRequestDayAllowed) {
        val today = LocalDate.now()
        val dlDateStr = dayDeadline.deadlineDate.format(FMT_DATE_SINGLE)
        val daysLeft = ChronoUnit.DAYS.between(today, dayDeadline.deadlineDate)
        val dlHint = if (daysLeft == 0L) {
            if (en) "Request deadline: today ($dlDateStr)" else "Toiveiden jättöaika: tänään ($dlDateStr)"
        } else {
            if (en) "Requests open until $dlDateStr" else "Toiveet $dlDateStr mennessä"
        }
        val dlHintColor = if (daysLeft <= 3L) {
            UiStyleHelper.warningIconHex(context)
        } else {
            UiStyleHelper.textMutedHex(context)
        }
        root.addView(
            TextView(context).apply {
                text = dlHint
                setTextColor(Color.parseColor(dlHintColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, if (daysLeft <= 3L) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(2), 0, dp(2), dp(6))
                UiStyleHelper.applyTabularNums(this)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
    }
    val dayActionRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    dayActionRow.addView(btnAddReq, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
    dayActionRow.addView(btnShowDay, LayoutParams(0, dp(44), 1f))
    root.addView(dayActionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        if (baseUrl.isNotBlank()) {
            scope.launch {
                val details = withContext(Dispatchers.IO) {
                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                    NumeronParser.fetchDayDetails(baseUrl, cookies, date)
                }
                if (!dialog.isShowing) return@launch
                if (details != null) {
                    if (details.comments.isNotEmpty()) {
                        commentTv.text = (if (en) "Note: " else "Huomio: ") + details.comments.joinToString("\n")
                        commentTv.visibility = View.VISIBLE
                    } else {
                        commentTv.visibility = View.GONE
                    }

                    val showOtherRequests = !date.isBefore(LocalDate.now()) && !hasAnyEntryInWeek(date)
                    if (showOtherRequests && details.otherRequests.isNotEmpty()) {
                        otherRequestsBox.removeAllViews()
                        val headerLabel = details.otherDepartmentTitle.ifEmpty {
                            if (en) "OTHER EMPLOYEES' REQUESTS" else "MUIDEN ESITTÄMÄT TOIVEET"
                        }
                        otherRequestsBox.addView(
                            TextView(context).apply {
                                text = headerLabel
                                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTypeface(null, Typeface.BOLD)
                                setPadding(0, 0, 0, dp(6))
                            }
                        )
                        val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)
                        for (oReq in details.otherRequests) {
                            val row = LinearLayout(context).apply {
                                orientation = HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = UiStyleHelper.rippleHairlineBg(context, rBg, 10f, strokeHex = rBd)
                                setPadding(dp(10), dp(8), dp(10), dp(8))
                                setOnClickListener {
                                    val blockReason = getNewRequestBlockReason(date, en)
                                    if (blockReason != null) {
                                        Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
                                        return@setOnClickListener
                                    }
                                    UiStyleHelper.performTickHaptic(it)
                                    dialog.dismiss()
                                    onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)
                                }
                            }
                            row.addView(
                                TextView(context).apply {
                                    text = oReq.typeName
                                    setTextColor(Color.parseColor(rFg))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                    setTypeface(null, Typeface.BOLD)
                                },
                                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                            )
                            row.addView(
                                TextView(context).apply {
                                    text = oReq.count.toString()
                                    setTextColor(Color.parseColor(rFg))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                    setTypeface(null, Typeface.BOLD)
                                    setPadding(dp(8), dp(2), dp(8), dp(2))
                                    UiStyleHelper.applyTabularNums(this)
                                }
                            )
                            otherRequestsBox.addView(
                                row,
                                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                    bottomMargin = dp(4)
                                }
                            )
                        }
                        otherRequestsBox.visibility = View.VISIBLE
                    } else {
                        otherRequestsBox.visibility = View.GONE
                    }
                } else {
                    commentTv.visibility = View.GONE
                    otherRequestsBox.visibility = View.GONE
                }
            }
        }
    }

    var returnedToParent = false
    dialog.setOnDismissListener {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    root.addView(
        createDialogCloseButton(en) {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(6)
        }
    )

    dialog.show()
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
            text = if (en) "JUMP TO MONTH & YEAR" else "SIIRRY KUUKAUTEEN JA VUOTEEN"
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
        text = if (en) "Current month" else "Nykyinen kuukausi"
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
        text = if (en) "Cancel" else "Peruuta"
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
