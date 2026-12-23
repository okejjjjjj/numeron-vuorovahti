package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs

/**
 * Vuosikoosteen laajennukset:
 * - Vuosivertailu edelliseen vuoteen (esim. 2026 vs 2025)
 * - Interaktiivinen 12 kuukauden pylväskaavio työtunneista (Tammi–Joulu)
 * - Vuoden haittatyölisätunnit (ilta, yö, la, su/pyhä), euroarviot ja kertakorvaukset
 */
object YearlyReportExtrasHelper {

    data class YearlyAllowanceBreakdown(
        val eveningMinutes: Int,
        val nightMinutes: Int,
        val saturdayMinutes: Int,
        val sundayMinutes: Int,
        val totalAllowanceMinutes: Int,
        val eveningEuros: Double?,
        val nightEuros: Double?,
        val saturdayEuros: Double?,
        val sundayEuros: Double?,
        val totalAllowanceEuros: Double?,
        val compensationCount: Int,
        val compensationTotalEuros: Double,
        val combinedEuros: Double?,
        val baseHourlyRate: Double? = null,
        val effectiveHourlyRate: Double? = null
    )

    data class YearComparisonData(
        val prevYear: Int,
        val curCoveredMonths: Int,
        val prevCoveredMonths: Int,
        val workedDaysDiff: Int,
        val totalMinutesDiff: Int,
        val sickDaysDiff: Int,
        val allowanceMinutesDiff: Int,
        val commuteKmDiff: Double?
    )

    data class YearlyExtrasData(
        val monthlyMinutes: IntArray,
        val monthlyShifts: IntArray,
        val allowances: YearlyAllowanceBreakdown,
        val commuteTotalKm: Double,
        val comparison: YearComparisonData?,
        val weekdayWorkedDays: IntArray = IntArray(7),
        val weekdayMinutes: IntArray = IntArray(7)
    )

    fun computeExtras(
        context: Context,
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        workedDays: Int,
        totalMinutes: Int,
        sickDays: Int,
        coveredMonths: Int,
        units: List<YearlyReportHelper.UnitStats>,
        prevReport: YearlyReportHelper.YearlyReportData?
    ): YearlyExtrasData {
        val monthlyMinutes = IntArray(12)
        val monthlyShifts = IntArray(12)
        val weekdayWorkedDays = IntArray(7)
        val weekdayMinutes = IntArray(7)

        for ((date, day) in allDays) {
            if (date.year != year || day.shifts.isEmpty()) continue
            val mIdx = (date.monthValue - 1).coerceIn(0, 11)
            val dowIdx = (date.dayOfWeek.value - 1).coerceIn(0, 6)
            weekdayWorkedDays[dowIdx]++
            for (sh in day.shifts) {
                val shMins = ShiftDomainUtils.shiftDurationMinutes(date, sh)
                monthlyMinutes[mIdx] += shMins
                monthlyShifts[mIdx]++
                weekdayMinutes[dowIdx] += shMins
            }
        }

        // Lasketaan lisätunnit ja euroarviot kuukausittain, jotta kesken vuoden voimaan
        // tulleet palkankorotukset (SalaryHistoryEntry) huomioidaan tarkasti.
        var evMin = 0
        var niMin = 0
        var saMin = 0
        var suMin = 0
        var evEurSum = 0.0
        var niEurSum = 0.0
        var saEurSum = 0.0
        var suEurSum = 0.0
        var hasAnyEuro = false
        var weightedBaseRateSum = 0.0
        var weightedBaseMinutes = 0

        for (month in 1..12) {
            val ym = YearMonth.of(year, month)
            val mStart = ym.atDay(1)
            val mEnd = ym.atEndOfMonth()
            val summary = ShiftAllowanceHelper.computeRangeAllowances(mStart, mEnd, allDays)
            if (summary.shiftCount <= 0) continue
            evMin += summary.eveningMinutes
            niMin += summary.nightMinutes
            saMin += summary.saturdayMinutes
            suMin += summary.sundayMinutes

            val est = ShiftAllowanceHelper.computeEuroEstimate(
                context = context,
                summary = summary,
                referenceDate = mStart
            )
            if (est != null) {
                hasAnyEuro = true
                evEurSum += est.eveningEuros
                niEurSum += est.nightEuros
                saEurSum += est.saturdayEuros
                suEurSum += est.sundayEuros
                if (summary.totalMinutes > 0 && est.hourlyRate > 0.0) {
                    weightedBaseRateSum += est.hourlyRate * summary.totalMinutes
                    weightedBaseMinutes += summary.totalMinutes
                }
            }
        }

        val totalAllowMin = evMin + niMin + saMin + suMin
        val totalAllowEur = if (hasAnyEuro) evEurSum + niEurSum + saEurSum + suEurSum else null

        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31)
        val comps = DayNotesManager.getCompensationsInRange(context, yearStart, yearEnd)
        val compTotal = comps.values.sumOf { it.amountEuros }

