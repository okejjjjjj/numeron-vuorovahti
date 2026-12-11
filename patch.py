#!/usr/bin/env python3
# Numeron Vuorovahti - Lomalaskuri, vuosikoosteen lisät/vertailu/pylväskaavio,
# toistuvat Google-kalenteritapahtumat sekä käyttämättömien fonttien & merkkijonojen siivous (patch.py)
#
# 1. Lomalaskuri leimaussivulle (`NativeStampShiftLogic.kt`, `NativeStampView.kt`):
#    - Näyttää huomaamattoman, hillityn rivin "Lomaan X vuoroa (Y pv)" / "Lomaan Y pv"
#      tämän päivän kortin alaosassa, kun seuraava >= 3 pv lomajakso on 1–120 pv päässä
#      (näyttää vuoromäärän vain kun työvuorolista ulottuu lomaan saakka, muuten pelkät päivät).
# 2. Vuosikoosteen laajennukset (`YearlyReportExtrasHelper.kt` [uusi], `YearlyReportHelper.kt`):
#    - Vuosivertailu edelliseen vuoteen (esim. 2026 vs 2025): työpäivät, tunnit, sairauspoissaolot,
#      lisätunnit ja työmatkat, kun edelliseltä vuodelta on tietoja (välimuisti / vuosiarkisto / demo).
#    - Interaktiivinen 12 kuukauden pylväskaavio työtunneista (Tammi–Joulu), josta kuukautta
#      napauttamalla näkee kyseisen kuukauden tunnit ja vuoromäärän.
#    - Vuoden lisät (ilta, yö, la, su/pyhä) kuukausikohtaisella palkkahistoriahuomioinnilla sekä
#      kertakorvaukset (hälytysrahat, vuoronvaihdot) sovelluksen korttiin sekä CSV- ja PDF-vienteihin.
# 3. Toistuvat Google-kalenteritapahtumat (`CalendarSyncHelper.kt`):
#    - Päivittää `findConflictsInRange`-haun käyttämään `CalendarContract.Instances.CONTENT_URI`-kyselyä,
#      jolloin myös toistuvat tapahtumat (RRULE/RDATE/EXDATE) nousevat tiedotteiden tarkistukseen.
# 4. Paketin kevennys (`res/font/inter.xml`, `inter_medium.ttf`, `inter_semibold.ttf`, `strings.xml`):
#    - Poistaa käyttämättömät fonttitiedostot `inter_medium.ttf` (~411 Kt) ja `inter_semibold.ttf` (~414 Kt)
#      sekä niiden viittaukset `inter.xml`-tiedostosta.
#    - Skannaa koko `app/src/main`-hakemiston ja poistaa kaikki käyttämättömät `<string>`-resurssit
#      molemmista `strings.xml`-tiedostoista (EN & FI).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


