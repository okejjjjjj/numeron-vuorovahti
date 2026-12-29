package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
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
        onSalaryChanged: (() -> Unit)? = null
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
            val salaryActive = ShiftAllowanceHelper.isSalaryEstimatesActive(context)
            val isThreeWeekPeriod = rangeStart != null && rangeEnd != null &&
                ChronoUnit.DAYS.between(rangeStart, rangeEnd) == 20L
            val paidHolidayMins = if (salaryActive && !isThreeWeekPeriod && summary.totalMinutes > 0 && rangeStart != null && rangeEnd != null) {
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
                    precomputedSummary = summary,
                    paidHolidayMinutes = paidHolidayMins
                )
            } else {
                ShiftAllowanceHelper.computeEuroEstimate(
                    context = context,
                    summary = summary,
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
                    totalWorkedMinutes = summary.totalMinutes,
                    dayMap = dayMap,
                    periodBalance = periodBalance,
                    hourlyRate = euroEst?.hourlyRate,
                    workTimePercent = effectiveWorkPct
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
            headerRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_87284bea)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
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

            addRow(DemoModeHelper.str(context, R.string.ui_01a2b3ff), summary.eveningMinutes, UiStyleHelper.allowanceEveningDotHex(context), euroEst?.eveningEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_b9dc9dcb), summary.nightMinutes, UiStyleHelper.allowanceNightDotHex(context), euroEst?.nightEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_1ae30146), summary.saturdayMinutes, UiStyleHelper.allowanceSaturdayDotHex(context), euroEst?.saturdayEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_3faf5537), summary.sundayMinutes, UiStyleHelper.allowanceSundayDotHex(context), euroEst?.sundayEuros)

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
                if (isThreeWeekPeriod) {
                    val hasPeriodCashExtras = addCashTotal > 0.0 || otCashTotal > 0.0
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                        "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps, en)}",
                        boldValue = !hasPeriodCashExtras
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
                            "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps + addCashTotal + otCashTotal, en)}",
                            boldValue = true
                        )
                    }
                } else {
                    addEuroLine(
                        DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                        "+${ShiftAllowanceHelper.formatEuros(allowancesAndComps, en)}",
                        boldValue = true
                    )
                    val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(summary.totalMinutes, en)
                    val grossLabel = if (euroEst.paidHolidayMinutes > 0) {
                        val holHoursStr = ShiftDomainUtils.formatHoursDecimal(euroEst.paidHolidayMinutes, en)
                        DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate_with_holidays, totalHoursStr, holHoursStr)
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr)
                    }
                    addEuroLine(
                        grossLabel,
                        ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),
                        boldValue = false
                    )
                }
                if (summary.totalMinutes > 0 && euroEst.hourlyRate > 0.0) {
                    val workedHours = summary.totalMinutes / 60.0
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
                val applied = euroEst.appliedEntry
                val mode = applied?.mode ?: ShiftAllowanceHelper.getSalaryMode(context)
                val rateStr = ShiftAllowanceHelper.formatEuros(euroEst.hourlyRate, en)
                val rateSub = if (mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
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
                euroBox.addView(
                    TextView(context).apply {
                        text = rateSub
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setPadding(0, UiStyleHelper.dp(context, 3), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(
                    euroBox,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = UiStyleHelper.dp(context, 7)
                    }
                )
            }

            if (summary.dstAdjustmentMinutes != 0) {
                val dstDeltaStr = PeriodBalanceManager.formatSignedExact(context, summary.dstAdjustmentMinutes)
                val dstSeasonLabel = if (summary.dstAdjustmentMinutes > 0) {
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

            box.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_ac99151d)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
                }
            )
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

        box.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_7f28c9f7)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            }
        )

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

    internal fun buildRangeVacationCardView(
        context: Context,
        vacEst: VacationPayEstimate?,
        vacDaysCount: Int,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        showHolidayBonus: Boolean = true,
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
                addRow(
                    title = DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                    sub = basisSub,
                    primaryVal = "+~${ShiftAllowanceHelper.formatEuros(incEur, en)}",
                    subVal = DemoModeHelper.str(context, R.string.yearly_vac_inc_days_val, pctStr, vacEst.vacationCalendarDays)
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
            addRow(
                title = DemoModeHelper.str(context, R.string.yearly_vac_bonus_label),
                sub = bonusSub,
                primaryVal = "+~${ShiftAllowanceHelper.formatEuros(bonusEur, en)}"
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
        onSalaryUpdated: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }

        val vacDates = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(rangeStart, rangeEnd, combinedMap)
        val vacCount = vacDates.size
        val subtitleText = if (summary != null) {
            val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
            val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
        } else {
            val reqCount = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap).size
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
                "$periodTitle  •  ${DemoModeHelper.str(context, R.string.yearly_vac_section_kicker)}"
            } else {
                "$periodTitle  •  ${parts.joinToString(" • ")}"
            }
        }
        root.addView(
            TextView(context).apply {
                text = subtitleText
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val weekdayHolidays = collectWeekdayHolidays(context, rangeStart, rangeEnd)
        if (weekdayHolidays.isNotEmpty()) {
            val holidayBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 14f)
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
            root.addView(
                holidayBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        var reloadVacCardRef: (() -> Unit)? = null
        if (summary != null) {
            root.addView(
                buildAllowanceCardView(
                    context = context,
                    summary = summary,
                    referenceDate = rangeEnd,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd,
                    dayMap = combinedMap,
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

        val vacCardHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(
            vacCardHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val appCtxSheet = context.applicationContext
        var vacLoadJob: kotlinx.coroutines.Job? = null
        fun reloadVacCard() {
            val hasMonthly = ShiftAllowanceHelper.hasMonthlySalaryForDate(appCtxSheet, rangeEnd)
            val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(appCtxSheet)
            val isBonusPayoutMonth = rangeStart.monthValue == bonusMonth &&
                ShiftAllowanceHelper.getHolidayBonusMode(appCtxSheet) != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE
            if (!hasMonthly || (vacCount <= 0 && !isBonusPayoutMonth)) {
                vacCardHost.removeAllViews()
                vacCardHost.visibility = View.GONE
                return
            }
            vacLoadJob?.cancel()
            vacLoadJob = AppCoroutines.launchIo {
                val est = YearlyReportExtrasHelper.computeRangeVacationPayEstimate(
                    context = appCtxSheet,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd,
                    dayMap = combinedMap
                )
                withContext(Dispatchers.Main) {
                    if (!dialog.isShowing) return@withContext
                    vacCardHost.removeAllViews()
                    val card = buildRangeVacationCardView(
                        context = context,
                        vacEst = est,
                        vacDaysCount = vacCount,
                        rangeStart = rangeStart,
                        rangeEnd = rangeEnd,
                        showHolidayBonus = isBonusPayoutMonth,
                        onEditSalary = {
                            reloadVacCard()
                            onSalaryUpdated?.invoke()
                        }
                    )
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
                }
            }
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
            vacLoadJob?.cancel()
            vacLoadJob = null
            if (!navigatingToChild) {
                returnOnce()
            }
        }

        val boundClick: ((LocalDate, LocalDate?) -> Unit)? = if (onRequestClick != null) {
            { reqStart, reqEnd ->
                navigatingToChild = true
                dialog.dismiss()
                onRequestClick(reqStart, reqEnd)
            }
        } else {
            null
        }

        val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, boundClick)
        if (monthReqBox != null) {
            root.addView(
                monthReqBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        val closeBtn = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                navigatingToChild = false
                dialog.dismiss()
            }
        }
        root.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))
        )
        reloadVacCardRef = ::reloadVacCard
        dialog.show()
        reloadVacCard()
    }
}