        val combinedEur = when {
            totalAllowEur != null -> totalAllowEur + compTotal
            compTotal > 0.0 -> compTotal
            else -> null
        }

        val allowances = YearlyAllowanceBreakdown(
            eveningMinutes = evMin,
            nightMinutes = niMin,
            saturdayMinutes = saMin,
            sundayMinutes = suMin,
            totalAllowanceMinutes = totalAllowMin,
            eveningEuros = if (hasAnyEuro) evEurSum else null,
            nightEuros = if (hasAnyEuro) niEurSum else null,
            saturdayEuros = if (hasAnyEuro) saEurSum else null,
            sundayEuros = if (hasAnyEuro) suEurSum else null,
            totalAllowanceEuros = totalAllowEur,
            compensationCount = comps.size,
            compensationTotalEuros = compTotal,
            combinedEuros = combinedEur,
            baseHourlyRate = if (weightedBaseMinutes > 0) weightedBaseRateSum / weightedBaseMinutes.toDouble() else null,
            effectiveHourlyRate = if (weightedBaseMinutes > 0 && combinedEur != null) {
                (weightedBaseRateSum / weightedBaseMinutes.toDouble()) + (combinedEur / (weightedBaseMinutes / 60.0))
            } else {
                null
            }
        )

        val commuteMap = YearlyReportHelper.getUnitCommuteKmMap(context)
        val commuteTotalKm = units.sumOf { u ->
            val oneWay = commuteMap[u.unitName] ?: 0.0
            u.workedDays * 2.0 * oneWay
        }

        val comparison = if (prevReport != null && prevReport.workedDays > 0 && workedDays > 0) {
            val prevExtras = prevReport.extras
            val prevAllowMin = prevExtras?.allowances?.totalAllowanceMinutes ?: 0
            val prevCommuteKm = prevExtras?.commuteTotalKm ?: 0.0
            val kmDiff = if (commuteTotalKm > 0.0 && prevCommuteKm > 0.0) {
                commuteTotalKm - prevCommuteKm
            } else {
                null
            }
            YearComparisonData(
                prevYear = prevReport.year,
                curCoveredMonths = coveredMonths,
                prevCoveredMonths = prevReport.coveredMonths,
                workedDaysDiff = workedDays - prevReport.workedDays,
                totalMinutesDiff = totalMinutes - prevReport.totalMinutes,
                sickDaysDiff = sickDays - prevReport.sickDays,
                allowanceMinutesDiff = totalAllowMin - prevAllowMin,
                commuteKmDiff = kmDiff
            )
        } else {
            null
        }

