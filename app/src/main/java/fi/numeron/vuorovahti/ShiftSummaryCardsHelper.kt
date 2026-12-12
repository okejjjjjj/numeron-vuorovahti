package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import android.app.DatePickerDialog
import android.graphics.Color
import java.util.Locale
import kotlin.math.abs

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
        rangeEnd: LocalDate? = null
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
            val paidHolidayMins = if (summary.totalMinutes > 0 && rangeStart != null && rangeEnd != null) {
                collectWeekdayHolidays(context, rangeStart, rangeEnd).size * ShiftAllowanceHelper.ARKIPYHA_REDUCTION_MINUTES
            } else {
                0
            }
            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(
                context = context,
                summary = summary,
                referenceDate = referenceDate,
                paidHolidayMinutes = paidHolidayMins
            )
            val rangeComps = if (rangeStart != null && rangeEnd != null) {
                DayNotesManager.getCompensationsInRange(context, rangeStart, rangeEnd)
            } else {
                emptyMap()
            }
            val extraCompTotal = rangeComps.values.sumOf { it.amountEuros }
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
            val salaryChip = TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (euroEst != null) R.string.allowance_salary_chip_edit else R.string.allowance_salary_chip_add
                )
                setTextColor(if (euroEst != null) posFgColor else accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    showSalaryConfigDialog(context) { populate() }
                }
            }
            headerRow.addView(
                salaryChip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiStyleHelper.dp(context, 6)
                }
            )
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
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached(accentHex))
                    }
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
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached(UiStyleHelper.compensationDotHex(context)))
                    }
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

                addEuroLine(
                    DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                    "+${ShiftAllowanceHelper.formatEuros(euroEst.totalAllowanceEuros + extraCompTotal, en)}",
                    boldValue = true
                )
                val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(summary.totalMinutes, en)
                val grossLabel = if (euroEst.paidHolidayMinutes > 0) {
                    val holHoursStr = PeriodBalanceManager.formatHoursDecimal(euroEst.paidHolidayMinutes, en)
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate_with_holidays, totalHoursStr, holHoursStr)
                } else {
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr)
                }
                addEuroLine(
                    grossLabel,
                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),
                    boldValue = false
                )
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
                    DemoModeHelper.str(context, R.string.allowance_euro_rate_monthly_sub, rateStr, mVal, div)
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

    private fun showSalaryScopeConfirmDialog(
        context: Context,
        onChoose: (applyToOlder: Boolean, effectiveFrom: LocalDate) -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val defaultStart = LocalDate.now().withDayOfMonth(1)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_scope_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_scope_body)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 14))
            }
        )

        val confirmDialog = UiStyleHelper.createBottomSheetDialog(context, root)

        val btnPickDate = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_scope_pick_date)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                confirmDialog.dismiss()
                val picker = DatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        val pickedDate = LocalDate.of(y, m + 1, d)
                        onChoose(false, pickedDate)
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(
                                context,
                                R.string.allowance_salary_effective_saved,
                                pickedDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    defaultStart.year,
                    defaultStart.monthValue - 1,
                    defaultStart.dayOfMonth
                )
                picker.setTitle(DemoModeHelper.str(context, R.string.allowance_salary_effective_date_title))
                picker.show()
            }
        }
        root.addView(
            btnPickDate,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        val btnUpdateOlder = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_scope_update_older)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                confirmDialog.dismiss()
                onChoose(true, defaultStart)
            }
        }
        root.addView(
            btnUpdateOlder,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44))
        )

        confirmDialog.show()
    }

    private fun showSalaryConfigDialog(context: Context, onSaved: () -> Unit) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)

        val initialMode = ShiftAllowanceHelper.getSalaryMode(context)
        var selectedMode = initialMode
        val initialVal = ShiftAllowanceHelper.getSalaryValue(context)
        val initialDiv = ShiftAllowanceHelper.getMonthlyDivisor(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
            }
        )

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
        }
        val btnMonthly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_monthly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnHourly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_hourly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        modeRow.addView(btnMonthly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        modeRow.addView(btnHourly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f))
        root.addView(modeRow)

        val lblAmount = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        root.addView(lblAmount)

        val editAmount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            if (initialVal > 0.0) {
                val sep = if (en) "." else ","
                setText(String.format(Locale.US, "%.2f", initialVal).replace(".", sep))
            }
        }
        root.addView(editAmount, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 10) })

        val divisorSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        val editDivisor = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
            setText(initialDiv.toString())
        }
        divisorSection.addView(editDivisor, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 4) })
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            }
        )
        root.addView(divisorSection)

        fun updateModeUi() {
            val isMonthly = selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            btnMonthly.background = if (isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnMonthly.setTextColor(if (isMonthly) UiStyleHelper.parseColorCached(iFg) else secondaryColor)

            btnHourly.background = if (!isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnHourly.setTextColor(if (!isMonthly) UiStyleHelper.parseColorCached(iFg) else secondaryColor)

            lblAmount.text = DemoModeHelper.str(
                context,
                if (isMonthly) R.string.allowance_salary_amount_monthly else R.string.allowance_salary_amount_hourly
            )
            editAmount.hint = if (isMonthly) "2850" else "17,50"
            divisorSection.visibility = if (isMonthly) View.VISIBLE else View.GONE
        }

        btnMonthly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            updateModeUi()
        }
        btnHourly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_HOURLY
            updateModeUi()
        }
        updateModeUi()

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyleHelper.dp(context, 4), 0, 0)
        }
        if (initialVal > 0.0) {
            val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
            val btnClear = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(nFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, nBg, 10f, strokeHex = nBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    ShiftAllowanceHelper.clearSalarySettings(context)
                    dialog.dismiss()
                    onSaved()
                }
            }
            actionRow.addView(btnClear, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val parsed = ShiftDomainUtils.parsePositiveDecimal(editAmount.text?.toString())
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_salary_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val div = editDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                    ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
                val changedExisting = initialVal > 0.0 && (
                    selectedMode != initialMode ||
                        abs(parsed - initialVal) >= 0.005 ||
                        (selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && div != initialDiv)
                    )
                if (changedExisting) {
                    dialog.dismiss()
                    showSalaryScopeConfirmDialog(context) { applyToOlder, effectiveFrom ->
                        ShiftAllowanceHelper.saveSalarySettings(
                            context = context,
                            mode = selectedMode,
                            value = parsed,
                            monthlyDivisor = div,
                            applyToOlder = applyToOlder,
                            effectiveFrom = effectiveFrom
                        )
                        onSaved()
                    }
                } else {
                    ShiftAllowanceHelper.saveSalarySettings(
                        context = context,
                        mode = selectedMode,
                        value = parsed,
                        monthlyDivisor = div,
                        applyToOlder = true
                    )
                    dialog.dismiss()
                    onSaved()
                }
            }
        }
        actionRow.addView(btnSave, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f))
        root.addView(actionRow)
        dialog.show()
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

    fun showAllowanceBottomSheet(
        context: Context,
        periodTitle: String,
        summary: ShiftAllowanceSummary?,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }

        val subtitleText = if (summary != null) {
            val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
            val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
        } else {
            val reqCount = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap).size
            val reqLabel = if (reqCount == 1) {
                DemoModeHelper.str(context, R.string.req_count_one)
            } else {
                DemoModeHelper.str(context, R.string.req_count_many, reqCount)
            }
            "$periodTitle  •  $reqLabel"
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

        if (summary != null) {
            root.addView(
                buildAllowanceCardView(context, summary, referenceDate = rangeEnd, rangeStart = rangeStart, rangeEnd = rangeEnd),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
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
        dialog.show()
    }
}
