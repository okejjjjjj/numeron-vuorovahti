package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Eriytetyt kooste- ja lisäkortit (SOTE-TES haittatyölisät, kuukausiyhteenveto,
 * jakson/kuukauden omat toiveet ja tila) keventämään NativeShiftsView-luokkaa.
 */
object ShiftSummaryCardsHelper {

    private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE

    internal fun collectWeekdayHolidays(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): List<Pair<LocalDate, String>> {
        val result = mutableListOf<Pair<LocalDate, String>>()
        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            if (d.dayOfWeek.value in 1..5) {
                val name = FinnishHolidays.getHolidayName(context, d)
                if (!name.isNullOrBlank()) {
                    result.add(d to name)
                }
            }
            d = d.plusDays(1)
        }
        return result
    }

    internal fun formatWeekdayHolidaysLabel(
        context: Context,
        holidays: List<Pair<LocalDate, String>>
    ): String {
        if (holidays.isEmpty()) return ""
        val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val itemsText = holidays.joinToString(", ") { (date, name) ->
            val dow = weekdays[date.dayOfWeek.value - 1]
            "$dow ${date.format(FMT_SHORT_DATE)} $name"
        }
        val prefix = if (holidays.size == 1) {
            DemoModeHelper.str(context, R.string.weekday_holiday_one)
        } else {
            DemoModeHelper.str(context, R.string.weekday_holiday_many, holidays.size)
        }
        return "$prefix: $itemsText"
    }

    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now(),
        rangeStart: LocalDate? = null,
        rangeEnd: LocalDate? = null,
        dayMap: Map<LocalDate, CalendarDisplayDay>? = null,
        periodBalance: PeriodBalanceResult? = null,
        onSalaryChanged: (() -> Unit)? = null,
        periodLabel: String? = null,
        periodTag: String? = null
    ): LinearLayout {
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }

        fun populate() {
            box.removeAllViews()
            val en = DemoModeHelper.isEnglish(context)
            val tesRules = ShiftAllowanceHelper.getAllowanceTesRules(context)
            val activeSummary = if (rangeStart != null && rangeEnd != null && dayMap != null) {
                ShiftAllowanceHelper.computeRangeAllowances(rangeStart, rangeEnd, dayMap, rules = tesRules)
            } else {
                summary
            }
            val salaryActive = ShiftAllowanceHelper.isSalaryEstimatesActive(context)
            val isThreeWeekPeriod = rangeStart != null && rangeEnd != null &&
                ChronoUnit.DAYS.between(rangeStart, rangeEnd) == 20L
            val paidHolidayMins = if (salaryActive && !isThreeWeekPeriod && activeSummary.totalMinutes > 0 && rangeStart != null && rangeEnd != null) {
                ShiftAllowanceHelper.computeScaledPaidHolidayMinutes(context, rangeStart, rangeEnd)
            } else {
                0
            }
            val euroEst = if (!salaryActive) {
                null
            } else if (rangeStart != null && rangeEnd != null && dayMap != null) {
                ShiftAllowanceHelper.computeRangeEuroEstimate(
                    context = context,
                    startDate = rangeStart,
                    endDate = rangeEnd,
                    dayMap = dayMap,
                    precomputedSummary = activeSummary,
                    paidHolidayMinutes = paidHolidayMins
                )
            } else {
                ShiftAllowanceHelper.computeEuroEstimate(
                    context = context,
                    summary = activeSummary,
                    referenceDate = referenceDate,
                    paidHolidayMinutes = paidHolidayMins
                )
            }
            val rangeComps = if (rangeStart != null && rangeEnd != null) {
                DayNotesManager.getCompensationsInRange(context, rangeStart, rangeEnd)
            } else {
                emptyMap()
            }
            val extraCompTotal = rangeComps.values.sumOf { it.amountEuros }
            val rangeWorkSummary = if (salaryActive && rangeStart != null && rangeEnd != null) {
                ShiftAllowanceHelper.resolveWorkTimeSummaryForRange(context, rangeStart, rangeEnd)
            } else {
                val defPct = ShiftAllowanceHelper.getDefaultWorkTimePercent(context)
                RangeWorkTimeSummary(defPct, defPct, defPct)
            }
            val effectiveWorkPct = if (isThreeWeekPeriod && rangeStart != null) {
                ShiftAllowanceHelper.resolveWorkTimePercentForPeriod(context, rangeStart)
            } else {
                rangeWorkSummary.averagePercent
            }
            val overtimeEst = if (salaryActive && rangeStart != null && rangeEnd != null && dayMap != null) {
                ShiftAllowanceHelper.computePeriodOvertimeEstimate(
                    periodStart = rangeStart,
                    periodEnd = rangeEnd,
                    totalWorkedMinutes = activeSummary.totalMinutes,
                    dayMap = dayMap,
                    periodBalance = periodBalance,
                    hourlyRate = euroEst?.hourlyRate,
                    workTimePercent = effectiveWorkPct,
                    fullPeriodRegularMinutes = tesRules.fullPeriodRegularMinutes,
                    holidayReductionMinutes = tesRules.holidayReductionMinutes
                )
            } else {
                null
            }
            val addCashTotal = overtimeEst?.additionalWorkCashEuros ?: 0.0
            val otCashTotal = overtimeEst?.totalCashEuros ?: 0.0
            val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
            val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
            val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
            val posFgColor = UiStyleHelper.parseColorCached(posFg)

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
            val isFullCalendarMonth = rangeStart != null && rangeEnd != null &&
                YearMonth.from(rangeStart) == YearMonth.from(rangeEnd) &&
                rangeStart.dayOfMonth == 1 &&
                rangeEnd == YearMonth.from(rangeStart).atEndOfMonth()
            val cardHeaderText = when {
                !periodTag.isNullOrBlank() ->
                    ShiftAllowanceHelper.formatPeriodAllowanceCardHeader(context, periodTag)
                isFullCalendarMonth && rangeStart != null ->
                    ShiftAllowanceHelper.formatMonthAllowanceCardHeader(context, rangeStart.monthValue)
                else ->
                    ShiftAllowanceHelper.formatAllowanceCardHeader(context)
            }
            headerRow.addView(
                TextView(context).apply {
                    text = cardHeaderText
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.06f
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (euroEst != null) {
                val salaryChip = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_salary_chip_edit)
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showSalaryConfigDialog(context) {
                            populate()
                            onSalaryChanged?.invoke()
                        }
                    }
                }
                headerRow.addView(
                    salaryChip,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = UiStyleHelper.dp(context, 6)
                    }
                )
            }
            box.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            var shownRows = 0
            fun addRow(label: String, mins: Int, accentHex: String, euroAmount: Double?) {
                if (mins <= 0) return
                shownRows++
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
                }
                val dot = View(context).apply {
                    background = UiStyleHelper.ovalBg(accentHex)
                }
                r.addView(
                    dot,
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                rightCol.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, mins)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (euroAmount != null) {
                    rightCol.addView(
                        TextView(context).apply {
                            text = "+${ShiftAllowanceHelper.formatEuros(euroAmount, en)}"
                            setTextColor(posFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                r.addView(rightCol)
                box.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            addRow(ShiftAllowanceHelper.formatEveningAllowanceLabel(context, tesRules), activeSummary.eveningMinutes, UiStyleHelper.allowanceEveningDotHex(context), euroEst?.eveningEuros)
            addRow(ShiftAllowanceHelper.formatNightAllowanceLabel(context, tesRules), activeSummary.nightMinutes, UiStyleHelper.allowanceNightDotHex(context), euroEst?.nightEuros)
            addRow(ShiftAllowanceHelper.formatSaturdayAllowanceLabel(context, tesRules), activeSummary.saturdayMinutes, UiStyleHelper.allowanceSaturdayDotHex(context), euroEst?.saturdayEuros)
            addRow(ShiftAllowanceHelper.formatSundayAllowanceLabel(context, tesRules), activeSummary.sundayMinutes, UiStyleHelper.allowanceSundayDotHex(context), euroEst?.sundayEuros)

            if (extraCompTotal > 0.0) {
                shownRows++
                val compRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
                }
                val compDot = View(context).apply {
                    background = UiStyleHelper.ovalBg(UiStyleHelper.compensationDotHex(context))
                }
                compRow.addView(
                    compDot,
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                compRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_extra_comp_row, rangeComps.size)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                compRow.addView(
                    TextView(context).apply {
                        text = "+${ShiftAllowanceHelper.formatEuros(extraCompTotal, en)}"
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(compRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            if (overtimeEst != null && overtimeEst.additionalWorkMinutes > 0) {
                shownRows++
                val addRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 3))
                }
                addRow.addView(
                    View(context).apply {
                        background = UiStyleHelper.ovalBg(UiStyleHelper.accentHex(context))
                    },
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                val addLeft = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addLeft.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_add_work_row)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    }
                )
                val addThrH = ShiftDomainUtils.formatHoursDecimal(overtimeEst.additionalWorkThresholdMinutes, en)
                addLeft.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            R.string.allowance_add_work_sub,
                            addThrH,
                            overtimeEst.workTimePercent
                        )
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                addRow.addView(addLeft, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                val addRight = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                addRight.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, overtimeEst.additionalWorkMinutes)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val addCash = overtimeEst.additionalWorkCashEuros
                if (addCash != null && addCash > 0.0) {
                    addRight.addView(
                        TextView(context).apply {
                            text = "~${ShiftAllowanceHelper.formatEuros(addCash, en)}"
                            setTextColor(posFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                addRow.addView(addRight)
                box.addView(addRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            if (overtimeEst != null && overtimeEst.totalOvertimeMinutes > 0) {
                shownRows++
                val otRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 3))
                }
                val otDot = View(context).apply {
                    background = UiStyleHelper.ovalBg(UiStyleHelper.warningIconHex(context))
                }
                otRow.addView(
                    otDot,
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                val otLeft = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val otTitleRes = if (overtimeEst.ot100Minutes > 0) {
                    R.string.allowance_overtime_row_50_100
                } else {
                    R.string.allowance_overtime_row_50
                }
                otLeft.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, otTitleRes)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    }
                )
                val thrH = ShiftDomainUtils.formatHoursDecimal(overtimeEst.thresholdMinutes, en)
                val otSubText = if (overtimeEst.ot100Minutes > 0) {
                    val h50 = ShiftDomainUtils.formatHoursDecimal(overtimeEst.ot50Minutes, en)
                    val h100 = ShiftDomainUtils.formatHoursDecimal(overtimeEst.ot100Minutes, en)
                    DemoModeHelper.str(context, R.string.allowance_overtime_split_sub, h50, h100, thrH)
                } else {
                    DemoModeHelper.str(
                        context,
                        if (overtimeEst.isInterruptedPeriod) R.string.allowance_overtime_interrupted_sub else R.string.allowance_overtime_threshold_sub,
                        thrH
                    )
                }
                otLeft.addView(
                    TextView(context).apply {
                        text = otSubText
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                otRow.addView(otLeft, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                val otRight = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                otRight.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, overtimeEst.totalOvertimeMinutes)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val cashEur = overtimeEst.totalCashEuros
                if (cashEur != null && cashEur > 0.0) {
                    otRight.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(
                                context,
                                R.string.allowance_overtime_cash_val,
                                ShiftAllowanceHelper.formatEuros(cashEur, en)
                            )
                            setTextColor(posFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                otRow.addView(otRight)
                box.addView(otRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            if (shownRows == 0) {
                box.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_b1586b5a)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 2))
                    }
                )
            }

            if (euroEst != null) {
                val euroBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.hairlineBg(context, posBg, 10f, posBd)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                }
                fun addEuroLine(label: String, valStr: String, boldValue: Boolean) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, UiStyleHelper.dp(context, 1), 0, UiStyleHelper.dp(context, 1))
                    }
                    row.addView(
                        TextView(context).apply {
                            text = label
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = valStr
                            setTextColor(if (boldValue) posFgColor else primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (boldValue) 13f else 12f)
                            setTypeface(typeface, if (boldValue) Typeface.BOLD else Typeface.NORMAL)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    euroBox.addView(row)
                }

                val allowancesAndComps = euroEst.totalAllowanceEuros + extraCompTotal
                val baseTaxRefDate = rangeEnd ?: referenceDate
                val periodPayoutForTax = if (isThreeWeekPeriod && rangeStart != null && rangeEnd != null &&
                    ShiftAllowanceHelper.isPaydayConfigured(context)
                ) {
                    ShiftAllowanceHelper.resolvePeriodPayoutDate(context, rangeStart, rangeEnd)
                } else {
                    null
                }
                val taxRefDate = if (periodPayoutForTax != null &&
                    periodPayoutForTax.year != baseTaxRefDate.year &&
                    ShiftAllowanceHelper.getTaxPercent(context, periodPayoutForTax) != null
                ) {
                    periodPayoutForTax
                } else {
                    baseTaxRefDate
                }
                val dedPctStr = ShiftAllowanceHelper.formatDeductionPercentCompact(context, taxRefDate)
                val hideMonthBaseAndKta = !isThreeWeekPeriod && ShiftAllowanceHelper.isPaydayConfigured(context)
                if (isThreeWeekPeriod) {
                    val hasPeriodCashExtras = addCashTotal > 0.0 || otCashTotal > 0.0
                    val periodTotalExtras = allowancesAndComps + addCashTotal + otCashTotal
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                        "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps, en)}",
                        boldValue = !hasPeriodCashExtras && dedPctStr == null
                    )
                    if (addCashTotal > 0.0) {
                        addEuroLine(
                            DemoModeHelper.str(context, R.string.allowance_period_add_work_cash_line),
                            "+${ShiftAllowanceHelper.formatEuros(addCashTotal, en)}",
                            boldValue = false
                        )
                    }
                    if (otCashTotal > 0.0) {
                        addEuroLine(
                            DemoModeHelper.str(context, R.string.allowance_period_ot_cash_line),
                            "+${ShiftAllowanceHelper.formatEuros(otCashTotal, en)}",
                            boldValue = false
                        )
                    }
                    if (hasPeriodCashExtras) {
                        addEuroLine(
                            DemoModeHelper.str(context, R.string.allowance_period_extras_total_line),
                            "+${ShiftAllowanceHelper.formatEuros(periodTotalExtras, en)}",
                            boldValue = dedPctStr == null
                        )
                    }
                    val periodNet = if (periodTotalExtras > 0.0) {
                        ShiftAllowanceHelper.estimateNetEuros(context, periodTotalExtras, taxRefDate)
                    } else {
                        null
                    }
                    if (periodNet != null && dedPctStr != null) {
                        addEuroLine(
                            DemoModeHelper.str(context, R.string.allowance_euro_net_extras_line, dedPctStr),
                            "+~${ShiftAllowanceHelper.formatEuros(periodNet, en)}",
                            boldValue = true
                        )
                    }
                } else if (hideMonthBaseAndKta) {
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                        "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps, en)}",
                        boldValue = dedPctStr == null
                    )
                    val allowNet = if (allowancesAndComps > 0.0) {
                        ShiftAllowanceHelper.estimateNetEuros(context, allowancesAndComps, taxRefDate)
                    } else {
                        null
                    }
                    if (allowNet != null && dedPctStr != null) {
                        addEuroLine(
                            DemoModeHelper.str(context, R.string.allowance_euro_net_extras_line, dedPctStr),
                            "+~${ShiftAllowanceHelper.formatEuros(allowNet, en)}",
                            boldValue = true
                        )
                    }
                } else {
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                        "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps, en)}",
                        boldValue = true
                    )
                    val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(activeSummary.totalMinutes, en)
                    val grossLabel = if (euroEst.paidHolidayMinutes > 0) {
                        val holHoursStr = ShiftDomainUtils.formatHoursDecimal(euroEst.paidHolidayMinutes, en)
                        DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate_with_holidays, totalHoursStr, holHoursStr)
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr)
                    }
                    val grossTotal = euroEst.totalGrossEstimateEuros + extraCompTotal
                    addEuroLine(
                        grossLabel,
                        ShiftAllowanceHelper.formatEuros(grossTotal, en),
                        boldValue = false
                    )
                    val fixedUnionEur = ShiftAllowanceHelper.getUnionFeeFixedMonthlyEuros(context)
                    val netTotal = if (grossTotal > 0.0) {
                        ShiftAllowanceHelper.estimateMonthlyNetEuros(context, grossTotal, taxRefDate)
                    } else {
                        null
                    }
                    if (netTotal != null && dedPctStr != null) {
                        val netLineLabel = if (fixedUnionEur > 0.0) {
                            val fixedStr = "${ShiftAllowanceHelper.formatEuros(fixedUnionEur, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                            DemoModeHelper.str(context, R.string.allowance_euro_net_estimate_with_fixed_line, dedPctStr, fixedStr)
                        } else {
                            DemoModeHelper.str(context, R.string.allowance_euro_net_estimate_line, dedPctStr)
                        }
                        addEuroLine(
                            netLineLabel,
                            "~${ShiftAllowanceHelper.formatEuros(netTotal, en)}",
                            boldValue = true
                        )
                    }
                }
                if (!hideMonthBaseAndKta && activeSummary.totalMinutes > 0 && euroEst.hourlyRate > 0.0) {
                    val workedHours = activeSummary.totalMinutes / 60.0
                    val effectiveHourly = euroEst.hourlyRate + ((euroEst.totalAllowanceEuros + extraCompTotal) / workedHours)
                    val boostPct = Math.round(((effectiveHourly - euroEst.hourlyRate) / euroEst.hourlyRate) * 100.0).toInt()
                    val effStr = ShiftAllowanceHelper.formatEuros(effectiveHourly, en)
                    val ktaVal = if (boostPct > 0) {
                        DemoModeHelper.str(context, R.string.allowance_effective_kta_boost, effStr, boostPct)
                    } else {
                        "$effStr/h"
                    }
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_effective_kta_label),
                        ktaVal,
                        boldValue = true
                    )
                }
                val euroSubText: String? = if (hideMonthBaseAndKta) {
                    val payoutDates = if (rangeStart != null && rangeEnd != null) {
                        ShiftAllowanceHelper.resolveAllowancePayoutDatesForRange(context, rangeStart, rangeEnd, dayMap)
                    } else {
                        emptyList()
                    }
                    if (payoutDates.isNotEmpty()) {
                        val dateStr = payoutDates.joinToString(", ") { it.format(ShiftDomainUtils.FMT_DATE_SINGLE) }
                        DemoModeHelper.str(
                            context,
                            if (payoutDates.size == 1) {
                                R.string.allowance_euro_est_payout_single
                            } else {
                                R.string.allowance_euro_est_payout_multi
                            },
                            dateStr
                        )
                    } else {
                        null
                    }
                } else {
                    val applied = euroEst.appliedEntry
                    val mode = applied?.mode ?: ShiftAllowanceHelper.getSalaryMode(context)
                    val rateStr = ShiftAllowanceHelper.formatEuros(euroEst.hourlyRate, en)
                    if (mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                        val mVal = ShiftAllowanceHelper.formatEuros(applied?.value ?: ShiftAllowanceHelper.getSalaryValue(context), en)
                        val div = applied?.monthlyDivisor ?: ShiftAllowanceHelper.getMonthlyDivisor(context)
                        when {
                            !isThreeWeekPeriod && rangeWorkSummary.isMixed -> DemoModeHelper.str(
                                context,
                                R.string.allowance_euro_rate_monthly_mixed_sub,
                                rateStr,
                                mVal,
                                div,
                                rangeWorkSummary.minPercent,
                                rangeWorkSummary.maxPercent,
                                rangeWorkSummary.averagePercent
                            )
                            effectiveWorkPct < 100 -> DemoModeHelper.str(
                                context,
                                R.string.allowance_euro_rate_monthly_part_sub,
                                rateStr,
                                mVal,
                                div,
                                effectiveWorkPct
                            )
                            else -> DemoModeHelper.str(context, R.string.allowance_euro_rate_monthly_sub, rateStr, mVal, div)
                        }
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_euro_rate_hourly_sub, rateStr)
                    }
                }
                if (euroSubText != null) {
                    euroBox.addView(
                        TextView(context).apply {
                            text = euroSubText
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setPadding(0, UiStyleHelper.dp(context, 3), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                val basisNotice = if (!hideMonthBaseAndKta && rangeStart != null && rangeEnd != null) {
                    ShiftAllowanceHelper.resolveSalaryBasisNotice(context, rangeStart, rangeEnd)
                } else {
                    null
                }
                if (basisNotice != null) {
                    val (nBg, nBd, nFg) = if (basisNotice.isWarning) {
                        UiStyleHelper.warningColors(context)
                    } else {
                        UiStyleHelper.infoColors(context)
                    }
                    euroBox.addView(
                        TextView(context).apply {
                            text = basisNotice.text
                            setTextColor(UiStyleHelper.parseColorCached(nFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setLineSpacing(0f, 1.2f)
                            background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                            setPadding(
                                UiStyleHelper.dp(context, 9),
                                UiStyleHelper.dp(context, 6),
                                UiStyleHelper.dp(context, 9),
                                UiStyleHelper.dp(context, 6)
                            )
                            UiStyleHelper.applyTabularNums(this)
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                showSalaryConfigDialog(context) {
                                    populate()
                                    onSalaryChanged?.invoke()
                                }
                            }
                        },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = UiStyleHelper.dp(context, 6)
                        }
                    )
                }
                box.addView(
                    euroBox,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = UiStyleHelper.dp(context, 7)
                    }
                )
            }

            if (isThreeWeekPeriod && rangeStart != null && rangeEnd != null &&
                salaryActive && ShiftAllowanceHelper.isPaydayConfigured(context)
            ) {
                val pDate = ShiftAllowanceHelper.resolvePeriodPayoutDate(context, rangeStart, rangeEnd)
                if (pDate != null) {
                    val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                    val infoFgColor = UiStyleHelper.parseColorCached(iFg)
                    val isOv = ShiftAllowanceHelper.getPeriodPayoutOverride(context, rangeStart) != null
                    val dStr = pDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                    val effectiveLabel = periodLabel?.takeIf { it.isNotBlank() }
                        ?: "${rangeStart.format(FMT_SHORT_DATE)}–${rangeEnd.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"

                    val payoutRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 7),
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 7)
                        )
                        background = if (isOv) {
                            UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                        }
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showPeriodPayoutDateDialog(
                                context = context,
                                periodLabel = effectiveLabel,
                                periodStart = rangeStart,
                                periodEnd = rangeEnd
                            ) {
                                populate()
                                onSalaryChanged?.invoke()
                            }
                        }
                    }
                    payoutRow.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(
                                context,
                                if (isOv) R.string.period_payout_pill_override else R.string.period_payout_pill_default,
                                dStr
                            )
                            setTextColor(if (isOv) infoFgColor else secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = UiStyleHelper.dp(context, 8)
                        }
                    )
                    payoutRow.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.period_work_pct_change_btn)
                            setTextColor(if (isOv) infoFgColor else accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        }
                    )
                    box.addView(
                        payoutRow,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = UiStyleHelper.dp(context, 8)
                        }
                    )
                }
            }

            if (activeSummary.dstAdjustmentMinutes != 0) {
                val dstDeltaStr = PeriodBalanceManager.formatSignedExact(context, activeSummary.dstAdjustmentMinutes)
                val dstSeasonLabel = if (activeSummary.dstAdjustmentMinutes > 0) {
                    DemoModeHelper.str(context, R.string.ui_125a56dc)
                } else {
                    DemoModeHelper.str(context, R.string.ui_e266d7a5)
                }
                val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                box.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.dst_change_included, dstDeltaStr, dstSeasonLabel)
                        setTextColor(UiStyleHelper.parseColorCached(iFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                        setPadding(
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 5),
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 5)
                        )
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }

        }

        populate()
        return box
    }

    internal fun showSalaryConfigDialog(context: Context, onSaved: () -> Unit) {
        SalarySettingsSheet.show(context, onSaved)
    }

    internal data class RangeReqEntry(
        val label: String,
        val detail: String,
        val statusCode: Int? = null,
        val statusDescription: String = "",
        val targetDate: LocalDate,
        val endDate: LocalDate? = null
    )

    internal fun collectRangeRequests(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): List<RangeReqEntry> {
        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)

        val overlappingCached = cachedReqs.filter { item ->
            val fromD = item.dateFrom ?: return@filter false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(rangeStart) && !fromD.isAfter(rangeEnd)
        }.sortedBy { it.dateFrom ?: LocalDate.MAX }

        val entries = mutableListOf<RangeReqEntry>()

        for (item in overlappingCached) {
            val fromD = item.dateFrom ?: continue
            val toD = item.dateTo ?: fromD
            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD
            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD
            val dateRangeStr = if (clampedStart == clampedEnd) {
                clampedStart.format(FMT_SHORT_DATE)
            } else {
                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"
            }
            val timeStr = ShiftRequestsHelper.formatTimeRange(item)
            val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
            val detailParts = mutableListOf<String>()
            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())
            if (statusStr.isNotEmpty()) detailParts.add(statusStr)

            entries.add(
                RangeReqEntry(
                    label = "$dateRangeStr • ${ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }}",
                    detail = detailParts.joinToString(" • "),
                    statusCode = item.statusCode,
                    statusDescription = item.statusDescription,
                    targetDate = clampedStart,
                    endDate = if (clampedEnd.isAfter(clampedStart)) clampedEnd else null
                )
            )
        }

        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            val day = combinedMap[d]
            day?.requests?.forEach { req ->
                val alreadyInCached = overlappingCached.any { item ->
                    val f = item.dateFrom ?: return@any false
                    val t = item.dateTo ?: f
                    !d.isBefore(f) && !d.isAfter(t) &&
                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))
                }
                if (!alreadyInCached) {
                    entries.add(
                        RangeReqEntry(
                            label = "${d.format(FMT_SHORT_DATE)} • ${ShiftRequestsHelper.translateRequestTypeLabel(context, req.title)}",
                            detail = "",
                            statusCode = null,
                            statusDescription = "",
                            targetDate = d,
                            endDate = null
                        )
                    )
                }
            }
            d = d.plusDays(1)
        }

        return entries
    }

    internal fun formatRequestStatusBreakdown(context: Context, entries: List<RangeReqEntry>): String {
        var pending = 0
        var approved = 0
        var partial = 0
        var rejected = 0
        for (e in entries) {
            val code = e.statusCode ?: continue
            when (ShiftRequestsHelper.resolveStatusCode(code, e.statusDescription)) {
                10 -> pending++
                50 -> approved++
                40 -> partial++
                80 -> rejected++
            }
        }
        val parts = mutableListOf<String>()
        if (pending > 0) parts.add("$pending ${DemoModeHelper.str(context, R.string.req_status_pending).lowercase()}")
        if (approved > 0) parts.add("$approved ${DemoModeHelper.str(context, R.string.req_status_approved).lowercase()}")
        if (partial > 0) parts.add("$partial ${DemoModeHelper.str(context, R.string.req_status_partial).lowercase()}")
        if (rejected > 0) parts.add("$rejected ${DemoModeHelper.str(context, R.string.req_status_rejected).lowercase()}")
        return parts.joinToString("  •  ")
    }

    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {
        val entries = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap)
        if (entries.isEmpty()) return null

        val altBg = UiStyleHelper.cardAltHex(context)
        val defaultReqColors = UiStyleHelper.requestColors(context)
        val posColors = UiStyleHelper.positiveColors(context)
        val warnColors = UiStyleHelper.warningColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val infoColors = UiStyleHelper.infoColors(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }
        box.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_b12fdc7f)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        val hitStats = YearlyInsightsHelper.computeRequestHitStats(context, rangeStart, rangeEnd, strictStartInRange = false)
        val hitHeader = hitStats?.let { YearlyInsightsHelper.buildRequestHitRateHeader(context, it) }
        if (hitHeader != null) {
            box.addView(
                hitHeader,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
        }

        for (entry in entries) {
            val (itemBg, itemBd, itemFg) = when (entry.statusCode) {
                null -> defaultReqColors
                50 -> posColors
                40 -> warnColors
                80 -> negColors
                else -> infoColors
            }
            val itemFgColor = UiStyleHelper.parseColorCached(itemFg)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (onRequestClick != null) {
                    UiStyleHelper.rippleHairlineBg(context, itemBg, 10f, strokeHex = itemBd)
                } else {
                    UiStyleHelper.hairlineBg(context, itemBg, 10f, itemBd)
                }
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                if (onRequestClick != null) {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onRequestClick(entry.targetDate, entry.endDate)
                    }
                }
            }
            row.addView(
                TextView(context).apply {
                    text = entry.label
                    setTextColor(itemFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (entry.detail.isNotEmpty()) {
                row.addView(
                    TextView(context).apply {
                        text = entry.detail
                        setTextColor(itemFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            if (onRequestClick != null) {
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, itemFg))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 16), UiStyleHelper.dp(context, 16)).apply {
                        marginStart = UiStyleHelper.dp(context, 6)
                    }
                )
            }
            box.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 5)
                }
            )
        }


        return box
    }

    internal fun showPeriodWorkPercentDialog(
        context: Context,
        periodLabel: String,
        periodStart: LocalDate,
        suggestedPercent: Int? = null,
        onSaved: () -> Unit
    ) {
        SalarySettingsSheet.showPeriodWorkPercentDialog(context, periodLabel, periodStart, suggestedPercent, onSaved)
    }

    internal fun showPeriodPayoutDateDialog(
        context: Context,
        periodLabel: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        onSaved: () -> Unit
    ) {
        SalarySettingsSheet.showPeriodPayoutDateDialog(context, periodLabel, periodStart, periodEnd, onSaved)
    }

    internal fun buildMonthlyPaydayCardView(
        context: Context,
        paydayEst: MonthlyPaydayEstimate,
        onEditSalary: () -> Unit,
        onPeriodClick: ((PaydayPeriodItem) -> Unit)? = null,
        showEditButton: Boolean = true
    ): LinearLayout? {
        if (paydayEst.groups.isEmpty()) return null
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val posFgColor = UiStyleHelper.parseColorCached(posFg)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }

        val hdrRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
        }
        hdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.payday_card_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (showEditButton) {
            hdrRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_salary_chip_edit)
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showSalaryConfigDialog(context) { onEditSalary() }
                    }
                }
            )
        }
        box.addView(hdrRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val fmtDate = ShiftDomainUtils.FMT_DATE_SINGLE
        val monthSalaryEntry = ShiftAllowanceHelper.resolveSalaryForDate(context, paydayEst.targetMonth.atEndOfMonth())
        val monthWorkSummary = if (monthSalaryEntry != null && monthSalaryEntry.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
            ShiftAllowanceHelper.resolveWorkTimeSummaryForRange(
                context,
                paydayEst.targetMonth.atDay(1),
                paydayEst.targetMonth.atEndOfMonth()
            )
        } else {
            null
        }
        paydayEst.groups.forEachIndexed { gIdx, grp ->
            if (gIdx > 0) {
                box.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = UiStyleHelper.dp(context, 9)
                        bottomMargin = UiStyleHelper.dp(context, 9)
                    }
                )
            }
            val dateStr = grp.payoutDate.format(fmtDate)
            val grpKindLbl = DemoModeHelper.str(
                context,
                if (grp.isMainPayday) R.string.payday_group_main else R.string.payday_group_extra
            )
            val dateChipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 5))
            }
            dateChipRow.addView(
                TextView(context).apply {
                    text = "$dateStr  •  $grpKindLbl"
                    setTextColor(if (grp.isMainPayday) primaryColor else infoFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    if (!grp.isMainPayday) {
                        background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                        setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 2))
                    }
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(dateChipRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            fun addLine(label: String, value: String, valueColor: Int = primaryColor, bold: Boolean = false, onClick: (() -> Unit)? = null) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
                    if (onClick != null) {
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onClick()
                        }
                    }
                }
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(if (bold) primaryColor else secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                r.addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(valueColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) 13f else 12f)
                        setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            if (grp.basePayEuros > 0.0) {
                val baseLbl = if (grp.workTimePercent < 100) {
                    DemoModeHelper.str(context, R.string.payday_line_base_part, grp.workTimePercent)
                } else {
                    DemoModeHelper.str(context, R.string.payday_line_base_full)
                }
                addLine(baseLbl, ShiftAllowanceHelper.formatEuros(grp.basePayEuros, en))
            }

            for (pItem in grp.periods) {
                val pRange = "${pItem.periodStart.format(FMT_SHORT_DATE)}–${pItem.periodEnd.format(FMT_SHORT_DATE)}"
                val ovMark = if (pItem.isOverridden) " •" else ""
                val pLbl = if (pItem.hourlyBasePayEuros > 0.0) {
                    DemoModeHelper.str(context, R.string.payday_line_period_hourly, pRange) + ovMark
                } else {
                    DemoModeHelper.str(context, R.string.payday_line_period_allowances, pRange) + ovMark
                }
                val pVal = when {
                    !pItem.hasShiftData -> DemoModeHelper.str(context, R.string.payday_period_no_data)
                    pItem.totalEuros > 0.0 -> "+${ShiftAllowanceHelper.formatEuros(pItem.totalEuros, en)}"
                    else -> ShiftAllowanceHelper.formatEuros(0.0, en)
                }
                val pColor = when {
                    !pItem.hasShiftData -> mutedColor
                    pItem.totalEuros > 0.0 -> posFgColor
                    else -> mutedColor
                }
                addLine(
                    label = pLbl,
                    value = pVal,
                    valueColor = pColor,
                    bold = false,
                    onClick = onPeriodClick?.let { cb -> { cb(pItem) } }
                )
            }

            if (grp.vacationIncrementEuros > 0.0) {
                addLine(
                    DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                    "+~${ShiftAllowanceHelper.formatEuros(grp.vacationIncrementEuros, en)}",
                    valueColor = posFgColor
                )
            }
            if (grp.holidayBonusEuros > 0.0) {
                addLine(
                    DemoModeHelper.str(context, R.string.yearly_vac_bonus_label),
                    "+~${ShiftAllowanceHelper.formatEuros(grp.holidayBonusEuros, en)}",
                    valueColor = posFgColor
                )
            }
            val negFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
            if (grp.taxFreeBenefitDeductionEuros > 0.0) {
                addLine(
                    DemoModeHelper.str(context, R.string.payday_benefit_tax_free_row),
                    "−${ShiftAllowanceHelper.formatEuros(grp.taxFreeBenefitDeductionEuros, en)}",
                    valueColor = negFgColor
                )
            }
            if (grp.taxableBenefitOnTopEuros > 0.0) {
                addLine(
                    DemoModeHelper.str(context, R.string.payday_benefit_taxable_row),
                    "+${ShiftAllowanceHelper.formatEuros(grp.taxableBenefitOnTopEuros, en)}",
                    valueColor = mutedColor
                )
            }
            if (grp.netBenefitDeductionEuros > 0.0) {
                addLine(
                    DemoModeHelper.str(context, R.string.payday_benefit_net_ded_row),
                    "−${ShiftAllowanceHelper.formatEuros(grp.netBenefitDeductionEuros, en)}",
                    valueColor = negFgColor
                )
            }

            val totalBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, posBg, 10f, posBd)
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            }
            fun addTotalRow(lbl: String, valStr: String, bold: Boolean) {
                val tr = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 1), 0, UiStyleHelper.dp(context, 1))
                }
                tr.addView(
                    TextView(context).apply {
                        text = lbl
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                tr.addView(
                    TextView(context).apply {
                        text = valStr
                        setTextColor(if (bold) posFgColor else primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) 13.5f else 12f)
                        setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                totalBox.addView(tr)
            }

            val displayGross = if (grp.taxFreeBenefitDeductionEuros > 0.0) grp.cashGrossEuros else grp.grossEuros
            val displayGrossLbl = if (grp.taxFreeBenefitDeductionEuros > 0.0) {
                DemoModeHelper.str(context, R.string.payday_total_cash_gross)
            } else {
                DemoModeHelper.str(context, R.string.payday_total_gross)
            }
            addTotalRow(
                displayGrossLbl,
                "~${ShiftAllowanceHelper.formatEuros(displayGross, en)}",
                bold = grp.netEuros == null
            )
            val grpNet = grp.netEuros
            val dedLbl = grp.deductionPercentLabel
            if (grpNet != null && dedLbl != null) {
                val netLbl = if (grp.fixedMonthlyFeeApplied > 0.0) {
                    val fixedStr = "${ShiftAllowanceHelper.formatEuros(grp.fixedMonthlyFeeApplied, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                    DemoModeHelper.str(context, R.string.payday_total_net_with_fixed, dedLbl, fixedStr)
                } else {
                    DemoModeHelper.str(context, R.string.payday_total_net, dedLbl)
                }
                addTotalRow(
                    netLbl,
                    "~${ShiftAllowanceHelper.formatEuros(grpNet, en)}",
                    bold = true
                )
            }
            val grpEffH = grp.effectiveHourlyRate
            if (grpEffH != null && grpEffH > 0.0) {
                val effStr = ShiftAllowanceHelper.formatEuros(grpEffH, en)
                val ktaVal = if (grp.hourlyBoostPercent > 0) {
                    DemoModeHelper.str(context, R.string.allowance_effective_kta_boost, effStr, grp.hourlyBoostPercent)
                } else {
                    "$effStr/h"
                }
                addTotalRow(
                    DemoModeHelper.str(context, R.string.allowance_effective_kta_label),
                    ktaVal,
                    bold = true
                )
            }
            val grpBaseH = grp.baseHourlyRate
            if (grpBaseH != null && grpBaseH > 0.0) {
                val salaryEntry = monthSalaryEntry
                val rateStr = ShiftAllowanceHelper.formatEuros(grpBaseH, en)
                val rateBasisText = if (salaryEntry != null && salaryEntry.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && monthWorkSummary != null) {
                    val mVal = ShiftAllowanceHelper.formatEuros(salaryEntry.value, en)
                    val div = salaryEntry.monthlyDivisor
                    when {
                        monthWorkSummary.isMixed -> DemoModeHelper.str(
                            context,
                            R.string.payday_rate_basis_monthly_mixed_sub,
                            rateStr,
                            mVal,
                            div,
                            monthWorkSummary.minPercent,
                            monthWorkSummary.maxPercent,
                            monthWorkSummary.averagePercent
                        )
                        grp.workTimePercent < 100 -> DemoModeHelper.str(
                            context,
                            R.string.payday_rate_basis_monthly_part_sub,
                            rateStr,
                            mVal,
                            div,
                            grp.workTimePercent
                        )
                        else -> DemoModeHelper.str(
                            context,
                            R.string.payday_rate_basis_monthly_sub,
                            rateStr,
                            mVal,
                            div
                        )
                    }
                } else {
                    DemoModeHelper.str(context, R.string.payday_rate_basis_hourly_sub, rateStr)
                }
                totalBox.addView(
                    TextView(context).apply {
                        text = rateBasisText
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setPadding(0, UiStyleHelper.dp(context, 4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            box.addView(
                totalBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = UiStyleHelper.dp(context, 6)
                }
            )
        }

        val paydayBasisNotice = ShiftAllowanceHelper.resolveSalaryBasisNotice(
            context = context,
            rangeStart = paydayEst.targetMonth.atDay(1),
            rangeEnd = paydayEst.targetMonth.atEndOfMonth()
        )
        if (paydayBasisNotice != null) {
            val (nBg, nBd, nFg) = if (paydayBasisNotice.isWarning) {
                UiStyleHelper.warningColors(context)
            } else {
                UiStyleHelper.infoColors(context)
            }
            box.addView(
                TextView(context).apply {
                    text = paydayBasisNotice.text
                    setTextColor(UiStyleHelper.parseColorCached(nFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setLineSpacing(0f, 1.2f)
                    background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                    setPadding(
                        UiStyleHelper.dp(context, 9),
                        UiStyleHelper.dp(context, 6),
                        UiStyleHelper.dp(context, 9),
                        UiStyleHelper.dp(context, 6)
                    )
                    UiStyleHelper.applyTabularNums(this)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showSalaryConfigDialog(context) { onEditSalary() }
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = UiStyleHelper.dp(context, 7)
                }
            )
        }

        val ruleNoteRes = when (paydayEst.payoutRule) {
            ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END -> R.string.payday_note_rule_month_end
            ShiftAllowanceHelper.PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG -> R.string.payday_note_rule_min_lag
            else -> R.string.payday_note_rule_next_month
        }
        val noteText = if (paydayEst.anyMissingPeriodData) {
            "${DemoModeHelper.str(context, ruleNoteRes)} ${DemoModeHelper.str(context, R.string.payday_note_missing_history)}"
        } else {
            DemoModeHelper.str(context, ruleNoteRes)
        }
        box.addView(
            TextView(context).apply {
                text = noteText
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setLineSpacing(0f, 1.15f)
                setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
            }
        )
        return box
    }

    internal fun buildRangeVacationCardView(
        context: Context,
        vacEst: VacationPayEstimate?,
        rangeEnd: LocalDate,
        showHolidayBonus: Boolean = true,
        showEditButton: Boolean = true,
        onEditSalary: () -> Unit
    ): LinearLayout? {
        if (vacEst == null) return null
        val hasSalary = ShiftAllowanceHelper.hasMonthlySalaryForDate(context, rangeEnd)
        if (!hasSalary) return null

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val posFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }

        val hdrRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        hdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_vac_section_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (showEditButton) {
            hdrRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_salary_chip_edit)
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showSalaryConfigDialog(context) { onEditSalary() }
                    }
                }
            )
        }
        box.addView(hdrRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        fun addRow(title: String, sub: String, primaryVal: String, subVal: String? = null) {
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
            }
            val leftCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            leftCol.addView(
                TextView(context).apply {
                    text = title
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            if (sub.isNotBlank()) {
                leftCol.addView(
                    TextView(context).apply {
                        text = sub
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            r.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            rightCol.addView(
                TextView(context).apply {
                    text = primaryVal
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.END
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (!subVal.isNullOrBlank()) {
                rightCol.addView(
                    TextView(context).apply {
                        text = subVal
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            r.addView(rightCol)
            box.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        var shown = 0
        if (vacEst.incrementPercent > 0.0 && vacEst.vacationCalendarDays > 0) {
            shown++
            val pctStr = "${ShiftDomainUtils.formatDecimal(vacEst.incrementPercent * 100.0, en, 1)} %"
            val basisSub = YearlyReportExtrasHelper.formatVacationBasisSubtitle(context, vacEst, fallbackYear = rangeEnd.year)
            val incEur = vacEst.vacationIncrementEuros
            if (incEur != null && incEur > 0.0) {
                val baseSubVal = DemoModeHelper.str(context, R.string.yearly_vac_inc_days_val, pctStr, vacEst.vacationCalendarDays)
                val incNet = ShiftAllowanceHelper.estimateNetEuros(context, incEur, rangeEnd)
                val fullSubVal = if (incNet != null) {
                    "$baseSubVal • ${DemoModeHelper.str(context, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(incNet, en))}"
                } else {
                    baseSubVal
                }
                addRow(
                    title = DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                    sub = basisSub,
                    primaryVal = "+~${ShiftAllowanceHelper.formatEuros(incEur, en)}",
                    subVal = fullSubVal
                )
            } else {
                addRow(
                    title = DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                    sub = basisSub,
                    primaryVal = "+$pctStr"
                )
            }
        }

        val bonusEur = vacEst.holidayBonusEuros
        if (showHolidayBonus && bonusEur != null && bonusEur > 0.0) {
            shown++
            val bonusSub = YearlyReportExtrasHelper.formatHolidayBonusSubtitle(
                context = context,
                vac = vacEst,
                isMonthContext = true,
                isPayoutMonth = true
            )
            val bonusNet = ShiftAllowanceHelper.estimateNetEuros(context, bonusEur, rangeEnd)
            addRow(
                title = DemoModeHelper.str(context, R.string.yearly_vac_bonus_label),
                sub = bonusSub,
                primaryVal = "+~${ShiftAllowanceHelper.formatEuros(bonusEur, en)}",
                subVal = bonusNet?.let { DemoModeHelper.str(context, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(it, en)) }
            )
        }

        if (shown == 0) return null
        return box
    }

    fun showAllowanceBottomSheet(
        context: Context,
        periodTitle: String,
        summary: ShiftAllowanceSummary?,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,
        onDismissReturn: (() -> Unit)? = null,
        onSalaryUpdated: (() -> Unit)? = null,
        initialLoadedMonths: Set<String>? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val appCtxSheet = context.applicationContext
        val altBg = UiStyleHelper.cardAltHex(context)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)
        val monthNames = DemoModeHelper.strArray(context, R.array.months_full)

        val initialYm = YearMonth.from(rangeStart)
        var activeYm = initialYm
        var activeSummary: ShiftAllowanceSummary? = summary
        val workingMap = LinkedHashMap<LocalDate, CalendarDisplayDay>(combinedMap)
        val loadedMonthKeys = HashSet<String>().apply {
            initialLoadedMonths?.let { addAll(it) }
            if (summary != null) add(initialYm.toString())
        }
        val fetchedMonthKeys = HashSet<String>().apply {
            addAll(loadedMonthKeys)
            add(initialYm.toString())
        }

        var vacLoadJob: kotlinx.coroutines.Job? = null
        var monthNavJob: kotlinx.coroutines.Job? = null
        var renderGeneration = 0
        var lastComputedVacEst: VacationPayEstimate? = null
        var lastComputedBonusMonthFlag = false
        var navigatingToChild = false
        var returnedToParent = false
        var dialogRef: android.app.Dialog? = null

        val outerRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val navRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }
        val navTitleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val navTitleTv = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            UiStyleHelper.applyTabularNums(this)
        }
        val navSubTv = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        navTitleCol.addView(navTitleTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        navTitleCol.addView(navSubTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        lateinit var navigateMonth: (Int) -> Unit

        val btnPrevMonth = UiStyleHelper.createSheetNavArrowButton(context, "◀") {
            UiStyleHelper.performTickHaptic(it)
            navigateMonth(-1)
        }
        val btnNextMonth = UiStyleHelper.createSheetNavArrowButton(context, "▶") {
            UiStyleHelper.performTickHaptic(it)
            navigateMonth(1)
        }
        navRow.addView(btnPrevMonth, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 38), UiStyleHelper.dp(context, 32)))
        navRow.addView(
            navTitleCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiStyleHelper.dp(context, 8)
                marginEnd = UiStyleHelper.dp(context, 8)
            }
        )
        navRow.addView(btnNextMonth, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 38), UiStyleHelper.dp(context, 32)))
        outerRoot.addView(navRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val contentHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4))
        }
        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.72f)
            .toInt()
            .coerceAtLeast(UiStyleHelper.dp(context, 280))
        val monthScroll = UiStyleHelper.createMaxHeightScrollView(context, maxScrollH, contentHost)
        val swipeHost = UiStyleHelper.HorizontalSwipeFrameLayout(context) { dir ->
            navigateMonth(dir)
            true
        }
        swipeHost.addView(
            UiStyleHelper.wrapScrollWithTopEdgeFade(context, monthScroll),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        outerRoot.addView(swipeHost, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        fun formatMonthTitle(ym: YearMonth): String {
            val mName = monthNames.getOrNull(ym.monthValue - 1)?.takeIf { it.isNotBlank() }
                ?: return periodTitle
            return "$mName ${ym.year}"
        }

        val boundClick: ((LocalDate, LocalDate?) -> Unit)? = if (onRequestClick != null) {
            { reqStart, reqEnd ->
                navigatingToChild = true
                dialogRef?.dismiss()
                onRequestClick(reqStart, reqEnd)
            }
        } else {
            null
        }

        fun renderActiveMonth(slideDir: Int) {
            vacLoadJob?.cancel()
            vacLoadJob = null
            renderGeneration++
            val gen = renderGeneration
            lastComputedVacEst = null
            lastComputedBonusMonthFlag = false

            val curYm = activeYm
            val curStart = curYm.atDay(1)
            val curEnd = curYm.atEndOfMonth()
            val curSummary = activeSummary
            val vacDates = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(curStart, curEnd, workingMap)
            val vacCount = vacDates.size
            val reqCount = collectRangeRequests(context, curStart, curEnd, workingMap).size

            navTitleTv.text = if (curYm == initialYm && periodTitle.isNotBlank()) periodTitle else formatMonthTitle(curYm)
            navSubTv.text = if (curSummary != null) {
                val hoursStr = ScheduleShareHelper.formatHours(curSummary.totalMinutes, en)
                val word = DemoModeHelper.str(context, if (curSummary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
                "${curSummary.shiftCount} $word ($hoursStr h)"
            } else {
                val parts = ArrayList<String>(2)
                if (vacCount > 0) {
                    parts.add(
                        if (vacCount == 1) DemoModeHelper.str(context, R.string.vac_day_one)
                        else DemoModeHelper.str(context, R.string.vac_day_many, vacCount)
                    )
                }
                if (reqCount > 0) {
                    parts.add(
                        if (reqCount == 1) DemoModeHelper.str(context, R.string.req_count_one)
                        else DemoModeHelper.str(context, R.string.req_count_many, reqCount)
                    )
                }
                if (parts.isEmpty()) {
                    DemoModeHelper.str(context, R.string.month_summary_no_shifts_short)
                } else {
                    parts.joinToString(" • ")
                }
            }

            contentHost.removeAllViews()

            val weekdayHolidays = collectWeekdayHolidays(context, curStart, curEnd)
            if (weekdayHolidays.isNotEmpty()) {
                val holidayBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                    setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 10))
                }
                holidayBox.addView(
                    TextView(context).apply {
                        text = formatWeekdayHolidaysLabel(context, weekdayHolidays)
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                contentHost.addView(
                    holidayBox,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 10)
                    }
                )
            }

            var reloadVacCardRef: (() -> Unit)? = null
            val allowCardHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (curSummary != null) View.VISIBLE else View.GONE
            }
            fun reloadAllowCard() {
                if (curSummary == null) return
                allowCardHost.removeAllViews()
                allowCardHost.addView(
                    buildAllowanceCardView(
                        context = context,
                        summary = curSummary,
                        referenceDate = curEnd,
                        rangeStart = curStart,
                        rangeEnd = curEnd,
                        dayMap = workingMap,
                        onSalaryChanged = {
                            reloadVacCardRef?.invoke()
                            onSalaryUpdated?.invoke()
                        }
                    ),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 10)
                    }
                )
            }
            reloadAllowCard()
            contentHost.addView(
                allowCardHost,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )

            val paydayCardHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            contentHost.addView(
                paydayCardHost,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )

            val vacCardHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            contentHost.addView(
                vacCardHost,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )

            val monthReqBox = buildRequestsSummaryCardView(context, curStart, curEnd, workingMap, boundClick)
            if (monthReqBox != null) {
                contentHost.addView(
                    monthReqBox,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 10)
                    }
                )
            }

            val emptyStateCard = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.month_summary_empty_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(UiStyleHelper.dp(context, 16), UiStyleHelper.dp(context, 16), UiStyleHelper.dp(context, 16), UiStyleHelper.dp(context, 16))
                visibility = View.GONE
            }
            contentHost.addView(
                emptyStateCard,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )

            fun updateEmptyStateVisibility() {
                val hasContent = curSummary != null ||
                    monthReqBox != null ||
                    paydayCardHost.visibility == View.VISIBLE ||
                    vacCardHost.visibility == View.VISIBLE
                emptyStateCard.visibility = if (hasContent) View.GONE else View.VISIBLE
            }

            lateinit var reloadVacCard: () -> Unit
            fun renderPaydayCard(paydayEst: MonthlyPaydayEstimate?) {
                paydayCardHost.removeAllViews()
                val paydayCard = paydayEst?.let { pEst ->
                    buildMonthlyPaydayCardView(
                        context = context,
                        paydayEst = pEst,
                        showEditButton = curSummary == null,
                        onEditSalary = {
                            reloadAllowCard()
                            reloadVacCard()
                            onSalaryUpdated?.invoke()
                        },
                        onPeriodClick = { pItem ->
                            val pLbl = "${pItem.periodStart.format(FMT_SHORT_DATE)}–${pItem.periodEnd.format(FMT_SHORT_DATE)}"
                            showPeriodPayoutDateDialog(
                                context = context,
                                periodLabel = pLbl,
                                periodStart = pItem.periodStart,
                                periodEnd = pItem.periodEnd
                            ) {
                                val shouldShowPaydayNow = ShiftAllowanceHelper.isSalaryEstimatesActive(appCtxSheet) &&
                                    ShiftAllowanceHelper.isPaydayConfigured(appCtxSheet)
                                if (!shouldShowPaydayNow) {
                                    renderPaydayCard(null)
                                    updateEmptyStateVisibility()
                                } else {
                                    val dayMapSnap = HashMap(workingMap)
                                    val loadedSnap = HashSet(loadedMonthKeys)
                                    vacLoadJob?.cancel()
                                    vacLoadJob = AppCoroutines.launchIo {
                                        val updatedPayday = ShiftAllowanceHelper.computeMonthlyPaydayEstimate(
                                            context = appCtxSheet,
                                            targetYm = curYm,
                                            initialDayMap = dayMapSnap,
                                            vacEst = lastComputedVacEst,
                                            vacDaysCount = vacCount,
                                            isBonusPayoutMonth = lastComputedBonusMonthFlag,
                                            initialLoadedMonths = loadedSnap
                                        )
                                        withContext(Dispatchers.Main) {
                                            if (dialogRef?.isShowing != true || gen != renderGeneration) return@withContext
                                            reloadAllowCard()
                                            renderPaydayCard(updatedPayday)
                                            updateEmptyStateVisibility()
                                        }
                                    }
                                }
                                onSalaryUpdated?.invoke()
                            }
                        }
                    )
                }
                if (paydayCard != null) {
                    paydayCardHost.addView(
                        paydayCard,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiStyleHelper.dp(context, 10)
                        }
                    )
                    paydayCardHost.visibility = View.VISIBLE
                } else {
                    paydayCardHost.visibility = View.GONE
                }
            }

            reloadVacCard = {
                val hasMonthly = ShiftAllowanceHelper.hasMonthlySalaryForDate(appCtxSheet, curEnd)
                val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(appCtxSheet)
                val isBonusPayoutMonth = curStart.monthValue == bonusMonth &&
                    ShiftAllowanceHelper.resolveHolidayBonusRuleForYear(appCtxSheet, curEnd.year).let {
                        it.effectiveMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE && it.creditMonths > 0
                    }
                lastComputedBonusMonthFlag = isBonusPayoutMonth
                val shouldShowVac = hasMonthly && (vacCount > 0 || isBonusPayoutMonth)
                val shouldShowPayday = ShiftAllowanceHelper.isSalaryEstimatesActive(appCtxSheet) &&
                    ShiftAllowanceHelper.isPaydayConfigured(appCtxSheet)
                if (!shouldShowVac && !shouldShowPayday) {
                    lastComputedVacEst = null
                    renderPaydayCard(null)
                    vacCardHost.removeAllViews()
                    vacCardHost.visibility = View.GONE
                    updateEmptyStateVisibility()
                } else {
                    val dayMapSnap = HashMap(workingMap)
                    val loadedSnap = HashSet(loadedMonthKeys)
                    vacLoadJob?.cancel()
                    vacLoadJob = AppCoroutines.launchIo {
                        val est = if (shouldShowVac) {
                            YearlyReportExtrasHelper.computeRangeVacationPayEstimate(
                                context = appCtxSheet,
                                rangeStart = curStart,
                                rangeEnd = curEnd,
                                dayMap = dayMapSnap
                            )
                        } else {
                            null
                        }
                        val paydayEst = if (shouldShowPayday) {
                            ShiftAllowanceHelper.computeMonthlyPaydayEstimate(
                                context = appCtxSheet,
                                targetYm = curYm,
                                initialDayMap = dayMapSnap,
                                vacEst = est,
                                vacDaysCount = vacCount,
                                isBonusPayoutMonth = isBonusPayoutMonth,
                                initialLoadedMonths = loadedSnap
                            )
                        } else {
                            null
                        }
                        withContext(Dispatchers.Main) {
                            if (dialogRef?.isShowing != true || gen != renderGeneration) return@withContext
                            lastComputedVacEst = est
                            renderPaydayCard(paydayEst)
                            vacCardHost.removeAllViews()
                            val card = if (shouldShowVac) {
                                buildRangeVacationCardView(
                                    context = context,
                                    vacEst = est,
                                    rangeEnd = curEnd,
                                    showHolidayBonus = isBonusPayoutMonth,
                                    showEditButton = curSummary == null && paydayCardHost.visibility != View.VISIBLE,
                                    onEditSalary = {
                                        reloadAllowCard()
                                        reloadVacCard()
                                        onSalaryUpdated?.invoke()
                                    }
                                )
                            } else {
                                null
                            }
                            if (card != null) {
                                vacCardHost.addView(
                                    card,
                                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                        bottomMargin = UiStyleHelper.dp(context, 10)
                                    }
                                )
                                vacCardHost.visibility = View.VISIBLE
                            } else {
                                vacCardHost.visibility = View.GONE
                            }
                            updateEmptyStateVisibility()
                        }
                    }
                }
            }
            reloadVacCardRef = { reloadVacCard() }
            reloadVacCard()

            monthScroll.scrollTo(0, 0)
            if (slideDir != 0 && animEnabled) {
                contentHost.animate().cancel()
                contentHost.translationX = UiStyleHelper.dp(context, 24 * slideDir).toFloat()
                contentHost.alpha = 0.72f
                contentHost.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(150L)
                    .start()
            }
        }

        navigateMonth = { dir ->
            monthNavJob?.cancel()
            vacLoadJob?.cancel()
            activeYm = activeYm.plusMonths(dir.toLong())
            val reqYm = activeYm
            val reqKey = reqYm.toString()
            if (reqKey in fetchedMonthKeys) {
                activeSummary = ShiftAllowanceHelper.computeRangeAllowances(
                    context,
                    reqYm.atDay(1),
                    reqYm.atEndOfMonth(),
                    workingMap
                ).takeIf { it.shiftCount > 0 }
                renderActiveMonth(dir)
            } else {
                navTitleTv.text = formatMonthTitle(reqYm)
                navSubTv.text = "…"
                monthNavJob = AppCoroutines.launchIo {
                    val isDemo = DemoModeHelper.isDemoEnabled(appCtxSheet)
                    val demoShifts = lazy { DemoModeHelper.generateDemoWorkShifts(appCtxSheet) }
                    val fallbackShifts = lazy { CalendarSyncHelper.loadCachedShifts(appCtxSheet).orEmpty() }
                    val res = YearDataLoader.loadMonthDetailed(
                        appCtxSheet,
                        reqYm.year,
                        reqYm.monthValue,
                        isDemo,
                        demoShifts,
                        fallbackShifts
                    )
                    withContext(Dispatchers.Main) {
                        if (dialogRef?.isShowing != true || activeYm != reqYm) return@withContext
                        fetchedMonthKeys.add(reqKey)
                        res.data?.days?.let { workingMap.putAll(it) }
                        if (res.hasPrimarySource || (res.data != null && res.data.days.isNotEmpty())) {
                            loadedMonthKeys.add(reqKey)
                        }
                        activeSummary = ShiftAllowanceHelper.computeRangeAllowances(
                            context,
                            reqYm.atDay(1),
                            reqYm.atEndOfMonth(),
                            workingMap
                        ).takeIf { it.shiftCount > 0 }
                        renderActiveMonth(dir)
                    }
                }
            }
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = outerRoot,
            wrapInScrollView = false,
            dragHeaderExtraPx = UiStyleHelper.dp(context, 52),
            canChildScrollUp = { monthScroll.scrollY > 0 || monthScroll.canScrollVertically(-1) }
        )
        dialogRef = dialog

        fun returnOnce() {
            if (!returnedToParent && onDismissReturn != null) {
                returnedToParent = true
                onDismissReturn.invoke()
            }
        }
        dialog.setOnDismissListener {
            monthNavJob?.cancel()
            monthNavJob = null
            vacLoadJob?.cancel()
            vacLoadJob = null
            if (!navigatingToChild) {
                returnOnce()
            }
        }

        val closeBtn = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                navigatingToChild = false
                dialog.dismiss()
            }
        }
        outerRoot.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 6)
                marginStart = UiStyleHelper.dp(context, 20)
                marginEnd = UiStyleHelper.dp(context, 20)
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )
        dialog.show()
        renderActiveMonth(slideDir = 0)
    }
}
