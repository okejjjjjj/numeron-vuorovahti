package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Kaikkien aikojen Hall of Fame -uranäkymä sekä jaettava "Vuosi kuvana" PNG-kortti
 * (ilman palkka- tai yksikkötietoja yksityisyyden vuoksi).
 */
object YearlyShowcaseHelper {

    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    private val isSharingYearCard = AtomicBoolean(false)

    private val SALARY_EPOCH_DATE: LocalDate get() = ShiftAllowanceHelper.EPOCH_DATE

    internal data class SalaryProgressionStep(
        val entry: SalaryHistoryEntry,
        val comparableValue: Double,
        val deltaAmount: Double?,
        val deltaPercent: Double?
    )

    internal enum class CareerEuroMode {
        NONE,
        EXACT_HISTORY,
        INTERPOLATED_RAISES
    }

    internal data class YearlyAllowanceInput(
        val year: Int,
        val eveningMinutes: Int,
        val nightMinutes: Int,
        val saturdayMinutes: Int,
        val sundayMinutes: Int,
        val eveningEuros: Double?,
        val nightEuros: Double?,
        val saturdayEuros: Double?,
        val sundayEuros: Double?,
        val compensationCount: Int,
        val compensationTotalEuros: Double
    )

    internal data class CareerEuroEstimation(
        val mode: CareerEuroMode,
        val eveningEuros: Double,
        val nightEuros: Double,
        val saturdayEuros: Double,
        val sundayEuros: Double,
        val totalAllowanceEuros: Double,
        val compensationCount: Int,
        val compensationTotalEuros: Double,
        val combinedEuros: Double,
        val annualizedRaisePercent: Double?,
        val historyStepsCount: Int,
        val interpolatedYears: List<Int> = emptyList(),
        val interpolatedGapLabels: List<String> = emptyList(),
        val yearlyScaleFactors: Map<Int, Double> = emptyMap()
    )

    internal data class YearlyEarningsInput(
        val year: Int,
        val monthlyActiveFlags: BooleanArray,
        val monthlyBasePayEuros: DoubleArray,
        val monthlyAllowAndCompEuros: DoubleArray,
        val overtimeCashEuros: Double,
        val vacationIncrementEuros: Double,
        val holidayBonusEuros: Double,
        val holidayBonusMonth: Int
    )

    internal data class YearlyEarningsBreakdown(
        val year: Int,
        val activeMonthsCount: Int,
        val activeMonths: List<Int>,
        val basePayEuros: Double,
        val allowAndCompEuros: Double,
        val overtimeCashEuros: Double,
        val vacationAndBonusEuros: Double,
        val totalGrossEuros: Double,
        val monthlyComparableTotals: DoubleArray
    )

    internal data class YearEarningsComparisonRow(
        val curYear: Int,
        val prevYear: Int,
        val commonMonths: List<Int>,
        val isFullYear: Boolean,
        val curComparableEuros: Double,
        val prevComparableEuros: Double,
        val deltaEuros: Double,
        val deltaPercent: Double?
    )

    internal data class CareerEarningsSummary(
        val totalCoveredMonths: Int,
        val firstYear: Int,
        val lastYear: Int,
        val totalBasePayEuros: Double,
        val totalAllowAndCompEuros: Double,
        val totalOvertimeCashEuros: Double,
        val totalVacationAndBonusEuros: Double,
        val totalGrossEuros: Double,
        val averagePerActiveMonthEuros: Double,
        val yearlyBreakdowns: List<YearlyEarningsBreakdown>,
        val yearComparisons: List<YearEarningsComparisonRow>
    )

    private const val CAREER_DENSE_GAP_MAX_DAYS = 560L