YEARLY_REPORT_EXTRAS_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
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
        val combinedEuros: Double?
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
        val comparison: YearComparisonData?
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

        for ((date, day) in allDays) {
            if (date.year != year || day.shifts.isEmpty()) continue
            val mIdx = (date.monthValue - 1).coerceIn(0, 11)
            for (sh in day.shifts) {
                monthlyMinutes[mIdx] += ShiftDomainUtils.shiftDurationMinutes(date, sh)
                monthlyShifts[mIdx]++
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
            combinedEuros = combinedEur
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
            comparison = comparison
        )
    }

    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }

    private fun formatSignedInt(diff: Int): String = when {
        diff > 0 -> "+$diff"
        diff < 0 -> "−${abs(diff)}"
        else -> "±0"
    }

    private fun formatSignedHours(diffMinutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        if (diffMinutes == 0) return "±0${sep}0 h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absStr = ShiftDomainUtils.formatHoursDecimal(abs(diffMinutes), en)
        return "$sign$absStr h"
    }

    private fun formatSignedKm(diffKm: Double, en: Boolean): String {
        val sep = if (en) "." else ","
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
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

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

            val cmpCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }

            val rows = ArrayList<Triple<String, String, Int>>()
            rows.add(
                Triple(
                    DemoModeHelper.str(context, R.string.yearly_stat_worked_days),
                    DemoModeHelper.str(context, R.string.yearly_cmp_days_fmt, formatSignedInt(cmp.workedDaysDiff)),
                    when {
                        cmp.workedDaysDiff > 0 -> posColor
                        cmp.workedDaysDiff < 0 -> secondaryColor
                        else -> mutedColor
                    }
                )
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
                )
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
                )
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
                    )
                )
            }
            if (cmp.commuteKmDiff != null) {
                rows.add(
                    Triple(
                        DemoModeHelper.str(context, R.string.yearly_cmp_commute),
                        formatSignedKm(cmp.commuteKmDiff, en),
                        if (abs(cmp.commuteKmDiff) < 0.05) mutedColor else primaryColor
                    )
                )
            }

            rows.forEachIndexed { idx, (lbl, valStr, valColor) ->
                val r = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                r.addView(
                    TextView(context).apply {
                        text = lbl
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                r.addView(
                    TextView(context).apply {
                        text = valStr
                        setTextColor(valColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                cmpCard.addView(r)
                if (idx < rows.lastIndex) {
                    cmpCard.addView(
                        View(context).apply { setBackgroundColor(hairlineColor) },
                        LayoutParams(LayoutParams.MATCH_PARENT, 1)
                    )
                }
            }
            parent.addView(cmpCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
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
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(10), dp(10), dp(10), dp(8))
            }
            val barChart = MonthlyHoursBarChartView(
                context = context,
                monthlyMinutes = extras.monthlyMinutes,
                monthInitials = Array(12) { idx ->
                    shortMonths.getOrElse(idx) { "${idx + 1}" }.take(1).uppercase(Locale.getDefault())
                },
                en = en,
                animateEnabled = areAnimationsEnabled(context),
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
    }

    fun appendAllowancesSection(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData
    ) {
        val allow = report.extras?.allowances ?: return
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
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached(dotHex))
                    }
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
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(posFgColor)
                    }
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

        parent.addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
    }

    /**
     * Kevyt, interaktiivinen 12 kuukauden pylväskaavio työtunneille (Tammi–Joulu).
     */
    private class MonthlyHoursBarChartView(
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
                        val slotW = w / 12f
                        val idx = (event.x / slotW).toInt().coerceIn(0, 11)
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

            val slotW = w / 12f
            val barW = (slotW * 0.56f).coerceIn(UiStyleHelper.dpF(context, 6f), UiStyleHelper.dpF(context, 18f))
            val radius = (barW * 0.35f).coerceAtMost(UiStyleHelper.dpF(context, 5f))
            val minStubH = UiStyleHelper.dpF(context, 3f)
            val highlightIdx = selectedIndex ?: peakIndex

            for (i in 0 until 12) {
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
                    Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                } else {
                    Typeface.DEFAULT
                }
                canvas.drawText(monthInitials[i], cx, h - UiStyleHelper.dpF(context, 3f), labelPaint)
            }
        }
    }
}
'''
VACATION_LOGIC_KT = r'''
internal data class VacationCountdownModel(
    val startDate: LocalDate,
    val daysUntil: Int,
    val shiftsRemaining: Int?
)

internal fun NativeStampView.formatVacationCountdownText(model: VacationCountdownModel?): String? {
    if (model == null) return null
    val rem = model.shiftsRemaining
    return if (rem != null && rem > 0) {
        val shWord = DemoModeHelper.str(context, if (rem == 1) R.string.shift_word_one else R.string.shift_word_many)
        DemoModeHelper.str(context, R.string.stamp_vacation_countdown_shifts_days, rem, shWord, model.daysUntil)
    } else {
        DemoModeHelper.str(context, R.string.stamp_vacation_countdown_days_only, model.daysUntil)
    }
}