        return YearlyExtrasData(
            monthlyMinutes = monthlyMinutes,
            monthlyShifts = monthlyShifts,
            allowances = allowances,
            commuteTotalKm = commuteTotalKm,
            comparison = comparison,
            weekdayWorkedDays = weekdayWorkedDays,
            weekdayMinutes = weekdayMinutes
        )
    }



    private fun formatSignedInt(diff: Int): String = when {
        diff > 0 -> "+$diff"
        diff < 0 -> "−${abs(diff)}"
        else -> "±0"
    }

    private fun formatSignedHours(diffMinutes: Int, en: Boolean): String {
        val sep = ShiftDomainUtils.decimalSeparator(en)
        if (diffMinutes == 0) return "±0${sep}0 h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absStr = ShiftDomainUtils.formatHoursDecimal(abs(diffMinutes), en)
        return "$sign$absStr h"
    }

    private fun formatSignedKm(diffKm: Double, en: Boolean): String {
        val sep = ShiftDomainUtils.decimalSeparator(en)
        val rounded = abs(diffKm)
        if (rounded < 0.05) return "±0 km"
        val sign = if (diffKm > 0) "+" else "−"
        val raw = if (rounded >= 100.0 || abs(rounded - rounded.toLong().toDouble()) < 0.05) {
            String.format(Locale.US, "%,.0f", rounded)
        } else {
            String.format(Locale.US, "%,.1f", rounded)
        }
        return "$sign${raw.replace(",", " ").replace(".", sep)} km"
    }

    fun appendComparisonAndBarChart(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData
    ) {
        val extras = report.extras ?: return
        fun dp(v: Int): Int = context.dp(v)

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val posColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        val negColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))

        // 1. Vuosivertailu (esim. 2026 vs 2025)
        extras.comparison?.let { cmp ->
            val cmpHeaderRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(6))
            }
            cmpHeaderRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cmp_header, report.year, cmp.prevYear)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            if (cmp.curCoveredMonths != cmp.prevCoveredMonths) {
                cmpHeaderRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_cmp_months_note, cmp.curCoveredMonths, cmp.prevCoveredMonths)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            parent.addView(cmpHeaderRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val posAccentHex = UiStyleHelper.positiveAccentHex(context)
            val negAccentHex = UiStyleHelper.negativeAccentHex(context)

            val rows = ArrayList<Pair<Triple<String, String, Int>, String>>()
            rows.add(
                Triple(
                    DemoModeHelper.str(context, R.string.yearly_stat_worked_days),
                    DemoModeHelper.str(context, R.string.yearly_cmp_days_fmt, formatSignedInt(cmp.workedDaysDiff)),
                    when {
                        cmp.workedDaysDiff > 0 -> posColor
                        cmp.workedDaysDiff < 0 -> secondaryColor
                        else -> mutedColor
                    }
                ) to if (cmp.workedDaysDiff > 0) posAccentHex else accentHex
            )
            rows.add(
                Triple(
                    DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours),
                    formatSignedHours(cmp.totalMinutesDiff, en),
                    when {
                        cmp.totalMinutesDiff > 0 -> posColor
                        cmp.totalMinutesDiff < 0 -> secondaryColor
                        else -> mutedColor
                    }
                ) to if (cmp.totalMinutesDiff > 0) posAccentHex else accentHex
            )
            rows.add(
                Triple(
                    DemoModeHelper.str(context, R.string.yearly_stat_sick_days),
                    DemoModeHelper.str(context, R.string.yearly_cmp_days_fmt, formatSignedInt(cmp.sickDaysDiff)),
                    when {
                        cmp.sickDaysDiff < 0 -> posColor
                        cmp.sickDaysDiff > 0 -> negColor
                        else -> mutedColor
                    }
                ) to when {
                    cmp.sickDaysDiff < 0 -> posAccentHex
                    cmp.sickDaysDiff > 0 -> negAccentHex
                    else -> accentHex
                }
            )
            if (extras.allowances.totalAllowanceMinutes > 0 || cmp.allowanceMinutesDiff != 0) {
                rows.add(
                    Triple(
                        DemoModeHelper.str(context, R.string.yearly_cmp_allowances),
                        formatSignedHours(cmp.allowanceMinutesDiff, en),
                        when {
                            cmp.allowanceMinutesDiff > 0 -> posColor
                            cmp.allowanceMinutesDiff < 0 -> secondaryColor
                            else -> mutedColor
                        }
                    ) to if (cmp.allowanceMinutesDiff > 0) posAccentHex else accentHex
                )
            }
            if (cmp.commuteKmDiff != null) {
                rows.add(
                    Triple(
                        DemoModeHelper.str(context, R.string.yearly_cmp_commute),
                        formatSignedKm(cmp.commuteKmDiff, en),
                        if (abs(cmp.commuteKmDiff) < 0.05) mutedColor else primaryColor
                    ) to accentHex
                )
            }

            fun buildCmpTile(lbl: String, valStr: String, valColor: Int, tileAccentHex: String, wide: Boolean): LinearLayout {
                return LinearLayout(context).apply {
                    orientation = if (wide) HORIZONTAL else VERTICAL
                    if (wide) gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = altBg,
                        radiusDp = 13f,
                        accentHex = tileAccentHex,
                        strong = false
                    )
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    addView(
                        TextView(context).apply {
                            text = lbl
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            maxLines = 1
                        },
                        if (wide) LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f) else LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    addView(
                        TextView(context).apply {
                            text = valStr
                            setTextColor(valColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 17f else 19f)
                            setTypeface(typeface, Typeface.BOLD)
                            includeFontPadding = false
                            if (!wide) setPadding(0, dp(4), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
            }

            val cmpGrid = LinearLayout(context).apply { orientation = VERTICAL }
            var rIdx = 0
            while (rIdx < rows.size) {
                val (leftTriple, leftAcc) = rows[rIdx]
                if (rIdx + 1 < rows.size) {
                    val (rightTriple, rightAcc) = rows[rIdx + 1]
                    val pairRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                    pairRow.addView(
                        buildCmpTile(leftTriple.first, leftTriple.second, leftTriple.third, leftAcc, wide = false),
                        LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) }
                    )
                    pairRow.addView(
                        buildCmpTile(rightTriple.first, rightTriple.second, rightTriple.third, rightAcc, wide = false),
                        LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(4) }
                    )
                    cmpGrid.addView(
                        pairRow,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            if (rIdx + 2 < rows.size) bottomMargin = dp(8)
                        }
                    )
                    rIdx += 2
                } else {
                    cmpGrid.addView(
                        buildCmpTile(leftTriple.first, leftTriple.second, leftTriple.third, leftAcc, wide = true),
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    rIdx++
                }
            }
            parent.addView(cmpGrid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        // 2. 12 kuukauden pylväskaavio työtunneista
        if (report.totalShifts > 0 && extras.monthlyMinutes.any { it > 0 }) {
            val activeMonths = extras.monthlyMinutes.count { it > 0 }.coerceAtLeast(1)
            val avgMins = report.totalMinutes / activeMonths
            val avgStr = DemoModeHelper.str(
                context,
                R.string.yearly_monthly_chart_avg,
                ShiftDomainUtils.formatHoursDecimal(avgMins, en)
            )
            val fullMonths = DemoModeHelper.strArray(context, R.array.months_full)
            val shortMonths = DemoModeHelper.strArray(context, R.array.months_short)

            val chartHeaderRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(6))
            }
            chartHeaderRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_monthly_chart_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val chartDetailTv = TextView(context).apply {
                text = avgStr
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
            chartHeaderRow.addView(chartDetailTv)
            parent.addView(chartHeaderRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val barCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.cardCornerAccentBg(
                    context = context,
                    fillHex = altBg,
                    radiusDp = 14f,
                    accentHex = accentHex,
                    strong = false
                )
                setPadding(dp(10), dp(10), dp(10), dp(8))
            }
            val barChart = MonthlyHoursBarChartView(
                context = context,
                monthlyMinutes = extras.monthlyMinutes,
                monthInitials = Array(12) { idx ->
                    shortMonths.getOrElse(idx) { "${idx + 1}" }.take(1).uppercase(DemoModeHelper.appLocale(context))
                },
                en = en,
                animateEnabled = UiStyleHelper.areAnimationsEnabled(context),
                onMonthSelected = { mIdx ->
                    if (mIdx == null) {
                        chartDetailTv.text = avgStr
                    } else {
                        val mName = fullMonths.getOrElse(mIdx) { "${mIdx + 1}" }
                        val mins = extras.monthlyMinutes[mIdx]
                        val shCnt = extras.monthlyShifts[mIdx]
                        if (mins <= 0) {
                            chartDetailTv.text = DemoModeHelper.str(context, R.string.yearly_monthly_chart_empty_mo, mName)
                        } else {
                            val hStr = ShiftDomainUtils.formatHoursDecimal(mins, en)
                            val shWord = DemoModeHelper.str(context, if (shCnt == 1) R.string.shift_word_one else R.string.shift_word_many)
                            chartDetailTv.text = DemoModeHelper.str(context, R.string.yearly_monthly_chart_sel, mName, hStr, shCnt, shWord)
                        }
                    }
                }
            )
            barCard.addView(barChart, LayoutParams(LayoutParams.MATCH_PARENT, dp(116)))
            parent.addView(barCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        // 3. Viikonpäivien pylväskaavio työpäivistä (Ma–Su)
        if (report.totalShifts > 0 && extras.weekdayWorkedDays.any { it > 0 }) {
            appendWeekdayBarChartSection(context, parent, extras.weekdayWorkedDays, extras.weekdayMinutes)
        }
    }

    internal fun appendWeekdayBarChartSection(
        context: Context,
        parent: LinearLayout,
        weekdayWorkedDays: IntArray,
        weekdayMinutes: IntArray
    ) {
        if (weekdayWorkedDays.none { it > 0 }) return
        fun dp(v: Int): Int = context.dp(v)

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val shortWeekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val fullWeekdays = if (en) {
            arrayOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        } else {
            arrayOf("Maanantai", "Tiistai", "Keskiviikko", "Torstai", "Perjantai", "Lauantai", "Sunnuntai")
        }
        val peakDowIdx = weekdayWorkedDays.indices.maxByOrNull { weekdayWorkedDays[it] } ?: 0
        val peakDays = weekdayWorkedDays[peakDowIdx]
        val peakShort = shortWeekdays.getOrElse(peakDowIdx) { "" }
        val defaultWeekdayDetail = if (en) {
            "Most: $peakShort ($peakDays d)"
        } else {
            "Eniten: $peakShort ($peakDays pv)"
        }

        val dowHeaderRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        dowHeaderRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_weekday_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val dowDetailTv = TextView(context).apply {
            text = defaultWeekdayDetail
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        dowHeaderRow.addView(dowDetailTv)
        parent.addView(dowHeaderRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dowCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = accentHex,
                strong = false
            )
            setPadding(dp(10), dp(10), dp(10), dp(8))
        }
        val dowChart = WeekdayWorkedBarChartView(
            context = context,
            weekdayDays = weekdayWorkedDays,
            weekdayLabels = Array(7) { idx -> shortWeekdays.getOrElse(idx) { "${idx + 1}" } },
            animateEnabled = UiStyleHelper.areAnimationsEnabled(context),
            onWeekdaySelected = { dIdx ->
                if (dIdx == null) {
                    dowDetailTv.text = defaultWeekdayDetail
                } else {
                    val dName = fullWeekdays.getOrElse(dIdx) { "${dIdx + 1}" }
                    val daysCnt = weekdayWorkedDays[dIdx]
                    val mins = weekdayMinutes[dIdx]
                    dowDetailTv.text = if (daysCnt <= 0) {
                        DemoModeHelper.str(context, R.string.yearly_weekday_no_shifts, dName)
                    } else {
                        val hStr = ShiftDomainUtils.formatHoursDecimal(mins, en)
                        DemoModeHelper.str(context, R.string.yearly_weekday_detail, dName, daysCnt, hStr)
                    }
                }
            }
        )
        dowCard.addView(dowChart, LayoutParams(LayoutParams.MATCH_PARENT, dp(116)))
        parent.addView(dowCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
    }

    fun appendAllowancesSection(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData
    ) {
        val allow = report.extras?.allowances ?: return
        appendAllowancesBreakdownSection(context, parent, allow)
    }

    internal fun appendAllowancesBreakdownSection(
        context: Context,
        parent: LinearLayout,
        allow: YearlyAllowanceBreakdown
    ) {
        if (allow.totalAllowanceMinutes <= 0 && allow.compensationCount <= 0) return

        fun dp(v: Int): Int = context.dp(v)

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val posFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        parent.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_allowances_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
                setPadding(0, dp(2), 0, dp(6))
            }
        )

        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        fun addAllowanceRow(label: String, mins: Int, dotHex: String, euroAmount: Double?) {
            if (mins <= 0) return
            val r = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            r.addView(
                View(context).apply {
                    background = UiStyleHelper.ovalBg(dotHex)
                },
                LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
            )
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            )
            val rightCol = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.END
            }
            rightCol.addView(
                TextView(context).apply {
                    text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, mins)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.END
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (euroAmount != null && euroAmount > 0.0) {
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
            box.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        addAllowanceRow(
            DemoModeHelper.str(context, R.string.ui_01a2b3ff),
            allow.eveningMinutes,
            UiStyleHelper.warningIconHex(context),
            allow.eveningEuros
        )
        addAllowanceRow(
            DemoModeHelper.str(context, R.string.ui_b9dc9dcb),
            allow.nightMinutes,
            UiStyleHelper.requestColors(context).third,
            allow.nightEuros
        )
        addAllowanceRow(
            DemoModeHelper.str(context, R.string.ui_1ae30146),
            allow.saturdayMinutes,
            accentHex,
            allow.saturdayEuros
        )
        addAllowanceRow(
            DemoModeHelper.str(context, R.string.ui_3faf5537),
            allow.sundayMinutes,
            UiStyleHelper.negativeTextHex(context),
            allow.sundayEuros
        )

        if (allow.compensationCount > 0 && allow.compensationTotalEuros > 0.0) {
            val compRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            compRow.addView(
                View(context).apply {
                    background = UiStyleHelper.ovalBg(posFgColor)
                },
                LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
            )
            compRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_extra_comp_row, allow.compensationCount)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            )
            compRow.addView(
                TextView(context).apply {
                    text = "+${ShiftAllowanceHelper.formatEuros(allow.compensationTotalEuros, en)}"
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(compRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        // Yhteensä-rivi
        box.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        )
        val totalRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val showEuroTotal = allow.combinedEuros != null && allow.combinedEuros > 0.0
        totalRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (showEuroTotal) R.string.yearly_allowances_total_label else R.string.yearly_allowances_hours_total
                )
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val rightTot = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.END
        }
        if (showEuroTotal) {
            rightTot.addView(
                TextView(context).apply {
                    text = "+${ShiftAllowanceHelper.formatEuros(allow.combinedEuros ?: 0.0, en)}"
                    setTextColor(posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.END
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (allow.totalAllowanceMinutes > 0) {
                rightTot.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, allow.totalAllowanceMinutes)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
        } else {
            rightTot.addView(
                TextView(context).apply {
                    text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, allow.totalAllowanceMinutes)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.END
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        totalRow.addView(rightTot)
        box.addView(totalRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val baseKta = allow.baseHourlyRate
        val effKta = allow.effectiveHourlyRate
        if (baseKta != null && effKta != null && baseKta > 0.0 && effKta > baseKta) {
            val boostPct = Math.round(((effKta - baseKta) / baseKta) * 100.0).toInt()
            val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
            val ktaRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, pBg, 9f, pBd)
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }
            ktaRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_effective_kta_label)
                    setTextColor(UiStyleHelper.parseColorCached(pFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val baseStr = ShiftAllowanceHelper.formatEuros(baseKta, en)
            val effStr = ShiftAllowanceHelper.formatEuros(effKta, en)
            ktaRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_effective_kta_yearly_val, baseStr, effStr, boostPct)
                    setTextColor(UiStyleHelper.parseColorCached(pFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(
                ktaRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            )
        }

        parent.addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
    }

    /**
     * Kevyt, interaktiivinen 12 kuukauden pylväskaavio työtunneille (Tammi–Joulu).
     */
    internal class MonthlyHoursBarChartView(
        context: Context,
        private val monthlyMinutes: IntArray,
        private val monthInitials: Array<String>,
        private val en: Boolean,
        private val animateEnabled: Boolean,
        private val onMonthSelected: (Int?) -> Unit
    ) : View(context) {

        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val barSoftColor = ColorUtils.setAlphaComponent(accentColor, if (UiStyleHelper.isLight(context)) 115 else 135)
        private val emptyStubColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        private val gridColor = UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context))
        private val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        private val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1f)
            color = gridColor
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            textAlign = Paint.Align.CENTER
            color = mutedColor
        }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, context.resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = primaryColor
            fontFeatureSettings = "tnum"
        }

        private val maxMinutes: Int = monthlyMinutes.maxOrNull()?.coerceAtLeast(1) ?: 1
        private val peakIndex: Int = monthlyMinutes.indices.maxByOrNull { monthlyMinutes[it] } ?: -1
        private var selectedIndex: Int? = null
        private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        private val tmpRect = RectF()
        private var growProgress: Float = if (animateEnabled) 0f else 1f
        private var growAnimator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && growAnimator == null) {
                growProgress = 0f
                growAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = 80L
                    duration = 520L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        growProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            growAnimator?.cancel()
            growAnimator = null
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_UP -> {
                    val w = width.toFloat()
                    if (w > 0f) {
                        val count = monthlyMinutes.size.coerceAtLeast(1)
                        val slotW = w / count.toFloat()
                        val idx = (event.x / slotW).toInt().coerceIn(0, count - 1)
                        selectedIndex = if (selectedIndex == idx) null else idx
                        UiStyleHelper.performTickHaptic(this)
                        onMonthSelected(selectedIndex)
                        invalidate()
                        performClick()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean {
            return super.performClick()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val topPad = UiStyleHelper.dpF(context, 16f)
            val bottomLabelH = UiStyleHelper.dpF(context, 18f)
            val baselineY = h - bottomLabelH
            val usableH = (baselineY - topPad).coerceAtLeast(16f)
            val midY = baselineY - usableH * 0.5f

            canvas.drawLine(0f, baselineY, w, baselineY, gridPaint)
            canvas.drawLine(0f, midY, w, midY, gridPaint)

            val count = monthlyMinutes.size.coerceAtLeast(1)
            val slotW = w / count.toFloat()
            val maxBarDp = if (count <= 6) 28f else 18f
            val barW = (slotW * 0.56f).coerceIn(UiStyleHelper.dpF(context, 6f), UiStyleHelper.dpF(context, maxBarDp))
            val radius = (barW * 0.35f).coerceAtMost(UiStyleHelper.dpF(context, 5f))
            val minStubH = UiStyleHelper.dpF(context, 3f)
            val highlightIdx = selectedIndex ?: peakIndex

            for (i in 0 until count) {
                val cx = slotW * i + slotW / 2f
                val mins = monthlyMinutes[i]
                val isHighlight = (i == highlightIdx) && mins > 0
                val isSelected = (i == selectedIndex)

                if (mins > 0) {
                    val ratio = (mins.toFloat() / maxMinutes.toFloat()).coerceIn(0.06f, 1f)
                    val barH = (usableH * ratio * growProgress).coerceAtLeast(minStubH)
                    barPaint.color = if (isHighlight) accentColor else barSoftColor
                    tmpRect.set(cx - barW / 2f, baselineY - barH, cx + barW / 2f, baselineY)
                    canvas.drawRoundRect(tmpRect, radius, radius, barPaint)

                    if (isHighlight && growProgress >= 0.85f) {
                        val hStr = ShiftDomainUtils.formatHoursDecimal(mins, en)
                        val labelY = (baselineY - barH - UiStyleHelper.dpF(context, 4f)).coerceAtLeast(UiStyleHelper.dpF(context, 10f))
                        val clampedX = cx.coerceIn(UiStyleHelper.dpF(context, 16f), w - UiStyleHelper.dpF(context, 16f))
                        canvas.drawText(hStr, clampedX, labelY, valPaint)
                    }
                } else {
                    barPaint.color = emptyStubColor
                    tmpRect.set(cx - barW / 2f, baselineY - minStubH, cx + barW / 2f, baselineY)
                    canvas.drawRoundRect(tmpRect, radius, radius, barPaint)
                }

                labelPaint.color = when {
                    isSelected -> accentColor
                    isHighlight -> primaryColor
                    else -> mutedColor
                }
                labelPaint.typeface = if (isSelected || isHighlight) {
                    boldTypeface
                } else {
                    Typeface.DEFAULT
                }
                canvas.drawText(monthInitials.getOrElse(i) { "" }, cx, h - UiStyleHelper.dpF(context, 3f), labelPaint)
            }
        }
    }

    /**
     * 7 viikonpäivän (Ma–Su) interaktiivinen pylväskaavio työpäivien määrästä.
     */
    private class WeekdayWorkedBarChartView(
        context: Context,
        private val weekdayDays: IntArray,
        private val weekdayLabels: Array<String>,
        private val animateEnabled: Boolean,
        private val onWeekdaySelected: (Int?) -> Unit
    ) : View(context) {

        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val barSoftColor = ColorUtils.setAlphaComponent(accentColor, if (UiStyleHelper.isLight(context)) 115 else 135)
        private val emptyStubColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        private val gridColor = UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context))
        private val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        private val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1f)
            color = gridColor
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            textAlign = Paint.Align.CENTER
            color = mutedColor
        }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = primaryColor
            fontFeatureSettings = "tnum"
        }

        private val maxDays: Int = weekdayDays.maxOrNull()?.coerceAtLeast(1) ?: 1
        private val peakIndex: Int = weekdayDays.indices.maxByOrNull { weekdayDays[it] } ?: -1
        private var selectedIndex: Int? = null
        private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        private val tmpRect = RectF()
        private var growProgress: Float = if (animateEnabled) 0f else 1f
        private var growAnimator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && growAnimator == null) {
                growProgress = 0f
                growAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    startDelay = 120L
                    duration = 520L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        growProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            growAnimator?.cancel()
            growAnimator = null
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_UP -> {
                    val w = width.toFloat()
                    if (w > 0f) {
                        val slotW = w / 7f
                        val idx = (event.x / slotW).toInt().coerceIn(0, 6)
                        selectedIndex = if (selectedIndex == idx) null else idx
                        UiStyleHelper.performTickHaptic(this)
                        onWeekdaySelected(selectedIndex)
                        invalidate()
                        performClick()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean {
            return super.performClick()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val topPad = UiStyleHelper.dpF(context, 16f)
            val bottomLabelH = UiStyleHelper.dpF(context, 18f)
            val baselineY = h - bottomLabelH
            val usableH = (baselineY - topPad).coerceAtLeast(16f)
            val midY = baselineY - usableH * 0.5f

            canvas.drawLine(0f, baselineY, w, baselineY, gridPaint)
            canvas.drawLine(0f, midY, w, midY, gridPaint)

            val slotW = w / 7f
            val barW = (slotW * 0.44f).coerceIn(UiStyleHelper.dpF(context, 10f), UiStyleHelper.dpF(context, 24f))
            val radius = (barW * 0.32f).coerceAtMost(UiStyleHelper.dpF(context, 6f))
            val minStubH = UiStyleHelper.dpF(context, 3f)
            val highlightIdx = selectedIndex ?: peakIndex

            for (i in 0 until 7) {
                val cx = slotW * i + slotW / 2f
                val days = weekdayDays[i]
                val isHighlight = (i == highlightIdx) && days > 0
                val isSelected = (i == selectedIndex)

                if (days > 0) {
                    val ratio = (days.toFloat() / maxDays.toFloat()).coerceIn(0.06f, 1f)
                    val barH = (usableH * ratio * growProgress).coerceAtLeast(minStubH)
                    barPaint.color = if (isHighlight) accentColor else barSoftColor
                    tmpRect.set(cx - barW / 2f, baselineY - barH, cx + barW / 2f, baselineY)
                    canvas.drawRoundRect(tmpRect, radius, radius, barPaint)

                    if (isHighlight && growProgress >= 0.85f) {
                        val labelY = (baselineY - barH - UiStyleHelper.dpF(context, 4f)).coerceAtLeast(UiStyleHelper.dpF(context, 10f))
                        val clampedX = cx.coerceIn(UiStyleHelper.dpF(context, 14f), w - UiStyleHelper.dpF(context, 14f))
                        canvas.drawText(days.toString(), clampedX, labelY, valPaint)
                    }
                } else {
                    barPaint.color = emptyStubColor
                    tmpRect.set(cx - barW / 2f, baselineY - minStubH, cx + barW / 2f, baselineY)
                    canvas.drawRoundRect(tmpRect, radius, radius, barPaint)
                }

                labelPaint.color = when {
                    isSelected -> accentColor
                    isHighlight -> primaryColor
                    else -> mutedColor
                }
                labelPaint.typeface = if (isSelected || isHighlight) {
                    boldTypeface
                } else {
                    Typeface.DEFAULT
                }
                canvas.drawText(weekdayLabels[i], cx, h - UiStyleHelper.dpF(context, 3f), labelPaint)
            }
        }
    }
}