    private fun entryHourlyRate(entry: SalaryHistoryEntry): Double =
        if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.coerceAtLeast(1).toDouble()
        }

    internal fun computeCareerAllowanceEurosPure(
        yearlyInputs: List<YearlyAllowanceInput>,
        salaryHistory: List<SalaryHistoryEntry>,
        tesRules: AllowanceTesRules = ShiftAllowanceHelper.presetRulesForProfile(ShiftAllowanceHelper.TES_PROFILE_SOTE),
        currentYear: Int = LocalDate.now().year,
        serviceStart: LocalDate? = null,
        autoExperienceBonus: Boolean = false
    ): CareerEuroEstimation? {
        if (yearlyInputs.isEmpty()) return null
        val history = salaryHistory
            .filter { it.value.isFinite() && it.value > 0.0 }
            .sortedBy { it.effectiveFrom }
        if (history.isEmpty()) return null

        val sortedYears = yearlyInputs.sortedBy { it.year }
        val firstYear = sortedYears.first().year
        val lastYear = sortedYears.last().year
        val isEuroMode = tesRules.rateMode == ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO
        val compCount = sortedYears.sumOf { it.compensationCount }
        val compEuros = sortedYears.sumOf { it.compensationTotalEuros }

        fun fallbackYearEuros(inp: YearlyAllowanceInput, hourly: Double): DoubleArray = doubleArrayOf(
            ShiftAllowanceHelper.computeRuleAllowanceEurosPure(inp.eveningMinutes, hourly, tesRules.eveningRate, isEuroMode),
            ShiftAllowanceHelper.computeRuleAllowanceEurosPure(inp.nightMinutes, hourly, tesRules.nightRate, isEuroMode),
            ShiftAllowanceHelper.computeRuleAllowanceEurosPure(inp.saturdayMinutes, hourly, tesRules.saturdayRate, isEuroMode),
            ShiftAllowanceHelper.computeRuleAllowanceEurosPure(inp.sundayMinutes, hourly, tesRules.sundayRatePercent, isEuroMode = false)
        )

        // Yhden vuoden ura: näytetään euromäärät jos vuosi on kuluva vuosi tai päivätty palkkahistoria kattaa sen.
        if (firstYear == lastYear) {
            val coveredSingleYear = firstYear >= currentYear ||
                history.any { it.effectiveFrom != SALARY_EPOCH_DATE && it.effectiveFrom.year <= firstYear }
            if (!coveredSingleYear) return null
            val inp = sortedYears.first()
            val fallbackRate = entryHourlyRate(history.last())
            val fb = fallbackYearEuros(inp, fallbackRate)
            val ev = inp.eveningEuros ?: fb[0]
            val ni = inp.nightEuros ?: fb[1]
            val sa = inp.saturdayEuros ?: fb[2]
            val su = inp.sundayEuros ?: fb[3]
            val tot = ev + ni + sa + su
            return CareerEuroEstimation(
                mode = CareerEuroMode.EXACT_HISTORY,
                eveningEuros = ev,
                nightEuros = ni,
                saturdayEuros = sa,
                sundayEuros = su,
                totalAllowanceEuros = tot,
                compensationCount = compCount,
                compensationTotalEuros = compEuros,
                combinedEuros = tot + compEuros,
                annualizedRaisePercent = null,
                historyStepsCount = history.size
            )
        }

        // Monivuotinen ura vaatii vähintään 2 palkkaporrasta (esim. alkupalkka + nykyinen palkka).
        if (history.size < 2) return null

        val careerStartDate = LocalDate.of(firstYear, 1, 1)
        val anchors = ArrayList<Pair<LocalDate, Double>>(history.size)
        for ((idx, entry) in history.withIndex()) {
            val anchorDate = if (idx == 0 && entry.effectiveFrom == SALARY_EPOCH_DATE) {
                val secondDate = history[1].effectiveFrom
                if (secondDate.isAfter(careerStartDate)) careerStartDate else secondDate.minusDays(365)
            } else {
                entry.effectiveFrom
            }
            anchors.add(anchorDate to entryHourlyRate(entry))
        }

        // Alkupään täytyy kattaa uran alku (EPOCH-alkupalkka tai viimeistään firstYear + 1).
        val firstAnchorDate = anchors.first().first
        if (firstAnchorDate.year > firstYear + 1) return null

        val careerEndDate = LocalDate.of(lastYear, 12, 31)
        var hasSparseGap = false
        for (i in 0 until anchors.lastIndex) {
            val (dA, rA) = anchors[i]
            val (dB, rB) = anchors[i + 1]
            val overlapsCareer = !dB.isBefore(careerStartDate) && !dA.isAfter(careerEndDate)
            if (overlapsCareer && abs(rB - rA) > 0.005) {
                val gapDays = ChronoUnit.DAYS.between(dA, dB)
                if (gapDays > CAREER_DENSE_GAP_MAX_DAYS) {
                    hasSparseGap = true
                    break
                }
            }
        }

        val totalSpanDays = ChronoUnit.DAYS.between(anchors.first().first, anchors.last().first)
        val firstRate = anchors.first().second
        val lastRate = anchors.last().second
        val annualizedPct = if (totalSpanDays >= 180L && firstRate > 0.0 && lastRate > 0.0) {
            val spanYears = totalSpanDays.toDouble() / 365.25
            ((lastRate / firstRate).pow(1.0 / spanYears) - 1.0) * 100.0
        } else {
            null
        }

        var evSum = 0.0
        var niSum = 0.0
        var saSum = 0.0
        var suSum = 0.0
        val interpolatedYears = ArrayList<Int>()
        val interpolatedGapLabels = LinkedHashSet<String>()
        val yearlyScaleFactors = HashMap<Int, Double>()

        for (inp in sortedYears) {
            val midDate = LocalDate.of(inp.year, 7, 1)
            val stepEntry = history.lastOrNull { !it.effectiveFrom.isAfter(midDate) } ?: history.first()
            val stepRate = entryHourlyRate(stepEntry)
            var useExactPrecomputed = !hasSparseGap
            var interpRate = stepRate

            if (hasSparseGap) {
                when {
                    !midDate.isAfter(anchors.first().first) -> {
                        useExactPrecomputed = true
                        interpRate = anchors.first().second
                    }
                    !midDate.isBefore(anchors.last().first) -> {
                        useExactPrecomputed = true
                        interpRate = anchors.last().second
                    }
                    else -> {
                        var segIdx = 0
                        while (segIdx + 1 < anchors.size && !anchors[segIdx + 1].first.isAfter(midDate)) {
                            segIdx++
                        }
                        val (dA, rA) = anchors[segIdx]
                        val (dB, rB) = anchors[(segIdx + 1).coerceAtMost(anchors.lastIndex)]
                        val segDays = ChronoUnit.DAYS.between(dA, dB)
                        if (segDays <= CAREER_DENSE_GAP_MAX_DAYS || abs(rB - rA) <= 0.005) {
                            useExactPrecomputed = true
                            interpRate = rA
                        } else {
                            useExactPrecomputed = false
                            val frac = (ChronoUnit.DAYS.between(dA, midDate).toDouble() / segDays.toDouble()).coerceIn(0.0, 1.0)
                            interpRate = if (rA > 0.0 && rB > 0.0) {
                                rA * (rB / rA).pow(frac)
                            } else {
                                rA + (rB - rA) * frac
                            }
                            interpolatedYears.add(inp.year)
                            interpolatedGapLabels.add("${dA.monthValue}/${dA.year}–${dB.monthValue}/${dB.year}")
                            if (stepRate > 0.0) {
                                yearlyScaleFactors[inp.year] = interpRate / stepRate
                            }
                        }
                    }
                }
            }

            if (useExactPrecomputed &&
                inp.eveningEuros != null &&
                inp.nightEuros != null &&
                inp.saturdayEuros != null &&
                inp.sundayEuros != null
            ) {
                evSum += inp.eveningEuros
                niSum += inp.nightEuros
                saSum += inp.saturdayEuros
                suSum += inp.sundayEuros
            } else {
                val expBoost = if (stepEntry.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                    1.0 + ShiftAllowanceHelper.resolveExperienceBonusPercentPure(
                        serviceStart = serviceStart,
                        date = midDate,
                        tesProfile = tesRules.profileKey,
                        enabled = autoExperienceBonus
                    ) / 100.0
                } else {
                    1.0
                }
                val calc = fallbackYearEuros(inp, interpRate * expBoost)
                evSum += calc[0]
                niSum += calc[1]
                saSum += calc[2]
                suSum += calc[3]
            }
        }

        val totAllow = evSum + niSum + saSum + suSum
        val effectiveMode = if (interpolatedYears.isNotEmpty()) {
            CareerEuroMode.INTERPOLATED_RAISES
        } else {
            CareerEuroMode.EXACT_HISTORY
        }
        return CareerEuroEstimation(
            mode = effectiveMode,
            eveningEuros = evSum,
            nightEuros = niSum,
            saturdayEuros = saSum,
            sundayEuros = suSum,
            totalAllowanceEuros = totAllow,
            compensationCount = compCount,
            compensationTotalEuros = compEuros,
            combinedEuros = totAllow + compEuros,
            annualizedRaisePercent = annualizedPct,
            historyStepsCount = history.size,
            interpolatedYears = interpolatedYears,
            interpolatedGapLabels = interpolatedGapLabels.toList(),
            yearlyScaleFactors = yearlyScaleFactors
        )
    }

    internal fun computeCareerEarningsPure(
        yearlyInputs: List<YearlyEarningsInput>,
        yearlyScaleFactors: Map<Int, Double> = emptyMap(),
        today: LocalDate = LocalDate.now()
    ): CareerEarningsSummary? {
        if (yearlyInputs.isEmpty()) return null
        val sorted = yearlyInputs.sortedBy { it.year }
        val breakdowns = ArrayList<YearlyEarningsBreakdown>(sorted.size)

        var totalMonths = 0
        var totalBase = 0.0
        var totalAllowComp = 0.0
        var totalOt = 0.0
        var totalVacBonus = 0.0

        for (inp in sorted) {
            val scale = (yearlyScaleFactors[inp.year] ?: 1.0).coerceIn(0.25, 4.0)
            val isCurrentYr = inp.year == today.year
            val maxMonth = if (isCurrentYr) today.monthValue else 12
            val activeMonths = ArrayList<Int>(12)
            val monthlyCompTotals = DoubleArray(12)
            var yrBase = 0.0
            var yrAllowComp = 0.0

            for (m in 1..maxMonth) {
                val idx = m - 1
                if (idx < inp.monthlyActiveFlags.size && inp.monthlyActiveFlags[idx]) {
                    activeMonths.add(m)
                    val mBase = (inp.monthlyBasePayEuros.getOrElse(idx) { 0.0 } * scale).coerceAtLeast(0.0)
                    val mAllow = (inp.monthlyAllowAndCompEuros.getOrElse(idx) { 0.0 } * scale).coerceAtLeast(0.0)
                    yrBase += mBase
                    yrAllowComp += mAllow
                    monthlyCompTotals[idx] = mBase + mAllow
                }
            }
            if (activeMonths.isEmpty()) continue

            val yrOt = (inp.overtimeCashEuros * scale).coerceAtLeast(0.0)
            val bonusMonthSafe = inp.holidayBonusMonth.coerceIn(1, 12)
            val includeBonus = bonusMonthSafe in activeMonths
            val yrBonus = if (includeBonus) (inp.holidayBonusEuros * scale).coerceAtLeast(0.0) else 0.0
            val yrVacInc = (inp.vacationIncrementEuros * scale).coerceAtLeast(0.0)
            if (yrBonus > 0.0) {
                monthlyCompTotals[bonusMonthSafe - 1] += yrBonus
            }
            val yrVacAndBonus = yrVacInc + yrBonus
            val yrTotal = yrBase + yrAllowComp + yrOt + yrVacAndBonus

            totalMonths += activeMonths.size
            totalBase += yrBase
            totalAllowComp += yrAllowComp
            totalOt += yrOt
            totalVacBonus += yrVacAndBonus

            breakdowns.add(
                YearlyEarningsBreakdown(
                    year = inp.year,
                    activeMonthsCount = activeMonths.size,
                    activeMonths = activeMonths,
                    basePayEuros = yrBase,
                    allowAndCompEuros = yrAllowComp,
                    overtimeCashEuros = yrOt,
                    vacationAndBonusEuros = yrVacAndBonus,
                    totalGrossEuros = yrTotal,
                    monthlyComparableTotals = monthlyCompTotals
                )
            )
        }
        val grandTotal = totalBase + totalAllowComp + totalOt + totalVacBonus
        if (breakdowns.isEmpty() || totalMonths <= 0 || grandTotal <= 0.0) return null

        val comparisons = ArrayList<YearEarningsComparisonRow>()
        for (i in 1 until breakdowns.size) {
            val prev = breakdowns[i - 1]
            val cur = breakdowns[i]
            if (cur.year != prev.year + 1) continue
            val common = cur.activeMonths.filter { it in prev.activeMonths }
            if (common.size < 3) continue
            val isFull = common.size == 12
            val curComp: Double
            val prevComp: Double
            if (isFull) {
                curComp = cur.totalGrossEuros
                prevComp = prev.totalGrossEuros
            } else {
                curComp = common.sumOf { cur.monthlyComparableTotals[it - 1] }
                prevComp = common.sumOf { prev.monthlyComparableTotals[it - 1] }
            }
            if (curComp <= 0.0 || prevComp <= 0.0) continue
            val delta = curComp - prevComp
            val pct = (delta / prevComp) * 100.0
            comparisons.add(
                YearEarningsComparisonRow(
                    curYear = cur.year,
                    prevYear = prev.year,
                    commonMonths = common,
                    isFullYear = isFull,
                    curComparableEuros = curComp,
                    prevComparableEuros = prevComp,
                    deltaEuros = delta,
                    deltaPercent = pct
                )
            )
        }

        return CareerEarningsSummary(
            totalCoveredMonths = totalMonths,
            firstYear = breakdowns.first().year,
            lastYear = breakdowns.last().year,
            totalBasePayEuros = totalBase,
            totalAllowAndCompEuros = totalAllowComp,
            totalOvertimeCashEuros = totalOt,
            totalVacationAndBonusEuros = totalVacBonus,
            totalGrossEuros = grandTotal,
            averagePerActiveMonthEuros = grandTotal / totalMonths.toDouble(),
            yearlyBreakdowns = breakdowns,
            yearComparisons = comparisons.sortedByDescending { it.curYear }
        )
    }

    internal data class SalaryProgressionSummary(
        val steps: List<SalaryProgressionStep>,
        val isHourlyBasis: Boolean,
        val isMixedMode: Boolean,
        val firstComparable: Double,
        val latestComparable: Double,
        val totalDeltaAmount: Double,
        val totalDeltaPercent: Double?,
        val raiseCount: Int,
        val annualizedPercent: Double? = null
    )

    internal fun computeSalaryProgressionPure(
        entries: List<SalaryHistoryEntry>,
        careerFirstYear: Int? = null
    ): SalaryProgressionSummary? {
        val sorted = entries
            .filter { it.value.isFinite() && it.value > 0.0 }
            .sortedBy { it.effectiveFrom }
        if (sorted.size < 2) return null

        val allMonthly = sorted.all { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY }
        val allHourly = sorted.all { it.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY }
        val isMixedMode = !allMonthly && !allHourly
        val isHourlyBasis = !allMonthly

        fun comparable(entry: SalaryHistoryEntry): Double = if (!isHourlyBasis) {
            entry.value
        } else if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.coerceAtLeast(1).toDouble()
        }

        val steps = ArrayList<SalaryProgressionStep>(sorted.size)
        var prevComp: Double? = null
        var raiseCount = 0
        for (entry in sorted) {
            val comp = comparable(entry)
            val deltaAmt = prevComp?.let { comp - it }
            val deltaPct = prevComp?.takeIf { it > 0.0 }?.let { ((comp - it) / it) * 100.0 }
            if (deltaAmt != null && deltaAmt > 0.005) {
                raiseCount++
            }
            steps.add(
                SalaryProgressionStep(
                    entry = entry,
                    comparableValue = comp,
                    deltaAmount = deltaAmt,
                    deltaPercent = deltaPct
                )
            )
            prevComp = comp
        }
        val firstComp = steps.first().comparableValue
        val latestComp = steps.last().comparableValue
        val totalDelta = latestComp - firstComp
        val totalPct = if (firstComp > 0.0) (totalDelta / firstComp) * 100.0 else null
        val firstDateRaw = steps.first().entry.effectiveFrom
        val lastDateRaw = steps.last().entry.effectiveFrom
        val effectiveStartDate = when {
            firstDateRaw != SALARY_EPOCH_DATE -> firstDateRaw
            careerFirstYear != null && lastDateRaw != SALARY_EPOCH_DATE -> {
                LocalDate.of(careerFirstYear, 1, 1).takeIf { it.isBefore(lastDateRaw) }
            }
            else -> null
        }
        val annualizedPct = if (effectiveStartDate != null &&
            lastDateRaw != SALARY_EPOCH_DATE &&
            firstComp > 0.0 &&
            latestComp > 0.0
        ) {
            val days = ChronoUnit.DAYS.between(effectiveStartDate, lastDateRaw)
            if (days >= 180L) {
                val yearsSpan = days.toDouble() / 365.25
                ((latestComp / firstComp).pow(1.0 / yearsSpan) - 1.0) * 100.0
            } else {
                null
            }
        } else {
            null
        }
        return SalaryProgressionSummary(
            steps = steps,
            isHourlyBasis = isHourlyBasis,
            isMixedMode = isMixedMode,
            firstComparable = firstComp,
            latestComparable = latestComp,
            totalDeltaAmount = totalDelta,
            totalDeltaPercent = totalPct,
            raiseCount = raiseCount,
            annualizedPercent = annualizedPct
        )
    }

    private data class CareerUnitStat(
        val unitName: String,
        val workedDays: Int,
        val totalMinutes: Int
    )

    private data class HofRecordRow(
        val dotHex: String,
        val label: String,
        val value: String,
        val highlight: CalendarFocusHighlight? = null
    )

    private data class HallOfFameData(
        val trackedYearsCount: Int,
        val firstYear: Int,
        val lastYear: Int,
        val totalCoveredMonths: Int,
        val totalWorkedDays: Int,
        val totalSickDays: Int,
        val totalOtherAbsenceDays: Int,
        val totalShifts: Int,
        val totalMinutes: Int,
        val totalMorning: Int,
        val totalEvening: Int,
        val totalNight: Int,
        val yearlyMinutes: List<Pair<Int, Int>>,
        val yearlyShifts: List<Pair<Int, Int>>,
        val yearlyAllowanceMinutes: List<Pair<Int, Int>>,
        val yearlySickDays: List<Pair<Int, Int>>,
        val weekdayWorkedDays: IntArray,
        val weekdayMinutes: IntArray,
        val hourlyMinutes: IntArray,
        val units: List<CareerUnitStat>,
        val allowances: YearlyReportExtrasHelper.YearlyAllowanceBreakdown?,
        val totalCommuteKm: Double,
        val totalCommuteDays: Int,
        val totalHolidaysWorked: Int,
        val bestWorkStreakDays: Int,
        val bestWorkStreakYear: Int,
        val bestWorkStreakDate: LocalDate?,
        val bestWorkStreakEndDate: LocalDate?,
        val bestSingleOffStreakWorkDays: Int,
        val bestSingleOffStreakSingleOffs: Int,
        val bestSingleOffStreakYear: Int,
        val bestSingleOffStreakDate: LocalDate?,
        val bestSingleOffStreakEndDate: LocalDate?,
        val bestOffStreakDays: Int,
        val bestOffStreakYear: Int,
        val bestOffStreakDate: LocalDate?,
        val bestOffStreakEndDate: LocalDate?,
        val busiestMonthMinutes: Int,
        val busiestMonthIndex: Int?,
        val busiestMonthYear: Int,
        val longestDayMinutes: Int,
        val longestDayDate: LocalDate?,
        val shortestDayMinutes: Int,
        val shortestDayDate: LocalDate?,
        val totalShortRestCount: Int,
        val shortestRestMinutes: Int?,
        val shortestRestDate: LocalDate?,
        val shortestRestPrevDate: LocalDate?,
        val totalFreeWeekends: Int,
        val totalCoveredWeekends: Int,
        val earliestStartMinutes: Int?,
        val latestEndMinutes: Int?,
        val latestEndWasOvernight: Boolean,
        val mostNightsInYear: Int,
        val mostNightsYear: Int,
        val requestHits: YearlyInsightsHelper.RequestHitStats?,
        val careerProfileKind: YearlyFunStatsHelper.ProfileKind,
        val careerProfileM1: Int,
        val careerProfileM2: Int,
        val careerMedals: List<HolidayMedalHelper.HolidayMedal>,
        val bestMorningStreakDays: Int = 0,
        val bestMorningStreakYear: Int = 0,
        val bestMorningStreakStart: LocalDate? = null,
        val bestMorningStreakEnd: LocalDate? = null,
        val bestEveningStreakDays: Int = 0,
        val bestEveningStreakYear: Int = 0,
        val bestEveningStreakStart: LocalDate? = null,
        val bestEveningStreakEnd: LocalDate? = null,
        val bestNightStreakDays: Int = 0,
        val bestNightStreakYear: Int = 0,
        val bestNightStreakStart: LocalDate? = null,
        val bestNightStreakEnd: LocalDate? = null,
        val bestPeriodShiftsCount: Int = 0,
        val bestPeriodShiftsMinutes: Int = 0,
        val bestPeriodShiftsYear: Int = 0,
        val bestPeriodShiftsStart: LocalDate? = null,
        val bestPeriodShiftsEnd: LocalDate? = null,
        val salaryProgression: SalaryProgressionSummary? = null,
        val careerEuroMode: CareerEuroMode = CareerEuroMode.NONE,
        val careerEuroAnnualizedPercent: Double? = null,
        val careerEuroHistorySteps: Int = 0,
        val careerEuroInterpolatedYears: List<Int> = emptyList(),
        val careerEuroInterpolatedGaps: List<String> = emptyList(),
        val careerEarnings: CareerEarningsSummary? = null,
        val nextServiceMilestone: ServiceMilestone? = null
    )


    // =========================================================================
    // 1. ALL TIME HALL OF FAME
    // =========================================================================

    private val hofCacheLock = Any()
    private var cachedHofKey: String? = null
    private var cachedHofData: HallOfFameData? = null

    private suspend fun computeHallOfFame(context: Context): HallOfFameData? = coroutineScope {
        val appCtx = context.applicationContext
        val currentYear = LocalDate.now().year
        val isDemo = DemoModeHelper.isDemoEnabled(appCtx)
        val en = DemoModeHelper.isEnglish(appCtx)
        val prefs = appCtx.numeronPrefs()
        val kmPref = prefs.getString(ShiftDomainUtils.demoScopedPrefKey(appCtx, PrefKeys.UNIT_COMMUTE_KM_JSON), "").orEmpty().hashCode()
        val mergePref = prefs.getString(ShiftDomainUtils.demoScopedPrefKey(appCtx, PrefKeys.UNIT_MERGE_MAP_JSON), "").orEmpty().hashCode()
        val salVer = ShiftAllowanceHelper.version
        val reqTs = ShiftRequestsHelper.getRequestsCacheTimestamp(appCtx)
        val anchorKey = ShiftDomainUtils.resolvePeriodAnchorMonday(appCtx).toString()
        val cacheKey = "$currentYear|$isDemo|$en|${HolidayMedalHelper.version}|${DayNotesManager.version}|${NumeronCacheStore.monthCacheVersion}|${YearlyArchiveStore.version}|$kmPref|$mergePref|$salVer|$reqTs|$anchorKey"
        synchronized(hofCacheLock) {
            if (cachedHofKey == cacheKey) {
                return@coroutineScope cachedHofData
            }
        }
        val years = YearDataLoader.resolveYearsWithData(appCtx, currentYear)

        var trackedYears = 0
        var firstYear = Int.MAX_VALUE
        var lastYear = 0
        var totalCoveredMonths = 0
        var totalWorkedDays = 0
        var totalSickDays = 0
        var totalOtherAbsenceDays = 0
        var totalShifts = 0
        var totalMinutes = 0
        var totalMorning = 0
        var totalEvening = 0
        var totalNight = 0
        var totalCommuteKm = 0.0
        var totalCommuteDays = 0
        val commuteKmMap = YearlyReportHelper.getUnitCommuteKmMap(appCtx)
        var totalHolidays = 0
        var totalPossibleHolidays = 0
        var totalOtherUnitShifts = 0
        var totalLongShifts = 0
        var longStreakYearsCount = 0
        var longOffYearsCount = 0
        var maxUnitsInSingleYear = 0

        val yearlyMinutesList = ArrayList<Pair<Int, Int>>()
        val yearlyShiftsList = ArrayList<Pair<Int, Int>>()
        val yearlyAllowanceMinutesList = ArrayList<Pair<Int, Int>>()
        val yearlySickDaysList = ArrayList<Pair<Int, Int>>()
        val weekdayWorkedDays = IntArray(7)
        val weekdayMinutes = IntArray(7)
        val hourlyMinutes = IntArray(24)

        var evMin = 0
        var niMin = 0
        var saMin = 0
        var suMin = 0
        val yearlyAllowanceInputs = ArrayList<YearlyAllowanceInput>()
        val yearlyEarningsInputs = ArrayList<YearlyEarningsInput>()
        val bonusMonthCfg = ShiftAllowanceHelper.getHolidayBonusMonth(appCtx)

        var bestWorkStreak = 0
        var bestWorkStreakYear = 0
        var bestWorkStreakDate: LocalDate? = null
        var bestWorkStreakEndDate: LocalDate? = null
        var bestSingleOffWork = 0
        var bestSingleOffGaps = 0
        var bestSingleOffYear = 0
        var bestSingleOffDate: LocalDate? = null
        var bestSingleOffEndDate: LocalDate? = null
        var bestOffStreak = 0
        var bestOffStreakYear = 0
        var bestOffStreakDate: LocalDate? = null
        var bestOffStreakEndDate: LocalDate? = null
        var busiestMonthMins = 0
        var busiestMonthIdx: Int? = null
        var busiestMonthYear = 0
        var longestDayMins = 0
        var longestDayDate: LocalDate? = null
        var shortestDayMins = Int.MAX_VALUE
        var shortestDayDate: LocalDate? = null
        var totalShortRestCount = 0
        var shortestRestMinutes: Int? = null
        var shortestRestDate: LocalDate? = null
        var shortestRestPrevDate: LocalDate? = null
        var totalFreeWeekends = 0
        var totalCoveredWeekends = 0
        var earliestStartMinutes: Int? = null
        var latestSameDayEnd: Int? = null
        var latestOvernightEnd: Int? = null
        var mostNights = 0
        var mostNightsYear = 0
        var bestMorningDays = 0
        var bestMorningYear = 0
        var bestMorningStart: LocalDate? = null
        var bestMorningEnd: LocalDate? = null
        var bestEveningDays = 0
        var bestEveningYear = 0
        var bestEveningStart: LocalDate? = null
        var bestEveningEnd: LocalDate? = null
        var bestNightDays = 0
        var bestNightYear = 0
        var bestNightStart: LocalDate? = null
        var bestNightEnd: LocalDate? = null
        var bestPeriodShifts = 0
        var bestPeriodShiftsMins = 0
        var bestPeriodShiftsYear = 0
        var bestPeriodShiftsStart: LocalDate? = null
        var bestPeriodShiftsEnd: LocalDate? = null

        val unitAggMap = LinkedHashMap<String, Pair<Int, Int>>()
        val bestMedalByKind = LinkedHashMap<HolidayMedalHelper.HolidayKind, HolidayMedalHelper.HolidayMedal>()

        val computedPairs = years.map { y ->
            async(Dispatchers.Default) {
                val rep = YearlyReportHelper.computeReport(appCtx, y, includeComparison = false, includeHourlyClock = true)
                if (rep.workedDays <= 0 && rep.totalShifts <= 0) return@async null
                val yKm = rep.extras?.commuteTotalKm ?: 0.0
                val yMedals = HolidayMedalHelper.computeYearMedals(
                    context = appCtx,
                    year = y,
                    coveredMonths = rep.coveredMonths,
                    nightCount = rep.nightCount,
                    sickDays = rep.sickDays,
                    unitsCount = rep.units.size,
                    longestWorkStreakDays = rep.funStats?.longestWorkStreakDays ?: 0,
                    longestSingleOffStreakDays = if ((rep.funStats?.longestSingleOffStreakSingleOffs ?: 0) > 0) (rep.funStats?.longestSingleOffStreakWorkDays ?: 0) else 0,
                    compensationCount = rep.extras?.allowances?.compensationCount ?: 0,
                    commuteTotalKm = yKm
                )
                Triple(y, rep, yMedals)
            }
        }.awaitAll().filterNotNull().sortedBy { it.first }

        for ((y, rep, yMedals) in computedPairs) {
            trackedYears++
            if (y < firstYear) firstYear = y
            if (y > lastYear) lastYear = y
            totalCoveredMonths += rep.coveredMonths
            totalWorkedDays += rep.workedDays
            totalSickDays += rep.sickDays
            totalOtherAbsenceDays += rep.otherAbsenceDays
            totalShifts += rep.totalShifts
            totalMinutes += rep.totalMinutes
            totalMorning += rep.morningCount
            totalEvening += rep.eveningCount
            totalNight += rep.nightCount
            yearlyMinutesList.add(y to rep.totalMinutes)
            yearlyShiftsList.add(y to rep.totalShifts)
            val yrAl = rep.extras?.allowances
            val yrAlMins = if (yrAl != null) yrAl.eveningMinutes + yrAl.nightMinutes + yrAl.saturdayMinutes + yrAl.sundayMinutes else 0
            yearlyAllowanceMinutesList.add(y to yrAlMins)
            yearlySickDaysList.add(y to rep.sickDays)

            rep.extras?.let { ex ->
                totalCommuteKm += ex.commuteTotalKm
                for (i in 0 until minOf(7, ex.weekdayWorkedDays.size)) {
                    weekdayWorkedDays[i] += ex.weekdayWorkedDays[i]
                }
                for (i in 0 until minOf(7, ex.weekdayMinutes.size)) {
                    weekdayMinutes[i] += ex.weekdayMinutes[i]
                }
                val al = ex.allowances
                evMin += al.eveningMinutes
                niMin += al.nightMinutes
                saMin += al.saturdayMinutes
                suMin += al.sundayMinutes
                yearlyAllowanceInputs.add(
                    YearlyAllowanceInput(
                        year = y,
                        eveningMinutes = al.eveningMinutes,
                        nightMinutes = al.nightMinutes,
                        saturdayMinutes = al.saturdayMinutes,
                        sundayMinutes = al.sundayMinutes,
                        eveningEuros = al.eveningEuros,
                        nightEuros = al.nightEuros,
                        saturdayEuros = al.saturdayEuros,
                        sundayEuros = al.sundayEuros,
                        compensationCount = al.compensationCount,
                        compensationTotalEuros = al.compensationTotalEuros
                    )
                )
                yearlyEarningsInputs.add(
                    YearlyEarningsInput(
                        year = y,
                        monthlyActiveFlags = ex.monthlyActiveFlags,
                        monthlyBasePayEuros = ex.monthlyBasePayEuros,
                        monthlyAllowAndCompEuros = ex.monthlyAllowAndCompEuros,
                        overtimeCashEuros = al.overtimeCashEuros ?: 0.0,
                        vacationIncrementEuros = al.vacationEstimate?.vacationIncrementEuros ?: 0.0,
                        holidayBonusEuros = al.vacationEstimate?.holidayBonusEuros ?: 0.0,
                        holidayBonusMonth = bonusMonthCfg
                    )
                )
            }

            (rep.hourlyMinutes ?: rep.insights?.hourlyMinutes)?.let { hm ->
                for (h in 0 until minOf(24, hm.size)) {
                    hourlyMinutes[h] += hm[h]
                }
            }

            if (rep.nightCount > mostNights) {
                mostNights = rep.nightCount
                mostNightsYear = y
            }

            for (u in rep.units) {
                val cur = unitAggMap[u.unitName]
                unitAggMap[u.unitName] = ((cur?.first ?: 0) + u.workedDays) to ((cur?.second ?: 0) + u.totalMinutes)
                if ((commuteKmMap[u.unitName] ?: 0.0) > 0.0) {
                    totalCommuteDays += u.commuteDays
                }
            }

            if (rep.units.size > maxUnitsInSingleYear) {
                maxUnitsInSingleYear = rep.units.size
            }
            rep.funStats?.let { fs ->
                totalHolidays += fs.holidaysWorkedCount
                totalPossibleHolidays += fs.holidaysTotalCount
                totalOtherUnitShifts += fs.otherUnitShiftsCount
                totalLongShifts += fs.longShiftsCount
                if (fs.longestWorkStreakDays >= 7) longStreakYearsCount++
                if (fs.longestOffStreakDays >= 24) longOffYearsCount++
                if (fs.longestWorkStreakDays > bestWorkStreak) {
                    bestWorkStreak = fs.longestWorkStreakDays
                    bestWorkStreakYear = y
                    bestWorkStreakDate = fs.longestWorkStreakStart
                    bestWorkStreakEndDate = fs.longestWorkStreakEnd
                }
                if (fs.longestSingleOffStreakSingleOffs > 0 && fs.longestSingleOffStreakWorkDays > bestSingleOffWork) {
                    bestSingleOffWork = fs.longestSingleOffStreakWorkDays
                    bestSingleOffGaps = fs.longestSingleOffStreakSingleOffs
                    bestSingleOffYear = y
                    bestSingleOffDate = fs.longestSingleOffStreakStart
                    bestSingleOffEndDate = fs.longestSingleOffStreakEnd
                }
                if (fs.longestOffStreakDays > bestOffStreak) {
                    bestOffStreak = fs.longestOffStreakDays
                    bestOffStreakYear = y
                    bestOffStreakDate = fs.longestOffStreakStart
                    bestOffStreakEndDate = fs.longestOffStreakEnd
                }
                if (fs.busiestMonth != null && fs.busiestMonthMinutes > busiestMonthMins) {
                    busiestMonthMins = fs.busiestMonthMinutes
                    busiestMonthIdx = fs.busiestMonth
                    busiestMonthYear = y
                }
                if (fs.longestDayMinutes > longestDayMins) {
                    longestDayMins = fs.longestDayMinutes
                    longestDayDate = fs.longestDayDate
                }
                if (fs.shortestDayMinutes in 1 until shortestDayMins) {
                    shortestDayMins = fs.shortestDayMinutes
                    shortestDayDate = fs.shortestDayDate
                }
                totalShortRestCount += fs.shortRestCount
                fs.shortestRestMinutes?.let { rMin ->
                    val curShort = shortestRestMinutes
                    if (curShort == null || rMin < curShort) {
                        shortestRestMinutes = rMin
                        shortestRestDate = fs.shortestRestDate
                        shortestRestPrevDate = fs.shortestRestPrevDate
                    }
                }
                totalFreeWeekends += fs.freeWeekendsCount
                totalCoveredWeekends += fs.coveredWeekendsCount
                fs.earliestStartMinutes?.let { sMin ->
                    val curEarly = earliestStartMinutes
                    if (curEarly == null || sMin < curEarly) {
                        earliestStartMinutes = sMin
                    }
                }
                fs.latestEndMinutes?.let { eMin ->
                    if (fs.latestEndWasOvernight) {
                        val curNightEnd = latestOvernightEnd
                        if (curNightEnd == null || eMin > curNightEnd) {
                            latestOvernightEnd = eMin
                        }
                    } else {
                        val curSameEnd = latestSameDayEnd
                        if (curSameEnd == null || eMin > curSameEnd) {
                            latestSameDayEnd = eMin
                        }
                    }
                }
                fs.longestMorningStreak?.let { ms ->
                    if (ms.days > bestMorningDays) {
                        bestMorningDays = ms.days
                        bestMorningYear = y
                        bestMorningStart = ms.startDate
                        bestMorningEnd = ms.endDate
                    }
                }
                fs.longestEveningStreak?.let { es ->
                    if (es.days > bestEveningDays) {
                        bestEveningDays = es.days
                        bestEveningYear = y
                        bestEveningStart = es.startDate
                        bestEveningEnd = es.endDate
                    }
                }
                fs.longestNightStreak?.let { ns ->
                    if (ns.days > bestNightDays) {
                        bestNightDays = ns.days
                        bestNightYear = y
                        bestNightStart = ns.startDate
                        bestNightEnd = ns.endDate
                    }
                }
                fs.maxShiftsPeriod?.let { mp ->
                    if (mp.shiftCount > bestPeriodShifts || (mp.shiftCount == bestPeriodShifts && mp.totalMinutes > bestPeriodShiftsMins)) {
                        bestPeriodShifts = mp.shiftCount
                        bestPeriodShiftsMins = mp.totalMinutes
                        bestPeriodShiftsYear = y
                        bestPeriodShiftsStart = mp.periodStart
                        bestPeriodShiftsEnd = mp.periodEnd
                    }
                }
            }

            for (m in yMedals) {
                val cur = bestMedalByKind[m.kind]
                val better = cur == null ||
                    m.tier.level > cur.tier.level ||
                    (m.tier.level == cur.tier.level && m.streakYears > cur.streakYears) ||
                    (m.tier.level == cur.tier.level && m.streakYears == cur.streakYears && m.metricValue > cur.metricValue) ||
                    (m.tier.level == cur.tier.level && m.streakYears == cur.streakYears && m.metricValue == cur.metricValue && m.year > cur.year)
                if (better) {
                    bestMedalByKind[m.kind] = m
                }
            }
        }

        if (trackedYears == 0) {
            synchronized(hofCacheLock) {
                cachedHofKey = cacheKey
                cachedHofData = null
            }
            return@coroutineScope null
        }

        val sortedUnits = unitAggMap.entries
            .map { CareerUnitStat(it.key, it.value.first, it.value.second) }
            .sortedWith(compareByDescending<CareerUnitStat> { it.totalMinutes }.thenByDescending { it.workedDays })

        val salaryActive = ShiftAllowanceHelper.isSalaryEstimatesActive(appCtx)
        val salaryHistory = if (salaryActive) ShiftAllowanceHelper.getSalaryHistory(appCtx) else emptyList()
        val careerEuroEst = if (salaryActive && yearlyAllowanceInputs.isNotEmpty()) {
            computeCareerAllowanceEurosPure(
                yearlyInputs = yearlyAllowanceInputs,
                salaryHistory = salaryHistory,
                tesRules = ShiftAllowanceHelper.getAllowanceTesRules(appCtx),
                currentYear = currentYear,
                serviceStart = ShiftAllowanceHelper.getServiceStartDate(appCtx),
                autoExperienceBonus = ShiftAllowanceHelper.isAutoExperienceBonusEnabled(appCtx)
            )
        } else {
            null
        }
        val totalAllowMin = evMin + niMin + saMin + suMin
        val careerAllowances = if (totalAllowMin > 0 || (careerEuroEst?.compensationCount ?: 0) > 0) {
            YearlyReportExtrasHelper.YearlyAllowanceBreakdown(
                eveningMinutes = evMin,
                nightMinutes = niMin,
                saturdayMinutes = saMin,
                sundayMinutes = suMin,
                totalAllowanceMinutes = totalAllowMin,
                eveningEuros = careerEuroEst?.eveningEuros,
                nightEuros = careerEuroEst?.nightEuros,
                saturdayEuros = careerEuroEst?.saturdayEuros,
                sundayEuros = careerEuroEst?.sundayEuros,
                totalAllowanceEuros = careerEuroEst?.totalAllowanceEuros,
                compensationCount = careerEuroEst?.compensationCount ?: 0,
                compensationTotalEuros = careerEuroEst?.compensationTotalEuros ?: 0.0,
                combinedEuros = careerEuroEst?.combinedEuros,
                baseHourlyRate = null,
                effectiveHourlyRate = null
            )
        } else {
            null
        }

        val reqHits = YearlyInsightsHelper.computeRequestHitStats(
            context = appCtx,
            rangeStart = LocalDate.of(firstYear, 1, 1),
            rangeEnd = LocalDate.of(lastYear, 12, 31)
        )

        val totalWorkedWeekends = (totalCoveredWeekends - totalFreeWeekends).coerceAtLeast(0)
        val effectiveCareerYears = (totalCoveredMonths / 12.0).coerceAtLeast(1.0)
        val (profKind, profM1, profM2) = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = totalShifts,
            morningCount = totalMorning,
            eveningCount = totalEvening,
            nightCount = totalNight,
            holidaysWorkedCount = totalHolidays,
            unitsCount = sortedUnits.size,
            yearsCount = trackedYears,
            otherUnitShiftsCount = totalOtherUnitShifts,
            workedWeekendsCount = totalWorkedWeekends,
            coveredWeekendsCount = totalCoveredWeekends,
            longestWorkStreakDays = bestWorkStreak,
            longShiftsCount = totalLongShifts,
            totalCommuteKm = totalCommuteKm,
            longestOffStreakDays = bestOffStreak,
            isCareer = true,
            effectiveYears = effectiveCareerYears,
            longStreakYearsCount = longStreakYearsCount,
            longOffYearsCount = longOffYearsCount,
            maxUnitsInSingleYear = maxUnitsInSingleYear,
            totalHolidaysCount = totalPossibleHolidays
        )

        val sortedMedals = bestMedalByKind.values.sortedWith(
            compareByDescending<HolidayMedalHelper.HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )

        val effLatestEnd = latestSameDayEnd ?: latestOvernightEnd
        val effLatestOvernight = latestSameDayEnd == null && latestOvernightEnd != null
        val careerEarnings = if (salaryActive && careerEuroEst != null && yearlyEarningsInputs.isNotEmpty()) {
            computeCareerEarningsPure(
                yearlyInputs = yearlyEarningsInputs,
                yearlyScaleFactors = careerEuroEst.yearlyScaleFactors
            )
        } else {
            null
        }
        val nextServiceMilestone = if (salaryActive) {
            ShiftAllowanceHelper.getServiceStartDate(appCtx)?.let { svcStart ->
                ShiftAllowanceHelper.resolveNextServiceMilestonePure(
                    serviceStart = svcStart,
                    today = LocalDate.now(),
                    tesProfile = ShiftAllowanceHelper.getTesProfile(appCtx)
                )
            }
        } else {
            null
        }
        val salaryProgression = if (salaryActive) {
            computeSalaryProgressionPure(salaryHistory, careerFirstYear = firstYear)
        } else {
            null
        }

        val built = HallOfFameData(
            trackedYearsCount = trackedYears,
            firstYear = firstYear,
            lastYear = lastYear,
            totalCoveredMonths = totalCoveredMonths,
            totalWorkedDays = totalWorkedDays,
            totalSickDays = totalSickDays,
            totalOtherAbsenceDays = totalOtherAbsenceDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            totalMorning = totalMorning,
            totalEvening = totalEvening,
            totalNight = totalNight,
            yearlyMinutes = yearlyMinutesList,
            yearlyShifts = yearlyShiftsList,
            yearlyAllowanceMinutes = yearlyAllowanceMinutesList,
            yearlySickDays = yearlySickDaysList,
            weekdayWorkedDays = weekdayWorkedDays,
            weekdayMinutes = weekdayMinutes,
            hourlyMinutes = hourlyMinutes,
            units = sortedUnits,
            allowances = careerAllowances,
            totalCommuteKm = totalCommuteKm,
            totalCommuteDays = totalCommuteDays,
            totalHolidaysWorked = totalHolidays,
            bestWorkStreakDays = bestWorkStreak,
            bestWorkStreakYear = bestWorkStreakYear,
            bestWorkStreakDate = bestWorkStreakDate,
            bestWorkStreakEndDate = bestWorkStreakEndDate,
            bestSingleOffStreakWorkDays = bestSingleOffWork,
            bestSingleOffStreakSingleOffs = bestSingleOffGaps,
            bestSingleOffStreakYear = bestSingleOffYear,
            bestSingleOffStreakDate = bestSingleOffDate,
            bestSingleOffStreakEndDate = bestSingleOffEndDate,
            bestOffStreakDays = bestOffStreak,
            bestOffStreakYear = bestOffStreakYear,
            bestOffStreakDate = bestOffStreakDate,
            bestOffStreakEndDate = bestOffStreakEndDate,
            busiestMonthMinutes = busiestMonthMins,
            busiestMonthIndex = busiestMonthIdx,
            busiestMonthYear = busiestMonthYear,
            longestDayMinutes = longestDayMins,
            longestDayDate = longestDayDate,
            shortestDayMinutes = if (shortestDayMins == Int.MAX_VALUE) 0 else shortestDayMins,
            shortestDayDate = shortestDayDate,
            totalShortRestCount = totalShortRestCount,
            shortestRestMinutes = shortestRestMinutes,
            shortestRestDate = shortestRestDate,
            shortestRestPrevDate = shortestRestPrevDate,
            totalFreeWeekends = totalFreeWeekends,
            totalCoveredWeekends = totalCoveredWeekends,
            earliestStartMinutes = earliestStartMinutes,
            latestEndMinutes = effLatestEnd,
            latestEndWasOvernight = effLatestOvernight,
            mostNightsInYear = mostNights,
            mostNightsYear = mostNightsYear,
            requestHits = reqHits,
            careerProfileKind = profKind,
            careerProfileM1 = profM1,
            careerProfileM2 = profM2,
            careerMedals = sortedMedals,
            bestMorningStreakDays = bestMorningDays,
            bestMorningStreakYear = bestMorningYear,
            bestMorningStreakStart = bestMorningStart,
            bestMorningStreakEnd = bestMorningEnd,
            bestEveningStreakDays = bestEveningDays,
            bestEveningStreakYear = bestEveningYear,
            bestEveningStreakStart = bestEveningStart,
            bestEveningStreakEnd = bestEveningEnd,
            bestNightStreakDays = bestNightDays,
            bestNightStreakYear = bestNightYear,
            bestNightStreakStart = bestNightStart,
            bestNightStreakEnd = bestNightEnd,
            bestPeriodShiftsCount = bestPeriodShifts,
            bestPeriodShiftsMinutes = bestPeriodShiftsMins,
            bestPeriodShiftsYear = bestPeriodShiftsYear,
            bestPeriodShiftsStart = bestPeriodShiftsStart,
            bestPeriodShiftsEnd = bestPeriodShiftsEnd,
            salaryProgression = salaryProgression,
            careerEuroMode = careerEuroEst?.mode ?: CareerEuroMode.NONE,
            careerEuroAnnualizedPercent = careerEuroEst?.annualizedRaisePercent,
            careerEuroHistorySteps = careerEuroEst?.historyStepsCount ?: 0,
            careerEuroInterpolatedYears = careerEuroEst?.interpolatedYears.orEmpty(),
            careerEuroInterpolatedGaps = careerEuroEst?.interpolatedGapLabels.orEmpty(),
            careerEarnings = careerEarnings,
            nextServiceMilestone = nextServiceMilestone
        )
        synchronized(hofCacheLock) {
            cachedHofKey = cacheKey
            cachedHofData = built
        }
        built
    }

    internal fun buildCareerHistoryPromptCard(
        context: Context,
        coveredMonths: Int,
        isEmpty: Boolean,
        onOpenPastFetch: () -> Unit,
        onDismissed: ((View) -> Unit)? = null
    ): LinearLayout? {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val hasRealConnection = !isDemo && UrlNormalizer.getSavedBaseUrl(context).isNotBlank()
        val prefs = context.numeronPrefs()
        val alreadyDismissed = prefs.getBoolean(PrefKeys.CAREER_HISTORY_PROMPT_DISMISSED, false)
        val pastAlreadyFetched = ShiftSyncCoordinator.hasSubstantialPastHistoryFetched(context)

        if (!isEmpty) {
            if (!hasRealConnection || coveredMonths >= 12 || alreadyDismissed || pastAlreadyFetched) {
                return null
            }
        }

        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = if (isEmpty) {
                UiStyleHelper.hairlineBg(context, altBg, 14f)
            } else {
                UiStyleHelper.hairlineBg(context, iBg, 14f, iBd)
            }
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        }

        card.addView(
            TextView(context).apply {
                text = when {
                    isEmpty && hasRealConnection -> DemoModeHelper.str(context, R.string.career_history_empty_body)
                    isEmpty -> DemoModeHelper.str(context, R.string.hof_empty)
                    coveredMonths == 1 -> DemoModeHelper.str(context, R.string.career_history_sparse_body_one)
                    else -> DemoModeHelper.str(context, R.string.career_history_sparse_body_many, coveredMonths)
                }
                setTextColor(if (isEmpty) mutedColor else infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isEmpty) 12.5f else 12f)
                setLineSpacing(0f, 1.18f)
            }
        )

        if (hasRealConnection) {
            val btnRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(10), 0, 0)
            }
            val btnFetch = Button(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (isEmpty) R.string.career_history_fetch_btn else R.string.career_history_fetch_short_btn
                )
                isAllCaps = false
                setTextColor(if (isEmpty) UiStyleHelper.onAccentColor() else infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = if (isEmpty) {
                    UiStyleHelper.primaryButtonBg(context, 10f)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 10f, strokeHex = iBd)
                }
                minHeight = 0
                minimumHeight = context.dp(36)
                setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    onOpenPastFetch()
                }
            }
            if (isEmpty) {
                btnRow.addView(btnFetch, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)))
            } else {
                btnRow.addView(
                    btnFetch,
                    LayoutParams(0, context.dp(36), 1f).apply { marginEnd = context.dp(8) }
                )
                val btnDismiss = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.career_history_dismiss_new_btn)
                    isAllCaps = false
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    minHeight = 0
                    minimumHeight = context.dp(36)
                    setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        prefs.edit().putBoolean(PrefKeys.CAREER_HISTORY_PROMPT_DISMISSED, true).apply()
                        onDismissed?.invoke(card) ?: run { card.visibility = View.GONE }
                    }
                }
                btnRow.addView(btnDismiss, LayoutParams(0, context.dp(36), 1f))
            }
            card.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        return card
    }

    fun showHallOfFameDialog(
        context: Context,
        initialScrollY: Int = 0,
        onOpenCalendarHighlight: ((CalendarFocusHighlight, Int) -> Unit)? = null
    ) {
        val mainAct = MainActivity.findIn(context)
        val openHighlightCallback: ((CalendarFocusHighlight, Int) -> Unit)? = onOpenCalendarHighlight
            ?: mainAct?.let { act ->
                { hl, savedScroll ->
                    act.openCalendarHighlight(hl) {
                        showHallOfFameDialog(context, initialScrollY = savedScroll)
                    }
                }
            }
        val appCtx = context.applicationContext
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val goldHex = UiStyleHelper.medalMetalHex(context, 3)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_kicker)
                setTextColor(UiStyleHelper.parseColorCached(goldHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(2), 0, context.dp(10))
            }
        )

        val contentHost = LinearLayout(context).apply { orientation = VERTICAL }
        contentHost.addView(
            ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(accentColor)
                setPadding(0, context.dp(32), 0, context.dp(32))
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.78f)
            .toInt()
            .coerceAtLeast(context.dp(340))
        val scroll = UiStyleHelper.createMaxHeightScrollView(context, maxScrollH, contentHost)
        root.addView(UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = context.dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) },
            accentHex = goldHex
        )

        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)).apply { topMargin = context.dp(6) }
        )

        dialog.show()

        val hofJob = AppCoroutines.launchIo {
            val hof = computeHallOfFame(appCtx)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (!dialog.isShowing) return@withContext
                contentHost.removeAllViews()

                val openPastFetchFromHof: () -> Unit = {
                    dialog.dismiss()
                    MainActivity.findIn(context)?.openSettingsToTab(0, scrollToPastFetch = true)
                }
                if (hof == null) {
                    buildCareerHistoryPromptCard(
                        context = context,
                        coveredMonths = 0,
                        isEmpty = true,
                        onOpenPastFetch = openPastFetchFromHof
                    )?.let { emptyCard ->
                        contentHost.addView(
                            emptyCard,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                topMargin = context.dp(4)
                                bottomMargin = context.dp(10)
                            }
                        )
                    }
                    UiStyleHelper.animateFadeIn(contentHost, 150L)
                    return@withContext
                }

                buildCareerHistoryPromptCard(
                    context = context,
                    coveredMonths = hof.totalCoveredMonths,
                    isEmpty = false,
                    onOpenPastFetch = openPastFetchFromHof,
                    onDismissed = { promptView ->
                        UiStyleHelper.beginSmoothLayoutTransition(contentHost, 160L)
                        promptView.visibility = View.GONE
                    }
                )?.let { promptCard ->
                    contentHost.addView(
                        promptCard,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = context.dp(10)
                        }
                    )
                }

                val animEnabled = UiStyleHelper.areAnimationsEnabled(context)
                val prefs = context.numeronPrefs()
                val (morningColor, eveningColor, nightColor) = UiStyleHelper.shiftCategoryColors(prefs)

                // 1. Bento Hero -kortti (samanlainen kuin vuosikoosteessa)
                val spanText = if (hof.firstYear == hof.lastYear) "${hof.firstYear}" else "${hof.firstYear}–${hof.lastYear}"
                val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(hof.totalMinutes, en)
                val totalDays24h = ShiftDomainUtils.formatDecimal(hof.totalMinutes / 1440.0, en, 1)
                val (heroInfoBg, heroInfoBd, heroInfoFg) = UiStyleHelper.infoColors(context)
                val heroCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.heroCornerAccentBg(
                        context = context,
                        startHex = UiStyleHelper.heroStartHex(context),
                        endHex = UiStyleHelper.heroEndHex(context),
                        radiusDp = 16f,
                        accentHex = goldHex,
                        strong = true
                    )
                    setPadding(context.dp(15), context.dp(13), context.dp(15), context.dp(12))
                }
                val heroTopRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                heroTopRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_hero_label)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.06f
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                heroTopRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_hero_span_pill, spanText, hof.totalCoveredMonths)
                        setTextColor(UiStyleHelper.parseColorCached(heroInfoFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, heroInfoBg, 99f, heroInfoBd)
                        setPadding(context.dp(9), context.dp(2), context.dp(9), context.dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(heroTopRow)

                val heroMainRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(6), 0, context.dp(3))
                }
                heroMainRow.addView(
                    TextView(context).apply {
                        text = "$totalHoursStr h"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                        setTypeface(typeface, Typeface.BOLD)
                        includeFontPadding = false
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                val shiftWordHero = DemoModeHelper.str(
                    context,
                    if (hof.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many
                )
                heroMainRow.addView(
                    TextView(context).apply {
                        text = "${hof.totalShifts} $shiftWordHero"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, altBg, 99f)
                        setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                heroCard.addView(heroMainRow)

                heroCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_fun_work_24h_val, totalDays24h)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, 0, 0, context.dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )

                val heroStrip = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 11f)
                    setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
                }
                val sickValColor = if (hof.totalSickDays == 0) {
                    UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
                } else {
                    UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
                }
                fun addHeroMetric(valStr: String, lblStr: String, valCol: Int, showDivider: Boolean) =
                    UiStyleHelper.addHeroMetricCell(
                        parent = heroStrip,
                        valueText = valStr,
                        labelText = lblStr,
                        valueColor = valCol,
                        showDivider = showDivider,
                        dividerColor = hairlineColor
                    )
                addHeroMetric(hof.totalWorkedDays.toString(), DemoModeHelper.str(context, R.string.yearly_stat_worked_days), primaryColor, true)
                addHeroMetric(hof.totalSickDays.toString(), DemoModeHelper.str(context, R.string.hof_hero_sick_short), sickValColor, true)
                addHeroMetric(hof.totalOtherAbsenceDays.toString(), DemoModeHelper.str(context, R.string.hof_hero_other_off_short), secondaryColor, false)
                heroCard.addView(heroStrip)
                contentHost.addView(heroCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })

                // 2. Vuorojakauma-donitsi (Aamu / Ilta / Yö)
                if (hof.totalShifts > 0) {
                    val totalF = hof.totalShifts.toFloat()
                    val chartCard = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(context.dp(13), context.dp(11), context.dp(13), context.dp(11))
                    }
                    val donut = YearlyReportHelper.DonutChartView(
                        context = context,
                        slices = listOf(
                            morningColor to hof.totalMorning.toFloat(),
                            eveningColor to hof.totalEvening.toFloat(),
                            nightColor to hof.totalNight.toFloat()
                        ),
                        centerMain = hof.totalShifts.toString(),
                        centerSub = shiftWordHero,
                        mainTextColor = primaryColor,
                        subTextColor = mutedColor
                    )
                    chartCard.addView(donut, LayoutParams(context.dp(92), context.dp(92)).apply { marginEnd = context.dp(14) })

                    val legendCol = LinearLayout(context).apply { orientation = VERTICAL }
                    fun addLegendRow(dotColor: Int, label: String, count: Int) =
                        UiStyleHelper.addShiftLegendRow(
                            parent = legendCol,
                            dotColor = dotColor,
                            label = label,
                            count = count,
                            totalFloat = totalF,
                            primaryColor = primaryColor,
                            secondaryColor = secondaryColor
                        )
                    addLegendRow(morningColor, DemoModeHelper.str(context, R.string.yearly_type_morning), hof.totalMorning)
                    addLegendRow(eveningColor, DemoModeHelper.str(context, R.string.yearly_type_evening), hof.totalEvening)
                    addLegendRow(nightColor, DemoModeHelper.str(context, R.string.yearly_type_night), hof.totalNight)
                    chartCard.addView(legendCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    contentHost.addView(chartCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
                }

                // 3. Vuosittainen vertailukaavio vaihdettavalla mittarilla (jos >= 2 vuotta dataa)
                if (hof.yearlyMinutes.size >= 2) {
                    val yrHeaderRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, context.dp(2), 0, context.dp(6))
                    }
                    val yrHeaderTv = TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.hof_yearly_chart_header)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.05f
                    }
                    yrHeaderRow.addView(yrHeaderTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    val yrDetailTv = TextView(context).apply {
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                    yrHeaderRow.addView(yrDetailTv)
                    contentHost.addView(yrHeaderRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                    val yrCard = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
                    }
                    val metricTabsRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(0, 0, 0, context.dp(6))
                    }
                    val chartHost = LinearLayout(context).apply { orientation = VERTICAL }
                    val yrLabels = Array(hof.yearlyMinutes.size) { idx ->
                        val yNum = hof.yearlyMinutes[idx].first
                        if (hof.yearlyMinutes.size <= 6) yNum.toString() else "'${yNum % 100}"
                    }
                    val earningsByYear = hof.careerEarnings?.yearlyBreakdowns?.associateBy { it.year }.orEmpty()
                    val compByCurYear = hof.careerEarnings?.yearComparisons?.associateBy { it.curYear }.orEmpty()
                    val showEarningsTab = hof.careerEarnings != null && earningsByYear.size >= 2
                    var selectedMetric = 0 // 0=työtunnit, 1=lisätunnit, 2=sairauspäivät, 3=tulot €
                    val metricButtons = ArrayList<TextView>(4)
                    val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)
                    val infoFgCol = UiStyleHelper.parseColorCached(infoFgHex)
                    val surfaceHex = UiStyleHelper.cardHex(context)

                    fun formatCompactK(eurosInt: Int): String {
                        return if (eurosInt >= 1000) {
                            "${ShiftDomainUtils.formatDecimal(eurosInt / 1000.0, en, 1)}k"
                        } else {
                            "$eurosInt €"
                        }
                    }

                    fun renderSelectedYearlyMetric(animateBars: Boolean) {
                        metricButtons.forEachIndexed { idx, tv ->
                            val active = idx == selectedMetric
                            tv.background = if (active) {
                                UiStyleHelper.rippleHairlineBg(context, infoBgHex, 8f, strokeHex = infoBdHex)
                            } else {
                                UiStyleHelper.rippleHairlineBg(context, surfaceHex, 8f)
                            }
                            tv.setTextColor(if (active) infoFgCol else mutedColor)
                            tv.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        }
                        val valuesArr: IntArray
                        val avgText: String
                        val chartAccentHex: String
                        val valFmt: ((Int) -> String)?
                        when (selectedMetric) {
                            1 -> {
                                valuesArr = IntArray(hof.yearlyAllowanceMinutes.size) { hof.yearlyAllowanceMinutes[it].second }
                                val avgMins = (valuesArr.sum().toDouble() / valuesArr.size.coerceAtLeast(1).toDouble()).roundToInt()
                                avgText = DemoModeHelper.str(context, R.string.hof_yearly_chart_avg, ShiftDomainUtils.formatHoursDecimal(avgMins, en))
                                chartAccentHex = UiStyleHelper.warningAccentHex(context)
                                valFmt = null
                            }
                            2 -> {
                                valuesArr = IntArray(hof.yearlySickDays.size) { hof.yearlySickDays[it].second }
                                val avgDays = valuesArr.sum().toDouble() / valuesArr.size.coerceAtLeast(1).toDouble()
                                avgText = DemoModeHelper.str(context, R.string.hof_yearly_chart_avg_days, ShiftDomainUtils.formatDecimal(avgDays, en, 1))
                                chartAccentHex = UiStyleHelper.negativeAccentHex(context)
                                valFmt = { v -> "$v ${DemoModeHelper.str(context, R.string.unit_day_short)}" }
                            }
                            3 -> {
                                valuesArr = IntArray(hof.yearlyMinutes.size) { i ->
                                    val yNum = hof.yearlyMinutes[i].first
                                    (earningsByYear[yNum]?.totalGrossEuros ?: 0.0).roundToInt().coerceAtLeast(0)
                                }
                                val avgMo = hof.careerEarnings?.averagePerActiveMonthEuros ?: 0.0
                                avgText = DemoModeHelper.str(
                                    context,
                                    R.string.hof_yearly_chart_avg_eur_mo,
                                    ShiftAllowanceHelper.formatEuros(avgMo, en)
                                )
                                chartAccentHex = UiStyleHelper.positiveTextHex(context)
                                valFmt = { v -> formatCompactK(v) }
                            }
                            else -> {
                                valuesArr = IntArray(hof.yearlyMinutes.size) { hof.yearlyMinutes[it].second }
                                val avgMins = (hof.totalMinutes.toDouble() / hof.yearlyMinutes.size.toDouble()).roundToInt()
                                avgText = DemoModeHelper.str(context, R.string.hof_yearly_chart_avg, ShiftDomainUtils.formatHoursDecimal(avgMins, en))
                                chartAccentHex = accentHex
                                valFmt = null
                            }
                        }
                        yrDetailTv.text = avgText
                        val yrChart = YearlyReportExtrasHelper.MonthlyHoursBarChartView(
                            context = context,
                            monthlyMinutes = valuesArr,
                            monthInitials = yrLabels,
                            en = en,
                            animateEnabled = animateBars,
                            onMonthSelected = { idx ->
                                if (idx == null || idx !in hof.yearlyMinutes.indices) {
                                    yrDetailTv.text = avgText
                                } else {
                                    val yNum = hof.yearlyMinutes[idx].first
                                    when (selectedMetric) {
                                        1 -> {
                                            val hStr = ShiftDomainUtils.formatHoursDecimal(valuesArr[idx], en)
                                            yrDetailTv.text = "$yNum: $hStr h"
                                        }
                                        2 -> {
                                            val dCnt = valuesArr[idx]
                                            val dWord = DemoModeHelper.str(context, if (dCnt == 1) R.string.day_word_one else R.string.day_word_many)
                                            yrDetailTv.text = "$yNum: $dCnt $dWord"
                                        }
                                        3 -> {
                                            val yrBr = earningsByYear[yNum]
                                            val totStr = ShiftAllowanceHelper.formatEuros(yrBr?.totalGrossEuros ?: 0.0, en)
                                            val cmp = compByCurYear[yNum]
                                            val deltaTag = if (cmp != null && abs(cmp.deltaEuros) >= 1.0) {
                                                val sgn = if (cmp.deltaEuros > 0.0) "+" else "−"
                                                val pStr = cmp.deltaPercent?.let { " ($sgn${ShiftDomainUtils.formatDecimal(abs(it), en, 1)} %)" }.orEmpty()
                                                " • $sgn${ShiftAllowanceHelper.formatEuros(abs(cmp.deltaEuros), en)}$pStr"
                                            } else {
                                                ""
                                            }
                                            yrDetailTv.text = "$yNum: ~$totStr$deltaTag"
                                        }
                                        else -> {
                                            val mins = hof.yearlyMinutes[idx].second
                                            val shCnt = hof.yearlyShifts.getOrNull(idx)?.second ?: 0
                                            val hStr = ShiftDomainUtils.formatHoursDecimal(mins, en)
                                            val shWord = DemoModeHelper.str(context, if (shCnt == 1) R.string.shift_word_one else R.string.shift_word_many)
                                            yrDetailTv.text = DemoModeHelper.str(context, R.string.yearly_monthly_chart_sel, yNum.toString(), hStr, shCnt, shWord)
                                        }
                                    }
                                }
                            },
                            accentHexOverride = chartAccentHex,
                            barValueFormatter = valFmt
                        )
                        chartHost.removeAllViews()
                        chartHost.addView(yrChart, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(116)))
                    }

                    val metricLabels = ArrayList<String>(4).apply {
                        add(DemoModeHelper.str(context, R.string.hof_metric_work_hours))
                        add(DemoModeHelper.str(context, R.string.hof_metric_allowance_hours))
                        add(DemoModeHelper.str(context, R.string.hof_metric_sick_days))
                        if (showEarningsTab) {
                            add(DemoModeHelper.str(context, R.string.hof_metric_earnings))
                        }
                    }
                    metricLabels.forEachIndexed { idx, lbl ->
                        val chip = TextView(context).apply {
                            text = lbl
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (metricLabels.size >= 4) 10.2f else 11f)
                            gravity = Gravity.CENTER
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(context.dp(4), context.dp(5), context.dp(4), context.dp(5))
                            setOnClickListener {
                                if (selectedMetric != idx) {
                                    UiStyleHelper.performTickHaptic(it)
                                    selectedMetric = idx
                                    renderSelectedYearlyMetric(animateBars = animEnabled)
                                }
                            }
                        }
                        metricButtons.add(chip)
                        metricTabsRow.addView(
                            chip,
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (idx < metricLabels.lastIndex) marginEnd = context.dp(if (metricLabels.size >= 4) 4 else 6)
                            }
                        )
                    }
                    yrCard.addView(metricTabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    yrCard.addView(chartHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    renderSelectedYearlyMetric(animateBars = animEnabled)
                    contentHost.addView(yrCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
                }

                // 4. Työpäivät viikonpäivittäin + 24 h uran vuorokello
                YearlyReportExtrasHelper.appendWeekdayBarChartSection(context, contentHost, hof.weekdayWorkedDays, hof.weekdayMinutes)
                YearlyInsightsHelper.appendShiftClock24hSection(context, contentHost, hof.hourlyMinutes)

                // 5. Toimipisteet koko uralta
                if (hof.units.isNotEmpty()) {
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_units_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, context.dp(2), 0, context.dp(6))
                        }
                    )
                    val unitsBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(context.dp(12), context.dp(11), context.dp(12), context.dp(9))
                    }
                    val palette = UiStyleHelper.unitChartPalette(context)
                    val totUnitMins = hof.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                    val segments = hof.units.mapIndexed { idx, u ->
                        palette[idx % palette.size] to u.totalMinutes.toFloat()
                    }
                    unitsBox.addView(
                        YearlyReportHelper.StackedBarView(context, segments),
                        LayoutParams(LayoutParams.MATCH_PARENT, context.dp(12)).apply { bottomMargin = context.dp(9) }
                    )
                    hof.units.forEachIndexed { idx, u ->
                        val uColor = palette[idx % palette.size]
                        val uHours = ShiftDomainUtils.formatHoursDecimal(u.totalMinutes, en)
                        val uPct = ((u.totalMinutes.toFloat() / totUnitMins.toFloat()) * 100f).roundToInt()
                        val row = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, context.dp(4), 0, context.dp(4))
                        }
                        row.addView(
                            View(context).apply {
                                background = UiStyleHelper.ovalBg(uColor)
                            },
                            LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(8) }
                        )
                        row.addView(
                            TextView(context).apply {
                                text = u.unitName
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                setTypeface(typeface, Typeface.BOLD)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                        )
                        row.addView(
                            TextView(context).apply {
                                text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        unitsBox.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        if (idx < hof.units.lastIndex) {
                            unitsBox.addView(
                                View(context).apply { setBackgroundColor(hairlineColor) },
                                LayoutParams(LayoutParams.MATCH_PARENT, 1)
                            )
                        }
                    }
                    contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
                }

                // 6. Koko uran lisät (euromäärät kun palkkahistoria on kattava tai alku- ja nykypalkka annettu)
                hof.allowances?.let { allow ->
                    val salaryActiveUi = ShiftAllowanceHelper.isSalaryEstimatesActive(context)
                    val hofHeaderRes = if (hof.careerEuroMode != CareerEuroMode.NONE) {
                        R.string.hof_allowances_euros_header
                    } else {
                        R.string.hof_allowances_hours_header
                    }
                    val hofAllowNotice = when (hof.careerEuroMode) {
                        CareerEuroMode.EXACT_HISTORY -> {
                            if (hof.firstYear == hof.lastYear) {
                                DemoModeHelper.str(context, R.string.hof_allowances_basis_single_year, hof.firstYear)
                            } else {
                                DemoModeHelper.str(
                                    context,
                                    R.string.hof_allowances_basis_exact,
                                    hof.firstYear,
                                    hof.lastYear,
                                    hof.careerEuroHistorySteps
                                )
                            }
                        }
                        CareerEuroMode.INTERPOLATED_RAISES -> {
                            val interpYrs = hof.careerEuroInterpolatedYears
                            val gapLbls = hof.careerEuroInterpolatedGaps
                            if (hof.careerEuroHistorySteps >= 3 && interpYrs.isNotEmpty() && gapLbls.isNotEmpty()) {
                                val yrsLabel = if (interpYrs.size == 1) {
                                    interpYrs.first().toString()
                                } else {
                                    "${interpYrs.first()}–${interpYrs.last()}"
                                }
                                DemoModeHelper.str(
                                    context,
                                    R.string.hof_allowances_basis_partial_gaps,
                                    hof.careerEuroHistorySteps,
                                    yrsLabel,
                                    gapLbls.joinToString(", ")
                                )
                            } else {
                                val ann = hof.careerEuroAnnualizedPercent
                                if (ann != null && abs(ann) >= 0.05) {
                                    val sign = if (ann > 0.0) "+" else "−"
                                    val pctStr = "$sign${ShiftDomainUtils.formatDecimal(abs(ann), en, 1)} %"
                                    DemoModeHelper.str(
                                        context,
                                        R.string.hof_allowances_basis_interpolated,
                                        pctStr,
                                        hof.firstYear,
                                        hof.lastYear
                                    )
                                } else {
                                    DemoModeHelper.str(
                                        context,
                                        R.string.hof_allowances_basis_interpolated_flat,
                                        hof.firstYear,
                                        hof.lastYear
                                    )
                                }
                            }
                        }
                        CareerEuroMode.NONE -> {
                            if (salaryActiveUi) {
                                DemoModeHelper.str(context, R.string.hof_allowances_hint_add_history)
                            } else {
                                null
                            }
                        }
                    }
                    YearlyReportExtrasHelper.appendAllowancesBreakdownSection(
                        context = context,
                        parent = contentHost,
                        allow = allow,
                        onEditSalary = if (salaryActiveUi) {
                            {
                                SalarySettingsSheet.show(context) {
                                    dialog.dismiss()
                                    showHallOfFameDialog(context)
                                }
                            }
                        } else {
                            null
                        },
                        headerRes = hofHeaderRes,
                        customNoticeText = hofAllowNotice,
                        customNoticeIsWarning = false
                    )
                }

                // 6a. Koko Numeron-uran arvioidut palkkatulot & euromääräinen vuosivertailu (+/-)
                hof.careerEarnings?.let { earn ->
                    appendCareerEarningsSection(context, contentHost, earn, hof, en)
                }

                // 6b. Palkkakehitys (vain jos palkka-arvio päällä ja palkkahistoriassa >= 2 porrasta)
                hof.salaryProgression?.let { prog ->
                    appendSalaryProgressionSection(context, contentHost, prog, en, hof.nextServiceMilestone)
                }

                // 7. Koko uran profiili + mitalivitriini
                val profileCard = YearlyFunStatsHelper.createProfileCardView(
                    context = context,
                    kind = hof.careerProfileKind,
                    metric1 = hof.careerProfileM1,
                    metric2 = hof.careerProfileM2,
                    animEnabled = animEnabled,
                    kickerRes = R.string.hof_profile_kicker,
                    isCareer = true
                )
                contentHost.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })

                if (hof.careerMedals.isNotEmpty()) {
                    HolidayMedalHelper.appendYearMedalsCard(
                        context = context,
                        parent = contentHost,
                        medals = hof.careerMedals,
                        animateEnabled = animEnabled
                    )
                }

                // 8. Laajennetut kaikkien aikojen ennätykset
                val records = ArrayList<HofRecordRow>()
                val posHex = UiStyleHelper.positiveTextHex(context)
                val warnHex = UiStyleHelper.warningIconHex(context)
                val negHex = UiStyleHelper.negativeTextHex(context)
                val reqHex = UiStyleHelper.requestColors(context).third
                if (hof.bestWorkStreakDays >= 2) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_work_streak)
                    val valStr = DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestWorkStreakDays, hof.bestWorkStreakYear)
                    val sDate = hof.bestWorkStreakDate
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestWorkStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.bestSingleOffStreakSingleOffs > 0 && hof.bestSingleOffStreakWorkDays >= 5) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_single_off_streak)
                    val valStr = DemoModeHelper.str(
                        context,
                        R.string.hof_rec_single_off_val,
                        hof.bestSingleOffStreakWorkDays,
                        hof.bestSingleOffStreakSingleOffs,
                        hof.bestSingleOffStreakYear
                    )
                    val sDate = hof.bestSingleOffStreakDate
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestSingleOffStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.bestOffStreakDays >= 3) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_off_streak)
                    val valStr = DemoModeHelper.str(context, R.string.hof_rec_days_year, hof.bestOffStreakDays, hof.bestOffStreakYear)
                    val sDate = hof.bestOffStreakDate
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestOffStreakEndDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.busiestMonthIndex != null && hof.busiestMonthMinutes > 0) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_busiest_month)
                    val mNames = DemoModeHelper.strArray(context, R.array.months_full)
                    val mName = mNames.getOrElse(hof.busiestMonthIndex - 1) { "${hof.busiestMonthIndex}" }
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.busiestMonthMinutes, en)
                    val valStr = "$mName ${hof.busiestMonthYear} ($hStr h)"
                    val targetYm = YearMonth.of(hof.busiestMonthYear, hof.busiestMonthIndex.coerceIn(1, 12))
                    records.add(
                        HofRecordRow(
                            accentHex,
                            lbl,
                            valStr,
                            highlight = CalendarFocusHighlight(
                                startDate = targetYm.atDay(1),
                                endDate = targetYm.atEndOfMonth(),
                                label = "$lbl • $valStr",
                                accentHex = accentHex,
                                highlightCells = false
                            )
                        )
                    )
                }
                if (hof.longestDayMinutes > 0) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_longest_day)
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.longestDayMinutes, en)
                    val dPart = hof.longestDayDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE)?.let { " ($it)" }.orEmpty()
                    val valStr = "$hStr h$dPart"
                    records.add(
                        HofRecordRow(
                            warnHex,
                            lbl,
                            valStr,
                            highlight = hof.longestDayDate?.let { d ->
                                CalendarFocusHighlight(
                                    startDate = d,
                                    endDate = d,
                                    label = "$lbl • $valStr",
                                    accentHex = warnHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.shortestDayMinutes > 0 && hof.shortestDayMinutes < hof.longestDayMinutes) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_shortest_day)
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.shortestDayMinutes, en)
                    val dPart = hof.shortestDayDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE)?.let { " ($it)" }.orEmpty()
                    val valStr = "$hStr h$dPart"
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            valStr,
                            highlight = hof.shortestDayDate?.let { d ->
                                CalendarFocusHighlight(
                                    startDate = d,
                                    endDate = d,
                                    label = "$lbl • $valStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.totalShortRestCount > 0 && hof.shortestRestMinutes != null) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_short_rests)
                    val restStr = YearlyFunStatsHelper.formatRestDuration(context, hof.shortestRestMinutes)
                    val restDate = hof.shortestRestDate
                    val restStart = hof.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
                    records.add(
                        HofRecordRow(
                            negHex,
                            lbl,
                            DemoModeHelper.str(
                                context,
                                R.string.yearly_fun_short_rests_val,
                                hof.totalShortRestCount,
                                restStr
                            ),
                            highlight = if (restStart != null && restDate != null) {
                                CalendarFocusHighlight(
                                    startDate = restStart,
                                    endDate = restDate,
                                    label = "$lbl • $restStr",
                                    accentHex = negHex,
                                    highlightCells = true
                                )
                            } else null
                        )
                    )
                } else if (hof.shortestRestMinutes != null) {
                    val lbl = DemoModeHelper.str(context, R.string.yearly_fun_tightest_rest)
                    val restStr = YearlyFunStatsHelper.formatRestDuration(context, hof.shortestRestMinutes)
                    val restDate = hof.shortestRestDate
                    val restStart = hof.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
                    records.add(
                        HofRecordRow(
                            posHex,
                            lbl,
                            restStr,
                            highlight = if (restStart != null && restDate != null) {
                                CalendarFocusHighlight(
                                    startDate = restStart,
                                    endDate = restDate,
                                    label = "$lbl • $restStr",
                                    accentHex = posHex,
                                    highlightCells = true
                                )
                            } else null
                        )
                    )
                }
                if (hof.totalCoveredWeekends > 0) {
                    val wkPct = ((hof.totalFreeWeekends.toDouble() / hof.totalCoveredWeekends.toDouble()) * 100.0).roundToInt()
                    records.add(
                        HofRecordRow(
                            posHex,
                            DemoModeHelper.str(context, R.string.yearly_fun_free_weekends),
                            "${hof.totalFreeWeekends} / ${hof.totalCoveredWeekends} ($wkPct %)"
                        )
                    )
                }
                if (hof.totalHolidaysWorked > 0) {
                    records.add(
                        HofRecordRow(
                            warnHex,
                            DemoModeHelper.str(context, R.string.hof_total_holidays),
                            "${hof.totalHolidaysWorked}"
                        )
                    )
                }
                if (hof.earliestStartMinutes != null && hof.latestEndMinutes != null) {
                    val earlyStr = ShiftDomainUtils.formatClockMinutes(hof.earliestStartMinutes)
                    val lateStr = ShiftDomainUtils.formatClockMinutes(hof.latestEndMinutes)
                    val extVal = if (hof.latestEndWasOvernight) {
                        DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes_overnight, earlyStr, lateStr)
                    } else {
                        "$earlyStr / $lateStr"
                    }
                    records.add(
                        HofRecordRow(
                            accentHex,
                            DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes),
                            extVal
                        )
                    )
                }
                fun addHofCatStreak(days: Int, yr: Int, sDate: LocalDate?, eDate: LocalDate?, labelRes: Int, dotHex: String) {
                    if (days < 2) return
                    val lbl = DemoModeHelper.str(context, labelRes)
                    val valStr = DemoModeHelper.str(context, R.string.hof_rec_days_year, days, yr)
                    records.add(
                        HofRecordRow(
                            dotHex,
                            lbl,
                            valStr,
                            highlight = sDate?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = eDate ?: sd,
                                    label = "$lbl • $valStr",
                                    accentHex = dotHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                addHofCatStreak(hof.bestMorningStreakDays, hof.bestMorningStreakYear, hof.bestMorningStreakStart, hof.bestMorningStreakEnd, R.string.hof_rec_morning_streak, posHex)
                addHofCatStreak(hof.bestEveningStreakDays, hof.bestEveningStreakYear, hof.bestEveningStreakStart, hof.bestEveningStreakEnd, R.string.hof_rec_evening_streak, warnHex)
                addHofCatStreak(hof.bestNightStreakDays, hof.bestNightStreakYear, hof.bestNightStreakStart, hof.bestNightStreakEnd, R.string.hof_rec_night_streak, reqHex)
                if (hof.bestPeriodShiftsCount > 0) {
                    val lbl = DemoModeHelper.str(context, R.string.hof_rec_max_period_shifts)
                    val hStr = ShiftDomainUtils.formatHoursDecimal(hof.bestPeriodShiftsMinutes, en)
                    val valStr = DemoModeHelper.str(
                        context,
                        R.string.hof_rec_max_period_shifts_val,
                        hof.bestPeriodShiftsCount,
                        hStr,
                        hof.bestPeriodShiftsYear
                    )
                    val pStart = hof.bestPeriodShiftsStart
                    records.add(
                        HofRecordRow(
                            accentHex,
                            lbl,
                            valStr,
                            highlight = pStart?.let { sd ->
                                CalendarFocusHighlight(
                                    startDate = sd,
                                    endDate = hof.bestPeriodShiftsEnd ?: sd.plusDays(20),
                                    label = "$lbl • $valStr",
                                    accentHex = accentHex,
                                    highlightCells = true
                                )
                            }
                        )
                    )
                }
                if (hof.mostNightsInYear > 0) {
                    records.add(
                        HofRecordRow(
                            reqHex,
                            DemoModeHelper.str(context, R.string.hof_rec_most_nights),
                            DemoModeHelper.str(context, R.string.hof_rec_nights_year, hof.mostNightsInYear, hof.mostNightsYear)
                        )
                    )
                }
                hof.requestHits?.let { rh ->
                    val pct = rh.hitPercent
                    if (pct != null && rh.decided > 0) {
                        records.add(
                            HofRecordRow(
                                posHex,
                                DemoModeHelper.str(context, R.string.hof_req_hits_label),
                                DemoModeHelper.str(context, R.string.hof_req_hits_val, pct, rh.approved, rh.decided)
                            )
                        )
                    }
                }

                if (records.isNotEmpty()) {
                    val anyLinkable = openHighlightCallback != null && records.any { it.highlight != null }
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.hof_records_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, context.dp(2), 0, context.dp(6))
                        }
                    )
                    val recCard = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                    }
                    records.forEachIndexed { idx, item ->
                        val hl = item.highlight
                        val clickable = openHighlightCallback != null && hl != null
                        val r = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(context.dp(4), context.dp(5), context.dp(4), context.dp(5))
                            if (openHighlightCallback != null && hl != null) {
                                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                                setOnClickListener {
                                    UiStyleHelper.performTickHaptic(it)
                                    val savedScrollY = scroll.scrollY
                                    dialog.dismiss()
                                    openHighlightCallback.invoke(hl, savedScrollY)
                                }
                            }
                        }
                        r.addView(
                            View(context).apply {
                                background = UiStyleHelper.ovalBg(item.dotHex)
                            },
                            LayoutParams(context.dp(7), context.dp(7)).apply { marginEnd = context.dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = item.label
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                        )
                        r.addView(
                            TextView(context).apply {
                                text = item.value
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.END
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        if (anyLinkable) {
                            if (clickable) {
                                r.addView(
                                    TextView(context).apply {
                                        text = "›"
                                        setTextColor(mutedColor)
                                        alpha = 0.72f
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                                        includeFontPadding = false
                                    },
                                    LayoutParams(context.dp(12), LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(4) }
                                )
                            } else {
                                r.addView(
                                    View(context),
                                    LayoutParams(context.dp(12), 1).apply { marginStart = context.dp(4) }
                                )
                            }
                        }
                        recCard.addView(r)
                        if (idx < records.lastIndex) {
                            recCard.addView(
                                View(context).apply { setBackgroundColor(hairlineColor) },
                                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                                    marginStart = context.dp(4)
                                    marginEnd = context.dp(4)
                                }
                            )
                        }
                    }
                    contentHost.addView(recCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
                }

                // 9. Työmatkat Suomen kartalla (koko ura)
                YearlyFunStatsHelper.appendCommuteMapCard(
                    context = context,
                    parent = contentHost,
                    totalCommuteKm = hof.totalCommuteKm,
                    animEnabled = animEnabled,
                    delayMs = 40L,
                    showFunTimeComparison = true,
                    commuteDays = hof.totalCommuteDays,
                    trackedYearsCount = hof.trackedYearsCount,
                    unitNames = hof.units.map { it.unitName }
                )
                UiStyleHelper.animateFadeIn(contentHost, 165L)
                if (initialScrollY > 0) {
                    scroll.post {
                        if (dialog.isShowing) scroll.scrollTo(0, initialScrollY)
                    }
                }
            }
        }
        dialog.setOnDismissListener { hofJob.cancel() }
    }

    private fun formatCommonMonthsSpan(context: Context, months: List<Int>): String {
        val mShort = DemoModeHelper.strArray(context, R.array.months_short)
        val sorted = months.distinct().sorted()
        if (sorted.isEmpty()) return ""
        val firstName = mShort.getOrElse(sorted.first() - 1) { sorted.first().toString() }
        val lastName = mShort.getOrElse(sorted.last() - 1) { sorted.last().toString() }
        val isContiguous = sorted.size > 1 && (sorted.last() - sorted.first() + 1 == sorted.size)
        val spanPart = when {
            sorted.size == 1 -> firstName
            isContiguous -> "$firstName–$lastName"
            else -> sorted.joinToString(", ") { mShort.getOrElse(it - 1) { it.toString() } }
        }
        return DemoModeHelper.str(context, R.string.hof_earnings_common_months_sub, spanPart, sorted.size)
    }

    private fun appendCareerEarningsSection(
        context: Context,
        parent: LinearLayout,
        earn: CareerEarningsSummary,
        hof: HallOfFameData,
        en: Boolean
    ) {
        val altBg = UiStyleHelper.cardAltHex(context)
        val surfaceBg = UiStyleHelper.cardHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
        val (negBgHex, negBdHex, negFgHex) = UiStyleHelper.negativeColors(context)
        val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)
        val posColor = UiStyleHelper.parseColorCached(posFgHex)
        val negColor = UiStyleHelper.parseColorCached(negFgHex)

        val hdrRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(4), 0, context.dp(6))
        }
        hdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_earnings_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val spanLabel = if (earn.firstYear == earn.lastYear) "${earn.firstYear}" else "${earn.firstYear}–${earn.lastYear}"
        hdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_earnings_coverage_pill, earn.totalCoveredMonths, spanLabel)
                setTextColor(UiStyleHelper.parseColorCached(infoFgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, infoBgHex, 99f, infoBdHex)
                setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        parent.addView(hdrRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = posFgHex,
                strong = false
            )
            setPadding(context.dp(12), context.dp(11), context.dp(12), context.dp(10))
        }

        val heroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, 0, 0, context.dp(8))
        }
        heroRow.addView(
            TextView(context).apply {
                text = "~${ShiftAllowanceHelper.formatEuros(earn.totalGrossEuros, en)}"
                setTextColor(posColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                setTypeface(typeface, Typeface.BOLD)
                includeFontPadding = false
                UiStyleHelper.applyTabularNums(this)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        heroRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    R.string.hof_earnings_avg_month,
                    ShiftAllowanceHelper.formatEuros(earn.averagePerActiveMonthEuros, en)
                )
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        card.addView(heroRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        fun addBreakdownRow(label: String, amount: Double) {
            if (amount <= 0.005) return
            val r = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
            )
            r.addView(
                TextView(context).apply {
                    text = "~${ShiftAllowanceHelper.formatEuros(amount, en)}"
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            card.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addBreakdownRow(DemoModeHelper.str(context, R.string.hof_earnings_row_base), earn.totalBasePayEuros)
        addBreakdownRow(DemoModeHelper.str(context, R.string.hof_earnings_row_allow), earn.totalAllowAndCompEuros)
        addBreakdownRow(DemoModeHelper.str(context, R.string.hof_earnings_row_overtime), earn.totalOvertimeCashEuros)
        addBreakdownRow(DemoModeHelper.str(context, R.string.hof_earnings_row_vacation), earn.totalVacationAndBonusEuros)

        if (earn.yearComparisons.isNotEmpty()) {
            card.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = context.dp(8)
                    bottomMargin = context.dp(7)
                }
            )
            card.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.hof_earnings_yoy_header)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                    setPadding(0, 0, 0, context.dp(5))
                }
            )
            earn.yearComparisons.forEachIndexed { idx, cmp ->
                val isPos = cmp.deltaEuros > 0.005
                val isNeg = cmp.deltaEuros < -0.005
                val sign = when {
                    isPos -> "+"
                    isNeg -> "−"
                    else -> "±"
                }
                val pctPart = cmp.deltaPercent?.let { p ->
                    val pSign = when {
                        p > 0.05 -> "+"
                        p < -0.05 -> "−"
                        else -> ""
                    }
                    " ($pSign${ShiftDomainUtils.formatDecimal(abs(p), en, 1)} %)"
                }.orEmpty()
                val valColor = when {
                    isPos -> posColor
                    isNeg -> negColor
                    else -> secondaryColor
                }
                val badgeBg = when {
                    isPos -> posBgHex
                    isNeg -> negBgHex
                    else -> surfaceBg
                }
                val badgeBd = when {
                    isPos -> posBdHex
                    isNeg -> negBdHex
                    else -> UiStyleHelper.borderHex(context)
                }

                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(4), 0, context.dp(4))
                }
                val leftCol = LinearLayout(context).apply { orientation = VERTICAL }
                leftCol.addView(
                    TextView(context).apply {
                        text = "${cmp.curYear} vs. ${cmp.prevYear}"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                leftCol.addView(
                    TextView(context).apply {
                        text = if (cmp.isFullYear) {
                            DemoModeHelper.str(context, R.string.hof_earnings_full_year_sub)
                        } else {
                            formatCommonMonthsSpan(context, cmp.commonMonths)
                        }
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    }
                )
                row.addView(leftCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) })
                row.addView(
                    TextView(context).apply {
                        text = "$sign${ShiftAllowanceHelper.formatEuros(abs(cmp.deltaEuros), en)}$pctPart"
                        setTextColor(valColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, badgeBg, 8f, badgeBd)
                        setPadding(context.dp(7), context.dp(3), context.dp(7), context.dp(3))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                card.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (idx < earn.yearComparisons.lastIndex) {
                    card.addView(
                        View(context).apply { setBackgroundColor(hairlineColor) },
                        LayoutParams(LayoutParams.MATCH_PARENT, 1)
                    )
                }
            }
        }

        val caveatText = if (hof.careerEuroInterpolatedYears.isNotEmpty()) {
            val yrsLbl = if (hof.careerEuroInterpolatedYears.size == 1) {
                hof.careerEuroInterpolatedYears.first().toString()
            } else {
                "${hof.careerEuroInterpolatedYears.first()}–${hof.careerEuroInterpolatedYears.last()}"
            }
            DemoModeHelper.str(context, R.string.hof_earnings_caveat_with_interp, yrsLbl)
        } else {
            DemoModeHelper.str(context, R.string.hof_earnings_caveat_exact)
        }
        card.addView(
            TextView(context).apply {
                text = caveatText
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.3f)
                setLineSpacing(0f, 1.18f)
                setPadding(0, context.dp(7), 0, 0)
            }
        )

        parent.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10)
            }
        )
    }

    private fun appendSalaryProgressionSection(
        context: Context,
        parent: LinearLayout,
        prog: SalaryProgressionSummary,
        en: Boolean,
        nextMilestone: ServiceMilestone? = null
    ) {
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
        val (negBgHex, negBdHex, negFgHex) = UiStyleHelper.negativeColors(context)
        val posColor = UiStyleHelper.parseColorCached(posFgHex)
        val negColor = UiStyleHelper.parseColorCached(negFgHex)

        val unitSuffix = DemoModeHelper.str(
            context,
            if (prog.isHourlyBasis) R.string.hof_salary_prog_unit_h else R.string.hof_salary_prog_unit_mo
        )

        fun formatSignedDelta(delta: Double, pct: Double?, includeUnit: Boolean): String {
            val sign = when {
                delta > 0.005 -> "+"
                delta < -0.005 -> "−"
                else -> ""
            }
            val amtStr = ShiftAllowanceHelper.formatEuros(abs(delta), en)
            val unitPart = if (includeUnit) unitSuffix else ""
            val pctPart = pct?.let { p ->
                val pSign = when {
                    p > 0.05 -> "+"
                    p < -0.05 -> "−"
                    else -> ""
                }
                val pStr = ShiftDomainUtils.formatDecimal(abs(p), en, 1)
                " ($pSign$pStr %)"
            }.orEmpty()
            return "$sign$amtStr$unitPart$pctPart"
        }

        val deltaIsPositive = prog.totalDeltaAmount > 0.005
        val deltaIsNegative = prog.totalDeltaAmount < -0.005
        val lineAccentHex = when {
            deltaIsPositive -> posFgHex
            deltaIsNegative -> negFgHex
            else -> accentHex
        }

        val hdrRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(2), 0, context.dp(6))
        }
        hdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_salary_prog_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val totalBadgeText = formatSignedDelta(prog.totalDeltaAmount, prog.totalDeltaPercent, includeUnit = true)
        val (pillBg, pillBd, pillFg) = when {
            deltaIsPositive -> Triple(posBgHex, posBdHex, posColor)
            deltaIsNegative -> Triple(negBgHex, negBdHex, negColor)
            else -> Triple(altBg, UiStyleHelper.borderHex(context), secondaryColor)
        }
        hdrRow.addView(
            TextView(context).apply {
                text = totalBadgeText
                setTextColor(pillFg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        parent.addView(hdrRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = lineAccentHex,
                strong = false
            )
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

        val firstStr = "${ShiftAllowanceHelper.formatEuros(prog.firstComparable, en)}$unitSuffix"
        val latestStr = "${ShiftAllowanceHelper.formatEuros(prog.latestComparable, en)}$unitSuffix"
        card.addView(
            TextView(context).apply {
                text = "$firstStr  →  $latestStr"
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val stepsSub = when {
            prog.raiseCount >= 2 -> DemoModeHelper.str(context, R.string.hof_salary_prog_steps_raises, prog.steps.size, prog.raiseCount)
            prog.raiseCount == 1 -> DemoModeHelper.str(context, R.string.hof_salary_prog_steps_one_raise, prog.steps.size)
            else -> DemoModeHelper.str(context, R.string.hof_salary_prog_steps_only, prog.steps.size)
        }
        val subParts = ArrayList<String>(3)
        subParts.add(stepsSub)
        prog.annualizedPercent?.takeIf { abs(it) >= 0.05 }?.let { ann ->
            val aSign = if (ann > 0.0) "+" else "−"
            val aStr = ShiftDomainUtils.formatDecimal(abs(ann), en, 1)
            subParts.add(DemoModeHelper.str(context, R.string.hof_salary_prog_annual_avg, "$aSign$aStr %"))
        }
        if (prog.isMixedMode) {
            subParts.add(DemoModeHelper.str(context, R.string.hof_salary_prog_mixed_note))
        }
        val subFull = subParts.joinToString(" • ")
        card.addView(
            TextView(context).apply {
                text = subFull
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, context.dp(2), 0, context.dp(6))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        // X-akselin tiiviit otsikot kaavioon
        val datedYears = prog.steps.mapNotNull { st ->
            st.entry.effectiveFrom.takeUnless { it == SALARY_EPOCH_DATE }?.year
        }
        val hasDuplicateYears = datedYears.size != datedYears.toSet().size
        val initialShortLbl = DemoModeHelper.str(context, R.string.hof_salary_prog_initial_short)
        val xLabels = Array(prog.steps.size) { idx ->
            val d = prog.steps[idx].entry.effectiveFrom
            when {
                d == SALARY_EPOCH_DATE -> initialShortLbl
                hasDuplicateYears -> "${d.monthValue}/${d.year % 100}"
                else -> d.year.toString()
            }
        }
        val chartValues = DoubleArray(prog.steps.size) { prog.steps[it].comparableValue }
        val chartView = SalaryProgressionChartView(
            context = context,
            values = chartValues,
            labels = xLabels,
            lineColor = UiStyleHelper.parseColorCached(lineAccentHex),
            nodeFillColor = UiStyleHelper.parseColorCached(altBg),
            gridColor = hairlineColor,
            labelColor = mutedColor,
            valueColor = secondaryColor,
            en = en,
            isHourlyBasis = prog.isHourlyBasis
        )
        card.addView(
            chartView,
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(106)).apply { bottomMargin = context.dp(6) }
        )

        card.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { bottomMargin = context.dp(6) }
        )

        prog.steps.forEachIndexed { idx, step ->
            val isLatest = idx == prog.steps.lastIndex
            val entry = step.entry
            val dateText = if (entry.effectiveFrom == SALARY_EPOCH_DATE) {
                DemoModeHelper.str(context, R.string.salary_history_initial_label)
            } else {
                entry.effectiveFrom.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            }
            val entryUnit = DemoModeHelper.str(
                context,
                if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                    R.string.hof_salary_prog_unit_h
                } else {
                    R.string.hof_salary_prog_unit_mo
                }
            )
            val valStr = "${ShiftAllowanceHelper.formatEuros(entry.value, en)}$entryUnit"

            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(4), 0, context.dp(4))
            }
            val dotHex = when {
                isLatest -> lineAccentHex
                step.deltaAmount != null && step.deltaAmount > 0.005 -> posFgHex
                step.deltaAmount != null && step.deltaAmount < -0.005 -> negFgHex
                else -> UiStyleHelper.textMutedHex(context)
            }
            row.addView(
                View(context).apply { background = UiStyleHelper.ovalBg(dotHex) },
                LayoutParams(context.dp(7), context.dp(7)).apply { marginEnd = context.dp(8) }
            )
            row.addView(
                TextView(context).apply {
                    text = dateText
                    setTextColor(if (isLatest) primaryColor else secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    setTypeface(typeface, if (isLatest) Typeface.BOLD else Typeface.NORMAL)
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
            )
            val rightCol = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.END
            }
            rightCol.addView(
                TextView(context).apply {
                    text = valStr
                    setTextColor(if (isLatest) primaryColor else secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.END
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val dAmt = step.deltaAmount
            if (dAmt != null && abs(dAmt) >= 0.005) {
                rightCol.addView(
                    TextView(context).apply {
                        text = formatSignedDelta(dAmt, step.deltaPercent, includeUnit = false)
                        setTextColor(if (dAmt > 0.0) posColor else negColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            row.addView(rightCol)
            card.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            if (idx < prog.steps.lastIndex) {
                card.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1)
                )
            }
        }

        if (nextMilestone != null) {
            val msText = ShiftAllowanceHelper.formatServiceMilestone(context, nextMilestone)
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            card.addView(
                TextView(context).apply {
                    text = msText
                    setTextColor(UiStyleHelper.parseColorCached(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                    background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                    setPadding(context.dp(9), context.dp(6), context.dp(9), context.dp(6))
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(8)
                }
            )
        }

        parent.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10)
            }
        )
    }

    private class SalaryProgressionChartView(
        context: Context,
        private val values: DoubleArray,
        private val labels: Array<String>,
        private val lineColor: Int,
        private val nodeFillColor: Int,
        private val gridColor: Int,
        private val labelColor: Int,
        private val valueColor: Int,
        private val en: Boolean,
        private val isHourlyBasis: Boolean
    ) : View(context) {

        private val d = resources.displayMetrics.density
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = gridColor
            style = Paint.Style.STROKE
            strokeWidth = 1f * d
            pathEffect = DashPathEffect(floatArrayOf(4f * d, 4f * d), 0f)
        }
        private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * d
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dotOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.FILL
        }
        private val dotInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = nodeFillColor
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor
            textSize = 10f * resources.displayMetrics.scaledDensity.coerceAtMost(d * 1.2f)
            textAlign = Paint.Align.CENTER
        }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = valueColor
            textSize = 10f * resources.displayMetrics.scaledDensity.coerceAtMost(d * 1.2f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val linePath = Path()
        private val areaPath = Path()
        private val xs = FloatArray(values.size)
        private val ys = FloatArray(values.size)
        private var cachedPlotW = -1f
        private var cachedPlotH = -1f

        private fun rebuildGeometryIfNeeded(w: Int, h: Int) {
            val n = values.size
            if (n < 2 || w <= 0 || h <= 0) return
            val padL = 18f * d
            val padR = 18f * d
            val padT = 18f * d
            val padB = 22f * d
            val plotW = (w - padL - padR).coerceAtLeast(1f)
            val plotH = (h - padT - padB).coerceAtLeast(1f)
            if (plotW == cachedPlotW && plotH == cachedPlotH) return
            cachedPlotW = plotW
            cachedPlotH = plotH

            val minVal = values.minOrNull() ?: 0.0
            val maxVal = values.maxOrNull() ?: 0.0
            val rawSpan = maxVal - minVal
            val yMin = if (rawSpan > 0.01) minVal - rawSpan * 0.18 else minVal * 0.9
            val yMax = if (rawSpan > 0.01) maxVal + rawSpan * 0.18 else maxVal * 1.1
            val ySpan = (yMax - yMin).coerceAtLeast(1.0)

            for (i in 0 until n) {
                xs[i] = padL + (i.toFloat() / (n - 1).toFloat()) * plotW
                val norm = ((values[i] - yMin) / ySpan).toFloat().coerceIn(0f, 1f)
                ys[i] = padT + plotH * (1f - norm)
            }

            linePath.reset()
            areaPath.reset()
            linePath.moveTo(xs[0], ys[0])
            areaPath.moveTo(xs[0], padT + plotH)
            areaPath.lineTo(xs[0], ys[0])
            for (i in 1 until n) {
                linePath.lineTo(xs[i], ys[i])
                areaPath.lineTo(xs[i], ys[i])
            }
            areaPath.lineTo(xs[n - 1], padT + plotH)
            areaPath.close()

            areaPaint.shader = LinearGradient(
                0f,
                padT,
                0f,
                padT + plotH,
                ColorUtils.setAlphaComponent(lineColor, 72),
                ColorUtils.setAlphaComponent(lineColor, 4),
                Shader.TileMode.CLAMP
            )
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildGeometryIfNeeded(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val n = values.size
            if (n < 2 || width <= 0 || height <= 0) return
            rebuildGeometryIfNeeded(width, height)

            val padL = 18f * d
            val padR = 18f * d
            val padT = 18f * d
            val padB = 22f * d
            val plotH = (height - padT - padB).coerceAtLeast(1f)

            // Vaakaviivat (ylä, keski, ala)
            canvas.drawLine(padL, padT, width - padR, padT, gridPaint)
            canvas.drawLine(padL, padT + plotH * 0.5f, width - padR, padT + plotH * 0.5f, gridPaint)
            canvas.drawLine(padL, padT + plotH, width - padR, padT + plotH, gridPaint)
            canvas.drawPath(areaPath, areaPaint)
            canvas.drawPath(linePath, linePaint)

            val outerR = 4.3f * d
            val innerR = 2.1f * d
            for (i in 0 until n) {
                val rOut = if (i == n - 1) outerR * 1.15f else outerR
                val rIn = if (i == n - 1) innerR * 1.05f else innerR
                canvas.drawCircle(xs[i], ys[i], rOut, dotOuterPaint)
                canvas.drawCircle(xs[i], ys[i], rIn, dotInnerPaint)
            }

            // Alku- ja loppupisteen arvot selkeästi
            val dec = if (isHourlyBasis) 2 else 0
            val firstLbl = "${ShiftDomainUtils.formatDecimal(values[0], en, dec)} €"
            val lastLbl = "${ShiftDomainUtils.formatDecimal(values[n - 1], en, dec)} €"
            val minValY = 11f * d
            val maxValY = (padT + plotH - 4f * d).coerceAtLeast(minValY)
            valPaint.textAlign = Paint.Align.LEFT
            val firstY = (ys[0] - 8f * d).coerceIn(minValY, maxValY)
            canvas.drawText(firstLbl, padL, firstY, valPaint)
            valPaint.textAlign = Paint.Align.RIGHT
            val lastY = (ys[n - 1] - 8f * d).coerceIn(minValY, maxValY)
            canvas.drawText(lastLbl, width - padR, lastY, valPaint)

            // X-akselin tekstit törmäyssuojalla
            val labelY = height - 4f * d
            var lastDrawnRight = Float.NEGATIVE_INFINITY
            val minGapPx = 6f * d
            for (i in 0 until n) {
                val lbl = labels.getOrNull(i).orEmpty()
                if (lbl.isEmpty()) continue
                val tw = labelPaint.measureText(lbl)
                val minCx = tw / 2f + 2f * d
                val maxCx = (width - tw / 2f - 2f * d).coerceAtLeast(minCx)
                val cx = xs[i].coerceIn(minCx, maxCx)
                val left = cx - tw / 2f
                val isLast = i == n - 1
                if (isLast) {
                    if (left >= lastDrawnRight + minGapPx || n == 2) {
                        canvas.drawText(lbl, cx, labelY, labelPaint)
                    }
                } else {
                    val lastTw = labelPaint.measureText(labels.lastOrNull().orEmpty())
                    val minLastCx = lastTw / 2f + 2f * d
                    val maxLastCx = (width - lastTw / 2f - 2f * d).coerceAtLeast(minLastCx)
                    val lastLeft = (xs[n - 1].coerceIn(minLastCx, maxLastCx)) - lastTw / 2f
                    if (left >= lastDrawnRight + minGapPx && (cx + tw / 2f + minGapPx) <= lastLeft) {
                        canvas.drawText(lbl, cx, labelY, labelPaint)
                        lastDrawnRight = cx + tw / 2f
                    }
                }
            }
        }
    }

    // =========================================================================
    // 2. JAETTAVA "VUOSI KUVANA" -PNG-KORTTI (EI PALKKA- TAI YKSIKKÖTIETOJA)
    // =========================================================================

    fun shareYearCardAsPng(context: Context, report: YearlyReportHelper.YearlyReportData) {
        if (!isSharingYearCard.compareAndSet(false, true)) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.ui_1892d971), Toast.LENGTH_SHORT).show()
            return
        }
        val appCtx = context.applicationContext

        AppCoroutines.launchIo {
            val outFile = try {
                val bmp = renderYearCardBitmap(appCtx, report)
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val prefix = DemoModeHelper.str(appCtx, R.string.yearly_share_card_file_prefix)
                val f = File(outDir, "${prefix}_${report.year}.png")
                try {
                    FileOutputStream(f).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bmp.recycle()
                }
                f
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(hostAct ?: appCtx, DemoModeHelper.str(context, R.string.ui_760751d4), Toast.LENGTH_SHORT).show()
                        return@withContext
                    }
                    val subject = DemoModeHelper.str(context, R.string.yearly_share_card_subject, report.year)
                    ShiftDomainUtils.shareFileViaProvider(
                        context = hostAct ?: appCtx,
                        file = outFile,
                        mimeType = "image/png",
                        subject = subject,
                        chooserTitle = subject
                    )
                } finally {
                    isSharingYearCard.set(false)
                }
            }
        }
    }

    private fun renderYearCardBitmap(context: Context, report: YearlyReportHelper.YearlyReportData): Bitmap {
        val en = DemoModeHelper.isEnglish(context)
        val w = 1080
        val h = 1520
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgTop = UiStyleHelper.parseColorCached(UiStyleHelper.heroStartHex(context))
        val bgBot = UiStyleHelper.parseColorCached(UiStyleHelper.bgHex(context))
        val cardCol = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        val cardAltCol = UiStyleHelper.parseColorCached(UiStyleHelper.cardAltHex(context))
        val borderCol = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
        val accentHex = UiStyleHelper.accentHex(context)
        val accentCol = UiStyleHelper.parseColorCached(accentHex)
        val strongCol = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val primaryCol = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryCol = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedCol = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineCol = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        val prefs = context.numeronPrefs()
        val (morningCol, eveningCol, nightCol) = UiStyleHelper.shiftCategoryColors(prefs)
        val vacCol = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
        val sickCol = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
        val otherAbsCol = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = borderCol
        }

        // 1. Taustagradientti
        fillPaint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), bgTop, bgBot, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
        fillPaint.shader = null

        val pad = 54f
        val contentW = w - pad * 2f
        var y = 60f

        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentCol
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.09f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strongCol
            textSize = 84f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryCol
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedCol
            textSize = 22f
            fontFeatureSettings = "tnum"
        }

        // Yläotsikko + Vuoden profiilipilleri
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_card_kicker).uppercase(DemoModeHelper.appLocale(context)), pad, y + 22f, kickerPaint)
        canvas.drawText(report.year.toString(), pad, y + 106f, titlePaint)

        val funStats = report.funStats
        if (funStats != null && funStats.profileState == YearlyFunStatsHelper.ProfileReadiness.READY) {
            val profRes = YearlyFunStatsHelper.profileTitleRes(funStats.profileKind)
            val profTitle = DemoModeHelper.str(context, profRes)
            val badgeW = (subPaint.measureText(profTitle) + 72f).coerceAtMost(contentW * 0.56f)
            val badgeRect = RectF(w - pad - badgeW, y + 26f, w - pad, y + 104f)
            fillPaint.color = cardCol
            canvas.drawRoundRect(badgeRect, 24f, 24f, fillPaint)
            strokePaint.color = accentCol
            strokePaint.strokeWidth = 3f
            canvas.drawRoundRect(badgeRect, 24f, 24f, strokePaint)
            strokePaint.color = borderCol
            strokePaint.strokeWidth = 2f

            val pTxtPaint = Paint(subPaint).apply {
                textAlign = Paint.Align.CENTER
                color = primaryCol
                textSize = 26f
            }
            canvas.drawText(profTitle, badgeRect.centerX(), badgeRect.centerY() + 10f, pTxtPaint)
        }
        y += 140f

        // 2. 4 KPI-korttia (2x2)
        val hoursStr = ShiftDomainUtils.formatHoursDecimal(report.totalMinutes, en)
        val streakVal = funStats?.longestWorkStreakDays ?: 0
        val holVal = funStats?.holidaysWorkedCount ?: 0
        val kpis = listOf(
            DemoModeHelper.str(context, R.string.yearly_stat_worked_days) to "${report.workedDays}",
            DemoModeHelper.str(context, R.string.yearly_share_kpi_hours) to "$hoursStr h",
            DemoModeHelper.str(context, R.string.yearly_share_kpi_shifts) to "${report.totalShifts}",
            if (streakVal >= 2) {
                DemoModeHelper.str(context, R.string.yearly_fun_longest_work_streak) to DemoModeHelper.str(context, R.string.yearly_share_kpi_days, streakVal)
            } else {
                DemoModeHelper.str(context, R.string.yearly_fun_holidays_worked) to "$holVal"
            }
        )
        val kpiGap = 20f
        val kpiW = (contentW - kpiGap) / 2f
        val kpiH = 112f
        val kpiValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strongCol
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        for (i in 0 until 4) {
            val col = i % 2
            val row = i / 2
            val left = pad + col * (kpiW + kpiGap)
            val top = y + row * (kpiH + kpiGap)
            val rect = RectF(left, top, left + kpiW, top + kpiH)
            fillPaint.color = cardCol
            canvas.drawRoundRect(rect, 22f, 22f, fillPaint)
            canvas.drawRoundRect(rect, 22f, 22f, strokePaint)
            canvas.drawText(kpis[i].first, left + 26f, top + 40f, smallPaint)
            canvas.drawText(kpis[i].second, left + 26f, top + 90f, kpiValPaint)
        }
        y += kpiH * 2f + kpiGap + 24f

        // 3. Vuorojakaumarengas + 24h vuorokello rinnakkain
        val dualCardH = 310f
        val dualRect = RectF(pad, y, w - pad, y + dualCardH)
        fillPaint.color = cardCol
        canvas.drawRoundRect(dualRect, 26f, 26f, fillPaint)
        canvas.drawRoundRect(dualRect, 26f, 26f, strokePaint)

        val donutCx = pad + 122f
        val donutCy = y + dualCardH / 2f + 12f
        val donutR = 82f
        val donutRect = RectF(donutCx - donutR, donutCy - donutR, donutCx + donutR, donutCy + donutR)
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 26f
        }
        val totSh = report.totalShifts.coerceAtLeast(1).toFloat()
        var startAng = -90f
        val slices = listOf(
            Triple(morningCol, report.morningCount, R.string.yearly_type_morning),
            Triple(eveningCol, report.eveningCount, R.string.yearly_type_evening),
            Triple(nightCol, report.nightCount, R.string.yearly_type_night)
        )
        for ((sCol, cnt, _) in slices) {
            if (cnt <= 0) continue
            val sweep = (cnt / totSh) * 360f
            arcPaint.color = sCol
            canvas.drawArc(donutRect, startAng, sweep, false, arcPaint)
            startAng += sweep
        }
        val centerNumPaint = Paint(kpiValPaint).apply { textAlign = Paint.Align.CENTER; textSize = 36f }
        canvas.drawText("${report.totalShifts}", donutCx, donutCy + 12f, centerNumPaint)
        canvas.drawText(DemoModeHelper.str(context, R.string.yearly_share_split_title).uppercase(DemoModeHelper.appLocale(context)), pad + 28f, y + 38f, kickerPaint)

        val boldLabelPaint = Paint(subPaint).apply { color = primaryCol; textSize = 23f }
        var legY = y + 96f
        for ((sCol, cnt, lblRes) in slices) {
            val pct = ((cnt / totSh) * 100f).roundToInt()
            fillPaint.color = sCol
            canvas.drawCircle(pad + 244f, legY - 7f, 9f, fillPaint)
            canvas.drawText("${DemoModeHelper.str(context, lblRes)} $pct %", pad + 266f, legY, boldLabelPaint)
            legY += 48f
        }

        val insights = report.insights
        if (insights != null && insights.hourlyMinutes.any { it > 0 }) {
            val clockCx = w - pad - 160f
            val clockCy = y + dualCardH / 2f + 14f
            val clockOuterR = 104f
            val clockInnerR = 44f
            val maxHr = insights.hourlyMinutes.maxOrNull()?.coerceAtLeast(1) ?: 1
            val cRect = RectF()
            canvas.drawText(
                DemoModeHelper.str(context, R.string.yearly_clock_header).uppercase(DemoModeHelper.appLocale(context)),
                w - pad - 310f,
                y + 38f,
                kickerPaint
            )
            val cGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = hairlineCol }
            canvas.drawCircle(clockCx, clockCy, clockOuterR, cGrid)
            for (hr in 0 until 24) {
                val m = insights.hourlyMinutes[hr]
                if (m <= 0) continue
                val ratio = (m.toFloat() / maxHr.toFloat()).coerceIn(0.12f, 1f)
                val wr = clockInnerR + (clockOuterR - clockInnerR) * ratio
                val baseC = when (hr) {
                    in 6..13 -> morningCol
                    in 14..21 -> eveningCol
                    else -> nightCol
                }
                fillPaint.color = ColorUtils.setAlphaComponent(baseC, (100 + ratio * 145).toInt().coerceIn(100, 245))
                cRect.set(clockCx - wr, clockCy - wr, clockCx + wr, clockCy + wr)
                canvas.drawArc(cRect, -90f + hr * 15f + 1.2f, 12.6f, true, fillPaint)
            }
            fillPaint.color = cardCol
            canvas.drawCircle(clockCx, clockCy, clockInnerR, fillPaint)
            canvas.drawCircle(clockCx, clockCy, clockInnerR, cGrid)

            val dialLbl = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 18f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            for ((hr, txt) in listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18")) {
                val rad = Math.toRadians(-90.0 + hr * 15.0)
                canvas.drawText(txt, clockCx + (cos(rad) * (clockOuterR + 18f)).toFloat(), clockCy + (sin(rad) * (clockOuterR + 18f)).toFloat() + 6f, dialLbl)
            }
            val peakH = insights.hourlyMinutes.indices.maxByOrNull { insights.hourlyMinutes[it] } ?: 0
            val peakPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; color = primaryCol; textSize = 20f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            canvas.drawText(String.format(Locale.US, "%02d–%02d", peakH, (peakH + 1) % 24), clockCx, clockCy + 7f, peakPaint)
        }
        y += dualCardH + 24f

        // 4. 52 viikon vuoden värikartta
        if (insights != null) {
            val mapCardH = 212f
            val mapRect = RectF(pad, y, w - pad, y + mapCardH)
            fillPaint.color = cardCol
            canvas.drawRoundRect(mapRect, 26f, 26f, fillPaint)
            canvas.drawRoundRect(mapRect, 26f, 26f, strokePaint)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_colormap_header).uppercase(DemoModeHelper.appLocale(context)), pad + 28f, y + 38f, kickerPaint)

            val jan1Off = LocalDate.of(report.year, 1, 1).dayOfWeek.value - 1
            val cols = ((jan1Off + insights.dayCodes.size - 1) / 7) + 1
            val gridPadX = pad + 28f
            val gridW = contentW - 56f
            val step = min(gridW / cols.toFloat(), 19.5f)
            val tile = (step - 3.2f).coerceAtLeast(6f)
            val startX = gridPadX + (gridW - cols * step) / 2f
            val startY = y + 58f
            val tRect = RectF()
            for (dIdx in insights.dayCodes.indices) {
                val slot = jan1Off + dIdx
                val c = slot / 7
                val r = slot % 7
                tRect.set(startX + c * step, startY + r * step, startX + c * step + tile, startY + r * step + tile)
                fillPaint.color = when (insights.dayCodes[dIdx]) {
                    YearlyInsightsHelper.DAY_CODE_MORNING -> morningCol
                    YearlyInsightsHelper.DAY_CODE_EVENING -> eveningCol
                    YearlyInsightsHelper.DAY_CODE_NIGHT -> nightCol
                    YearlyInsightsHelper.DAY_CODE_VACATION -> vacCol
                    YearlyInsightsHelper.DAY_CODE_SICK -> sickCol
                    YearlyInsightsHelper.DAY_CODE_OTHER_ABS -> otherAbsCol
                    else -> hairlineCol
                }
                canvas.drawRoundRect(tRect, 3.5f, 3.5f, fillPaint)
            }
            y += mapCardH + 24f
        }

        // 5. Alakortti: Vuoden mitalit + Suomen työmatkakartta (ei toimipistenimiä)
        val commuteKm = report.extras?.commuteTotalKm ?: 0.0
        val medals = report.holidayMedals
        val botCardH = (h - y - 82f).coerceAtLeast(240f)
        val botRect = RectF(pad, y, w - pad, y + botCardH)
        fillPaint.color = cardCol
        canvas.drawRoundRect(botRect, 26f, 26f, fillPaint)
        canvas.drawRoundRect(botRect, 26f, 26f, strokePaint)

        val leftHalfW = if (commuteKm >= 1.0) contentW * 0.56f else contentW - 56f
        canvas.drawText(
            DemoModeHelper.str(context, R.string.yearly_medals_kicker).uppercase(DemoModeHelper.appLocale(context)),
            pad + 28f,
            y + 42f,
            kickerPaint
        )
        if (medals.isNotEmpty()) {
            val maxCols = 4
            val medalR = 23f
            val colStep = ((leftHalfW - 40f) / maxCols).coerceAtMost(84f)
            val rowStep = 56f
            val badgeNumPaint = Paint(subPaint).apply {
                textAlign = Paint.Align.CENTER
                color = cardCol
                textSize = 18f
            }
            val medalRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val showMedals = medals.take(8)
            showMedals.forEachIndexed { idx, m ->
                val rc = idx % maxCols
                val rr = idx / maxCols
                val mcx = pad + 28f + medalR + rc * colStep
                val mcy = y + 66f + medalR + rr * rowStep
                val metalC = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, m.tier.level))
                fillPaint.color = metalC
                canvas.drawCircle(mcx, mcy, medalR, fillPaint)
                medalRingPaint.color = ColorUtils.setAlphaComponent(cardCol, 180)
                canvas.drawCircle(mcx, mcy, medalR * 0.78f, medalRingPaint)
                val bTxt = HolidayMedalHelper.compactMedalBadgeText(m)
                badgeNumPaint.textSize = if (bTxt.length >= 4) 13.5f else 17f
                canvas.drawText(bTxt, mcx, mcy + 6f, badgeNumPaint)
            }
            val namesY = y + 186f
            val medalListPaint = Paint(smallPaint).apply { color = secondaryCol; textSize = 22f }
            val topTitles = medals.take(4).joinToString(" • ") { HolidayMedalHelper.medalTitle(context, it) }
            canvas.drawText(
                DemoModeHelper.str(context, R.string.yearly_medals_count_pill, medals.size),
                pad + 28f,
                namesY,
                Paint(subPaint).apply { color = primaryCol; textSize = 25f }
            )
            val clipped = if (medalListPaint.measureText(topTitles) > leftHalfW - 24f) {
                val cnt = medalListPaint.breakText(topTitles, true, leftHalfW - 44f, null).coerceAtLeast(1)
                topTitles.substring(0, cnt) + "…"
            } else {
                topTitles
            }
            canvas.drawText(clipped, pad + 28f, namesY + 34f, medalListPaint)
        } else {
            val emptyTxt = DemoModeHelper.str(context, R.string.yearly_share_holidays_summary, holVal)
            canvas.drawText(emptyTxt, pad + 28f, y + 100f, Paint(subPaint).apply { color = secondaryCol; textSize = 26f })
        }

        if (commuteKm >= 1.0) {
            val route = YearlyFunStatsHelper.pickCommuteRoute(context, commuteKm, report.units.map { it.unitName })
            val mapBoxLeft = w - pad - 380f
            val boxMaxW = 164f
            val boxMaxH = 210f
            val mapAspect = YearlyFunStatsHelper.mapAspectForScope(route.scope)
            val mapW: Float
            val mapH: Float
            if (boxMaxW / boxMaxH > mapAspect) {
                mapH = boxMaxH
                mapW = boxMaxH * mapAspect
            } else {
                mapW = boxMaxW
                mapH = boxMaxW / mapAspect
            }
            val mapX = mapBoxLeft + (boxMaxW - mapW) / 2f
            val mapY = y + (botCardH - mapH) / 2f

            fillPaint.color = cardAltCol
            strokePaint.color = borderCol
            for (poly in YearlyFunStatsHelper.mapPolygonsForScope(route.scope)) {
                val pPath = Path()
                for (i in poly.indices step 2) {
                    val px = mapX + poly[i] * mapW
                    val py = mapY + poly[i + 1] * mapH
                    if (i == 0) pPath.moveTo(px, py) else pPath.lineTo(px, py)
                }
                pPath.close()
                canvas.drawPath(pPath, fillPaint)
                canvas.drawPath(pPath, strokePaint)
            }

            val hx = mapX + route.originNx * mapW
            val hy = mapY + route.originNy * mapH
            val tx = mapX + route.targetNx * mapW
            val ty = mapY + route.targetNy * mapH
            val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4f
                color = accentCol
                pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
            }
            val arcPath = Path().apply {
                moveTo(hx, hy)
                val midX = (hx + tx) / 2f
                val midY = (hy + ty) / 2f
                if (route.scope == YearlyFunStatsHelper.CommuteMapScope.WORLD) {
                    quadTo(midX, midY - 24f, tx, ty)
                } else {
                    val dir = if (tx >= hx) -1f else 1f
                    quadTo(midX + dir * 18f, midY, tx, ty)
                }
            }
            canvas.drawPath(arcPath, routePaint)
            fillPaint.color = accentCol
            canvas.drawCircle(hx, hy, 6f, fillPaint)
            canvas.drawCircle(tx, ty, 7f, fillPaint)

            val txtX = mapBoxLeft + boxMaxW + 16f
            val kmStr = ShiftDomainUtils.formatDecimal(commuteKm, en, 0)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_cmp_commute).uppercase(DemoModeHelper.appLocale(context)), txtX, y + 92f, kickerPaint)
            canvas.drawText("$kmStr km", txtX, y + 142f, Paint(kpiValPaint).apply { textSize = 36f })
            val originDisp = route.origin.displayName(en)
            val originShort = if (originDisp == "Helsinki" && !en) "Hki" else originDisp
            val routeTxt = DemoModeHelper.str(context, R.string.yearly_share_route_short, originShort, route.target.displayName(en))
            val rPaint = Paint(smallPaint).apply { color = secondaryCol; textSize = 21f }
            val maxRouteW = (w - pad - 16f - txtX).coerceAtLeast(100f)
            val clippedRoute = if (rPaint.measureText(routeTxt) > maxRouteW) {
                val cCnt = rPaint.breakText(routeTxt, true, maxRouteW - 14f, null).coerceAtLeast(1)
                routeTxt.substring(0, cCnt) + "…"
            } else {
                routeTxt
            }
            canvas.drawText(clippedRoute, txtX, y + 178f, rPaint)
        }

        val footerPaint = Paint(smallPaint).apply { textAlign = Paint.Align.CENTER; textSize = 21f }
        canvas.drawText(DemoModeHelper.str(context, R.string.app_name), w / 2f, h - 30f, footerPaint)

        return bmp
    }
}