internal fun NativeStampView.findUpcomingVacationCountdown(
    preloadedShifts: List<WorkShift>? = null,
    allowDiskFallback: Boolean = true
): VacationCountdownModel? {
    val shifts = preloadedShifts ?: if (allowDiskFallback) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }
    } else {
        null
    }
    if (shifts.isNullOrEmpty()) return null

    val today = LocalDate.now()
    val now = LocalDateTime.now()

    fun isVacationLeave(ws: WorkShift): Boolean {
        if (!ws.isAllDayLeave) return false
        val t = ws.title.lowercase()
        if (t.contains("sair") || t.contains("sick") || t.contains("hoitovapaa")) return false
        return t.contains("loma") ||
            t.contains("säästövapaa") ||
            t.contains("annual leave") ||
            t.contains("vacation")
    }

    // Älä näytä lomalaskuria, jos käyttäjä on jo lomalla tänään
    val onVacationToday = shifts.any { ws ->
        isVacationLeave(ws) &&
            !ws.start.toLocalDate().isAfter(today) &&
            ws.end.toLocalDate().isAfter(today)
    }
    if (onVacationToday) return null

    // Etsitään seuraava vähintään 3 pv mittainen tuleva lomajakso seuraavan 120 pv sisällä
    val upcomingVac = shifts
        .filter { ws ->
            if (!isVacationLeave(ws)) return@filter false
            val sDate = ws.start.toLocalDate()
            val eExcl = ws.end.toLocalDate()
            val lenDays = ChronoUnit.DAYS.between(sDate, eExcl)
            val daysUntil = ChronoUnit.DAYS.between(today, sDate)
            lenDays >= 3L && daysUntil in 1L..120L
        }
        .minByOrNull { it.start }
        ?: return null

    val vacStart = upcomingVac.start.toLocalDate()
    val daysUntil = ChronoUnit.DAYS.between(today, vacStart).toInt()
    val lastScheduledWorkDate = shifts
        .asSequence()
        .filter { !it.isAllDayLeave }
        .map { it.start.toLocalDate() }
        .maxOrNull()

    val shiftsRemaining = if (lastScheduledWorkDate != null && !vacStart.isAfter(lastScheduledWorkDate.plusDays(10))) {
        shifts.count { ws ->
            !ws.isAllDayLeave &&
                ws.end.isAfter(now) &&
                ws.start.toLocalDate().isBefore(vacStart)
        }
    } else {
        null
    }

    return VacationCountdownModel(
        startDate = vacStart,
        daysUntil = daysUntil,
        shiftsRemaining = shiftsRemaining
    )
}
'''
NEW_FIND_CONFLICTS_KT = r'''    fun findConflictsInRange(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        calendarIdOverride: Long? = null
    ): List<CalendarConflictEvent> {
        if (rangeEnd.isBefore(rangeStart)) return emptyList()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val calId = calendarIdOverride ?: getTargetCalendarId(context) ?: return emptyList()
        val zone = ZoneId.systemDefault()
        val userTag = getUserTag(context)

        val rangeStartLocalMs = rangeStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeEndLocalMs = rangeEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeStartUtcMs = rangeStart.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val rangeEndUtcMs = rangeEnd.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val queryMinStartMs = minOf(rangeStartLocalMs, rangeStartUtcMs)
        val queryMaxEndMs = maxOf(rangeEndLocalMs, rangeEndUtcMs)

        // CalendarContract.Instances purkaa automaattisesti myös toistuvat tapahtumat (RRULE/RDATE/EXDATE)
        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, queryMinStartMs)
        ContentUris.appendId(uriBuilder, queryMaxEndMs)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.STATUS
        )
        val selection = "${CalendarContract.Instances.CALENDAR_ID} = ?"
        val selectionArgs = arrayOf(calId.toString())

        val results = mutableListOf<CalendarConflictEvent>()
        val seenKeys = HashSet<String>()
        try {
            context.contentResolver.query(uriBuilder.build(), projection, selection, selectionArgs, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val title = c.getString(1)?.trim().orEmpty()
                    val desc = c.getString(2).orEmpty()
                    val sMs = c.getLong(3)
                    val eMs = c.getLong(4)
                    val allDay = c.getInt(5) == 1
                    val isCanceled = !c.isNull(6) && c.getInt(6) == CalendarContract.Events.STATUS_CANCELED

                    if (isCanceled) continue
                    if (belongsToCurrentUser(desc, title, userTag)) continue

                    if (allDay) {
                        val evStart = Instant.ofEpochMilli(sMs).atZone(ZoneOffset.UTC).toLocalDate()
                        val evEndIncl = Instant.ofEpochMilli(eMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                        val effEnd = if (evEndIncl.isBefore(evStart)) evStart else evEndIncl
                        var d = maxOf(evStart, rangeStart)
                        val lastD = minOf(effEnd, rangeEnd)
                        while (!d.isAfter(lastD)) {
                            if (seenKeys.add("$id|$d|$sMs")) {
                                results.add(CalendarConflictEvent(id, title, d, true, sMs, eMs))
                            }
                            d = d.plusDays(1)
                        }
                    } else {
                        val evStart = Instant.ofEpochMilli(sMs).atZone(zone).toLocalDate()
                        val evEnd = Instant.ofEpochMilli(
                            if (eMs > sMs) eMs - 1L else sMs
                        ).atZone(zone).toLocalDate()
                        var d = maxOf(evStart, rangeStart)
                        val lastD = minOf(evEnd, rangeEnd)
                        while (!d.isAfter(lastD)) {
                            if (seenKeys.add("$id|$d|$sMs")) {
                                results.add(CalendarConflictEvent(id, title, d, false, sMs, eMs))
                            }
                            d = d.plusDays(1)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return results.sortedWith(compareBy<CalendarConflictEvent> { it.date }.thenBy { it.startMs })
    }'''
INTER_XML_CLEAN = r'''<?xml version="1.0" encoding="utf-8"?>
<font-family xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto">
    <font
        android:fontStyle="normal"
        android:fontWeight="400"
        android:font="@font/inter_regular"
        app:fontStyle="normal"
        app:fontWeight="400"
        app:font="@font/inter_regular" />
    <font
        android:fontStyle="normal"
        android:fontWeight="700"
        android:font="@font/inter_bold"
        app:fontStyle="normal"
        app:fontWeight="700"
        app:font="@font/inter_bold" />
</font-family>
'''

EN_STRINGS = [
    ("stamp_vacation_countdown_shifts_days", "Vacation in %1$d %2$s (%3$d d)"),
    ("stamp_vacation_countdown_days_only", "Vacation in %1$d d"),
    ("yearly_cmp_header", "YEAR COMPARISON (%1$d VS %2$d)"),
    ("yearly_cmp_months_note", "%1$d mo vs %2$d mo"),
    ("yearly_cmp_days_fmt", "%1$s d"),
    ("yearly_cmp_allowances", "Allowance hours"),
    ("yearly_cmp_commute", "Commute"),
    ("yearly_monthly_chart_header", "MONTHLY WORK HOURS"),
    ("yearly_monthly_chart_avg", "Avg %1$s h / mo"),
    ("yearly_monthly_chart_sel", "%1$s: %2$s h • %3$d %4$s"),
    ("yearly_monthly_chart_empty_mo", "%1$s: 0 h"),
    ("yearly_allowances_header", "ALLOWANCES &amp; COMPENSATIONS"),
    ("yearly_allowances_total_label", "Allowances &amp; bonuses total"),
    ("yearly_allowances_hours_total", "Allowance hours total"),
    ("yearly_csv_allowances_header", "Allowances &amp; compensations;Hours;Estimated €"),
]

FI_STRINGS = [
    ("stamp_vacation_countdown_shifts_days", "Lomaan %1$d %2$s (%3$d pv)"),
    ("stamp_vacation_countdown_days_only", "Lomaan %1$d pv"),
    ("yearly_cmp_header", "VUOSIVERTAILU (%1$d VS %2$d)"),
    ("yearly_cmp_months_note", "%1$d kk vs %2$d kk"),
    ("yearly_cmp_days_fmt", "%1$s pv"),
    ("yearly_cmp_allowances", "Lisätunnit"),
    ("yearly_cmp_commute", "Työmatkat"),
    ("yearly_monthly_chart_header", "KUUKAUSITTAINEN TYÖAIKA"),
    ("yearly_monthly_chart_avg", "Ka. %1$s h / kk"),
    ("yearly_monthly_chart_sel", "%1$s: %2$s h • %3$d %4$s"),
    ("yearly_monthly_chart_empty_mo", "%1$s: 0 h"),
    ("yearly_allowances_header", "LISÄT JA KERTAKORVAUKSET"),
    ("yearly_allowances_total_label", "Lisät ja korvaukset yht."),
    ("yearly_allowances_hours_total", "Lisätunnit yhteensä"),
    ("yearly_csv_allowances_header", "Lisät ja kertakorvaukset;Tunnit;Arvio €"),
]


def replace_kotlin_function(text: str, fn_signature_prefix: str, replacement: str) -> str | None:
    idx = text.find(fn_signature_prefix)
    if idx == -1:
        return None
    brace_start = text.find("{", idx)
    if brace_start == -1:
        return None
    depth = 0
    pos = brace_start
    in_str = in_char = in_triple = in_lc = in_bc = False
    n = len(text)
    while pos < n:
        if in_lc:
            if text[pos] == "\n":
                in_lc = False
            pos += 1
            continue
        if in_bc:
            if text[pos:pos + 2] == "*/":
                in_bc = False
                pos += 2
                continue
            pos += 1
            continue
        if in_triple:
            if text[pos:pos + 3] == '"""':
                in_triple = False
                pos += 3
                continue
            pos += 1
            continue
        if in_str:
            if text[pos] == "\\" and pos + 1 < n:
                pos += 2
                continue
            if text[pos] == '"':
                in_str = False
            pos += 1
            continue
        if in_char:
            if text[pos] == "\\" and pos + 1 < n:
                pos += 2
                continue
            if text[pos] == "'":
                in_char = False
            pos += 1
            continue
        if text[pos:pos + 2] == "//":
            in_lc = True
            pos += 2
            continue
        if text[pos:pos + 2] == "/*":
            in_bc = True
            pos += 2
            continue
        if text[pos:pos + 3] == '"""':
            in_triple = True
            pos += 3
            continue
        ch = text[pos]
        if ch == '"':
            in_str = True
        elif ch == "'":
            in_char = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[:idx] + replacement + text[pos + 1:]
        pos += 1
    return None


def write_extras_helper(path: Path) -> bool:
    norm_new = YEARLY_REPORT_EXTRAS_HELPER_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] YearlyReportExtrasHelper.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] YearlyReportExtrasHelper.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] YearlyReportExtrasHelper.kt")
    return True


def patch_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal data class VacationCountdownModel(" in text:
        print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
        return False

    text = text.rstrip() + "\n" + VACATION_LOGIC_KT.lstrip("\n")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "private val txtVacationCountdown: TextView" in text and "updateVacationCountdownView()" in text:
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 1. State fields
    a_state = "    private var cachedNextShiftModel: NextShiftDisplayModel? = null\n"
    if a_state not in text:
        print("  [VIRHE] cachedNextShiftModel-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_state,
        a_state + "    private var cachedVacationCountdown: VacationCountdownModel? = null\n",
        1,
    )

    # 2. View field
    a_field = "    private val txtNextShift: TextView\n"
    if a_field not in text:
        print("  [VIRHE] txtNextShift-kenttäankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_field,
        a_field + "    private val txtVacationCountdown: TextView\n",
        1,
    )

    # 3. View construction inside todayCard right below txtNextShift
    a_build = """        todayCard.addView(
            txtNextShift,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )"""
    if a_build not in text:
        print("  [VIRHE] txtNextShift addView-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_build,
        a_build
        + """

        txtVacationCountdown = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtVacationCountdown,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
            }
        )""",
        1,
    )

    # 4. Theme color in applyThemeColors
    a_theme = "        txtNextShift.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))\n"
    if a_theme not in text:
        print("  [VIRHE] txtNextShift.setTextColor-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_theme,
        a_theme
        + "        txtVacationCountdown.setTextColor(mutedColor)\n"
        + "        txtVacationCountdown.alpha = 0.85f\n",
        1,
    )

    # 5. Helper updateVacationCountdownView + call in updateLocalizedLabels
    a_loc = "        updateOptionsToggleText()\n    }"
    if a_loc not in text:
        print("  [VIRHE] updateLocalizedLabels-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_loc,
        "        updateVacationCountdownView()\n        updateOptionsToggleText()\n    }\n\n"
        "    private fun updateVacationCountdownView() {\n"
        "        val txt = formatVacationCountdownText(cachedVacationCountdown)\n"
        "        if (txt != null) {\n"
        "            txtVacationCountdown.text = txt\n"
        "            txtVacationCountdown.visibility = View.VISIBLE\n"
        "        } else {\n"
        "            txtVacationCountdown.visibility = View.GONE\n"
        "        }\n"
        "    }",
        1,
    )

    # 6. Clear cachedVacationCountdown on session change
    a_reset = "            cachedNextShiftModel = null\n"
    if a_reset in text:
        text = text.replace(a_reset, a_reset + "            cachedVacationCountdown = null\n", 1)

    # 7. Populate in demo mode
    a_demo = "            cachedNextShiftModel = findNextUpcomingShiftModel(demoShifts, allowDiskFallback = false)\n"
    if a_demo not in text:
        print("  [VIRHE] demo cachedNextShiftModel-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_demo,
        a_demo + "            cachedVacationCountdown = findUpcomingVacationCountdown(demoShifts, allowDiskFallback = false)\n",
        1,
    )

    # 8. Hide when baseUrl is blank
    a_blank = "            txtNextShift.visibility = View.GONE\n"
    if a_blank in text:
        text = text.replace(
            a_blank,
            a_blank
            + "            cachedVacationCountdown = null\n"
            + "            txtVacationCountdown.visibility = View.GONE\n",
            1,
        )

    # 9. Populate in fast cache hit & diskResult IO load
    a_fast = """                    val nm = cachedNextShiftModel ?: findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = true)
                    b to nm
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                if (cachedNextShiftModel == null && nextModel != null) {
                    cachedNextShiftModel = nextModel
                }"""
    if a_fast in text:
        text = text.replace(
            a_fast,
            """                    val nm = cachedNextShiftModel ?: findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = true)
                    val vc = cachedVacationCountdown ?: findUpcomingVacationCountdown(cachedWorkShifts, allowDiskFallback = true)
                    Triple(b, nm, vc)
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal.first
                if (cachedNextShiftModel == null && bal.second != null) {
                    cachedNextShiftModel = bal.second
                }
                if (cachedVacationCountdown == null && bal.third != null) {
                    cachedVacationCountdown = bal.third
                }""",
            1,
        )
        text = text.replace("val (bal, nextModel) = withContext(Dispatchers.IO) {", "val bal = withContext(Dispatchers.IO) {", 1)

    a_disk_arr = "                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls)"
    if a_disk_arr not in text:
        print("  [VIRHE] diskResult arrayOf-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_disk_arr,
        "                val vacCd = findUpcomingVacationCountdown(shifts, allowDiskFallback = false)\n"
        "                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls, vacCd)",
        1,
    )

    a_disk_read = "            cachedNextShiftModel = diskResult[2] as? NextShiftDisplayModel\n"
    if a_disk_read not in text:
        print("  [VIRHE] diskResult[2]-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_disk_read,
        a_disk_read + "            cachedVacationCountdown = diskResult[6] as? VacationCountdownModel\n",
        1,
    )

    # 10. Render inside renderState & fast-skip path of renderStateIfChanged
    a_skip = "            updateWorkingStatusPill(comp)\n            updateOptionsToggleText()\n            return"
    if a_skip in text:
        text = text.replace(
            a_skip,
            "            updateWorkingStatusPill(comp)\n            updateVacationCountdownView()\n            updateOptionsToggleText()\n            return",
            1,
        )

    a_render = """        } else {
            txtNextShift.visibility = View.GONE
        }"""
    if a_render not in text:
        print("  [VIRHE] renderState txtNextShift-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(
        a_render,
        a_render + "\n        updateVacationCountdownView()",
        1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "YearlyReportExtrasHelper.computeExtras(" in text and "YearlyReportExtrasHelper.appendAllowancesSection(" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Add extras field to YearlyReportData
    if "val extras: YearlyReportExtrasHelper.YearlyExtrasData?" not in text:
        pat_data = re.compile(r'(data class YearlyReportData\([\s\S]*?)(\n    \))')
        m = pat_data.search(text)
        if not m:
            print("  [VIRHE] YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        body = m.group(1).rstrip()
        if not body.endswith(","):
            body += ","
        text = text[:m.start()] + body + "\n        val extras: YearlyReportExtrasHelper.YearlyExtrasData? = null" + m.group(2) + text[m.end():]

    # 2. Add includeComparison default param to computeReport
    old_sig = "    fun computeReport(context: Context, year: Int): YearlyReportData {"
    new_sig = "    fun computeReport(context: Context, year: Int, includeComparison: Boolean = true): YearlyReportData {"
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    # 3. Compute extras (+ prevReport comparison) in computeReport return
    if "YearlyReportExtrasHelper.computeExtras(" not in text:
        pat_ret = re.compile(r'(        return YearlyReportData\([\s\S]*?)(\n        \))')
        m_ret = pat_ret.search(text)
        if not m_ret:
            print("  [VIRHE] return YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        ret_body = m_ret.group(1).rstrip()
        if not ret_body.endswith(","):
            ret_body += ","
        extras_compute = """        val prevReport = if (includeComparison && workedDates.isNotEmpty()) {
            computeReport(context, year - 1, includeComparison = false)
        } else {
            null
        }
        val extras = YearlyReportExtrasHelper.computeExtras(
            context = context,
            year = year,
            allDays = allDays,
            workedDays = workedDates.size,
            totalMinutes = totalMinutes,
            sickDays = sickDates.size,
            coveredMonths = coveredMonths,
            units = units,
            prevReport = prevReport
        )

"""
        text = (
            text[:m_ret.start()]
            + extras_compute
            + ret_body
            + "\n            extras = extras"
            + m_ret.group(2)
            + text[m_ret.end():]
        )

    # 4. Insert comparison + 12-month bar chart right after donut chartCard block
    if "YearlyReportExtrasHelper.appendComparisonAndBarChart(" not in text:
        anchor_chart = """                contentHost.addView(
                    chartCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
                )
            }"""
        if anchor_chart not in text:
            print("  [VIRHE] chartCard-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(
            anchor_chart,
            anchor_chart
            + "\n            YearlyReportExtrasHelper.appendComparisonAndBarChart(context, contentHost, report)",
            1,
        )

    # 5. Insert annual allowances & compensations section right before funStats (or before yearly_cache_hint)
    if "YearlyReportExtrasHelper.appendAllowancesSection(" not in text:
        anchor_fun = "            report.funStats?.let { stats ->"
        anchor_hint = """            contentHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cache_hint)"""
        allow_call = "            YearlyReportExtrasHelper.appendAllowancesSection(context, contentHost, report)\n\n"
        if anchor_fun in text:
            text = text.replace(anchor_fun, allow_call + anchor_fun, 1)
        elif anchor_hint in text:
            text = text.replace(anchor_hint, allow_call + anchor_hint, 1)
        else:
            print("  [VIRHE] allowances-sijoitusankkuria ei löytynyt: YearlyReportHelper.kt")
            return False

    # 6. Export allowances & compensations in CSV
    if "R.string.yearly_csv_allowances_header" not in text:
        anchor_csv = "                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)"
        if anchor_csv in text:
            csv_allow_block = """                val allowCsv = report.extras?.allowances
                if (allowCsv != null && (allowCsv.totalAllowanceMinutes > 0 || allowCsv.compensationCount > 0)) {
                    sb.appendLine()
                    sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_allowances_header))
                    fun appendCsvAllowRow(labelRes: Int, mins: Int, eur: Double?) {
                        if (mins <= 0) return
                        val hStr = PeriodBalanceManager.formatHoursDecimal(mins, en)
                        val eStr = if (eur != null && eur > 0.0) ShiftAllowanceHelper.formatEuros(eur, en) else ""
                        sb.appendLine("${csvEscape(DemoModeHelper.str(appCtx, labelRes))};$hStr h;$eStr")
                    }
                    appendCsvAllowRow(R.string.ui_01a2b3ff, allowCsv.eveningMinutes, allowCsv.eveningEuros)
                    appendCsvAllowRow(R.string.ui_b9dc9dcb, allowCsv.nightMinutes, allowCsv.nightEuros)
                    appendCsvAllowRow(R.string.ui_1ae30146, allowCsv.saturdayMinutes, allowCsv.saturdayEuros)
                    appendCsvAllowRow(R.string.ui_3faf5537, allowCsv.sundayMinutes, allowCsv.sundayEuros)
                    if (allowCsv.compensationCount > 0 && allowCsv.compensationTotalEuros > 0.0) {
                        val cLbl = DemoModeHelper.str(appCtx, R.string.allowance_extra_comp_row, allowCsv.compensationCount)
                        sb.appendLine("${csvEscape(cLbl)};;${ShiftAllowanceHelper.formatEuros(allowCsv.compensationTotalEuros, en)}")
                    }
                    val totH = if (allowCsv.totalAllowanceMinutes > 0) "${PeriodBalanceManager.formatHoursDecimal(allowCsv.totalAllowanceMinutes, en)} h" else ""
                    val totE = if (allowCsv.combinedEuros != null && allowCsv.combinedEuros > 0.0) ShiftAllowanceHelper.formatEuros(allowCsv.combinedEuros, en) else ""
                    sb.appendLine("${csvEscape(DemoModeHelper.str(appCtx, R.string.yearly_allowances_total_label))};$totH;$totE")
                }
"""
            text = text.replace(anchor_csv, csv_allow_block + anchor_csv, 1)

    # 7. Export allowances & compensations in modern PDF (when drawFooter exists from PDF redesign patch)
    if "val allowPdf = report.extras?.allowances" not in text and "                    drawFooter(canvas, pageNum)" in text:
        pdf_allow_block = """                    // 6. Vuoden lisät ja kertakorvaukset
                    val allowPdf = report.extras?.allowances
                    if (allowPdf != null && (allowPdf.totalAllowanceMinutes > 0 || allowPdf.compensationCount > 0)) {
                        val allowRowsPdf = ArrayList<Pair<String, String>>()
                        fun addPdfAllow(labelRes: Int, mins: Int, eur: Double?) {
                            if (mins <= 0) return
                            val dur = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(appCtx, mins)
                            val valTxt = if (eur != null && eur > 0.0) {
                                "$dur  (+${ShiftAllowanceHelper.formatEuros(eur, en)})"
                            } else {
                                dur
                            }
                            allowRowsPdf.add(DemoModeHelper.str(appCtx, labelRes) to valTxt)
                        }
                        addPdfAllow(R.string.ui_01a2b3ff, allowPdf.eveningMinutes, allowPdf.eveningEuros)
                        addPdfAllow(R.string.ui_b9dc9dcb, allowPdf.nightMinutes, allowPdf.nightEuros)
                        addPdfAllow(R.string.ui_1ae30146, allowPdf.saturdayMinutes, allowPdf.saturdayEuros)
                        addPdfAllow(R.string.ui_3faf5537, allowPdf.sundayMinutes, allowPdf.sundayEuros)
                        if (allowPdf.compensationCount > 0 && allowPdf.compensationTotalEuros > 0.0) {
                            allowRowsPdf.add(
                                DemoModeHelper.str(appCtx, R.string.allowance_extra_comp_row, allowPdf.compensationCount) to
                                    "+${ShiftAllowanceHelper.formatEuros(allowPdf.compensationTotalEuros, en)}"
                            )
                        }
                        if (allowRowsPdf.isNotEmpty()) {
                            val rowH = 23f
                            val totalBarH = 30f
                            val cardH = 8f + allowRowsPdf.size * rowH + totalBarH
                            ensureSpace(minOf(26f + cardH, 110f))
                            canvas.drawText(
                                DemoModeHelper.str(appCtx, R.string.yearly_allowances_header).uppercase(Locale.getDefault()),
                                margin,
                                y,
                                secPaint
                            )
                            y += 8f
                            if (y + cardH > footerTopY - 12f) {
                                startNextPage()
                            }
                            val cardTop = y
                            val cardBottom = y + cardH
                            val cardRect = RectF(margin, cardTop, rightEdge, cardBottom)
                            val cardPath = Path().apply { addRoundRect(cardRect, 10f, 10f, Path.Direction.CW) }
                            fillPaint.color = pdfColors.cardBg
                            canvas.drawPath(cardPath, fillPaint)

                            var cyRow = cardTop + 8f
                            allowRowsPdf.forEachIndexed { idx, (lbl, valStr) ->
                                val valW = rightBodyPaint.measureText(valStr)
                                val nameMaxW = (contentW - 36f - valW).coerceAtLeast(100f)
                                val baseline = cyRow + 13.5f
                                canvas.drawText(ellipsize(lbl, bodyPaint, nameMaxW), margin + 14f, baseline, bodyPaint)
                                canvas.drawText(valStr, rightEdge - 14f, baseline, rightBodyPaint)
                                cyRow += rowH
                                if (idx < allowRowsPdf.lastIndex) {
                                    canvas.drawLine(margin + 14f, cyRow, rightEdge - 14f, cyRow, linePaint)
                                }
                            }

                            val saveTot = canvas.save()
                            canvas.clipPath(cardPath)
                            fillPaint.color = pdfColors.accentSoft
                            canvas.drawRect(margin, cyRow, rightEdge, cardBottom, fillPaint)
                            canvas.drawLine(margin, cyRow, rightEdge, cyRow, linePaint)
                            canvas.restoreToCount(saveTot)

                            val showEuroTot = allowPdf.combinedEuros != null && allowPdf.combinedEuros > 0.0
                            val totLbl = DemoModeHelper.str(
                                appCtx,
                                if (showEuroTot) R.string.yearly_allowances_total_label else R.string.yearly_allowances_hours_total
                            )
                            val totVal = if (showEuroTot) {
                                "+${ShiftAllowanceHelper.formatEuros(allowPdf.combinedEuros ?: 0.0, en)}"
                            } else {
                                ShiftAllowanceHelper.formatMinutesAsHoursAndMins(appCtx, allowPdf.totalAllowanceMinutes)
                            }
                            val totBaseline = cyRow + totalBarH / 2f + 4f
                            canvas.drawText(totLbl, margin + 14f, totBaseline, boldPaint)
                            canvas.drawText(totVal, rightEdge - 14f, totBaseline, totalValuePaint)

                            strokePaint.color = pdfColors.cardBorder
                            canvas.drawPath(cardPath, strokePaint)
                            y = cardBottom + 12f
                        }
                    }

"""
        text = text.replace("                    drawFooter(canvas, pageNum)", pdf_allow_block + "                    drawFooter(canvas, pageNum)", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "CalendarContract.Instances.CONTENT_URI.buildUpon()" in text:
        print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
        return False

    replaced = replace_kotlin_function(
        text,
        "    fun findConflictsInRange(",
        NEW_FIND_CONFLICTS_KT,
    )
    if replaced is None:
        print("  [VIRHE] findConflictsInRange-metodia ei löytynyt: CalendarSyncHelper.kt")
        return False
    text = replaced

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt")
        return True
    return False


def cleanup_unused_fonts(res: Path) -> int:
    changed = 0
    font_dir = res / "font"
    for fname in ["inter_medium.ttf", "inter_semibold.ttf"]:
        fp = font_dir / fname
        if fp.exists():
            fp.unlink()
            print(f"  [POISTETTU] res/font/{fname}")
            changed += 1
        else:
            print(f"  [OK - jo poistettu] res/font/{fname}")

    inter_xml = font_dir / "inter.xml"
    if inter_xml.exists():
        cur, nl = read_text_keep_nl(inter_xml)
        if cur.strip() != INTER_XML_CLEAN.strip():
            write_text_keep_nl(inter_xml, INTER_XML_CLEAN, nl)
            print("  [PÄIVITETTY] res/font/inter.xml")
            changed += 1
        else:
            print("  [OK - jo sovellettu] res/font/inter.xml")
    return changed


def patch_and_prune_strings(root: Path) -> int:
    res = root / "app/src/main/res"
    main_dir = root / "app/src/main"
    changed = 0

    # 1. Lisää uudet merkkijonot molempiin strings.xml-tiedostoihin
    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        text, nl = read_text_keep_nl(p)
        orig = text
        to_append = []
        for k, v in entries:
            line = f'    <string name="{k}">{v}</string>'
            pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
            if pat.search(text):
                text = pat.sub(lambda _m, rep=line: rep, text, count=1)
            else:
                to_append.append(line + "\n")
        if to_append:
            text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel} (uudet tekstit)")
            changed += 1

    # 2. Skannaa koko app/src/main kaikki R.string.* ja @string/* viittaukset ja poista käyttämättömät
    used_keys: set[str] = set()
    for p in main_dir.rglob("*"):
        if not p.is_file():
            continue
        if p.name == "strings.xml":
            continue
        if p.suffix not in (".kt", ".java", ".xml"):
            continue
        try:
            content = p.read_text(encoding="utf-8")
        except Exception:
            continue
        used_keys.update(re.findall(r"R\.string\.([a-zA-Z0-9_]+)", content))
        used_keys.update(re.findall(r"@string/([a-zA-Z0-9_]+)", content))

    pruned_any: list[str] = []
    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        p = res / rel
        text, nl = read_text_keep_nl(p)
        orig = text
        defined_keys = re.findall(r'<string name="([a-zA-Z0-9_]+)"', text)
        unused_here = [k for k in defined_keys if k not in used_keys]
        for k in unused_here:
            pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
            text = pat.sub("", text)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            if rel == "values/strings.xml":
                pruned_any = unused_here
            print(f"  [SIIVOTTU] {rel} (poistettu {len(unused_here)} käyttämätöntä merkkijonoa)")
            changed += 1
        else:
            print(f"  [OK - jo siivottu] {rel}")

    if pruned_any:
        print(f"  Poistetut merkkijonot: {', '.join(sorted(pruned_any))}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    if write_extras_helper(pkg / "YearlyReportExtrasHelper.kt"):
        changed += 1

    for fname, fn in [
        ("NativeStampShiftLogic.kt", patch_stamp_shift_logic),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += cleanup_unused_fonts(res)
    changed += patch_and_prune_strings(root)

    print(f"\nValmis! Muokattuja/luotuja/poistettuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
