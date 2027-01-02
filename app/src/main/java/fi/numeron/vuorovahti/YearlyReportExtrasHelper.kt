package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
        val effectiveHourlyRate: Double? = null,
        val vacationEstimate: VacationPayEstimate? = null,
        val overtime50Minutes: Int = 0,
        val overtime100Minutes: Int = 0,
        val overtimePremiumEuros: Double? = null,
        val overtimeCashEuros: Double? = null,
        val overtimePeriodCount: Int = 0,
        val deductionEstimate: YearlyDeductionEstimate? = null,
        val effectiveDeductionPercent: Double? = null
    ) {
        val overtimeTotalMinutes: Int get() = overtime50Minutes + overtime100Minutes
    }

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
        val weekdayMinutes: IntArray = IntArray(7),
        val monthlyActiveFlags: BooleanArray = BooleanArray(12),
        val monthlyBasePayEuros: DoubleArray = DoubleArray(12),
        val monthlyAllowAndCompEuros: DoubleArray = DoubleArray(12)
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
        prevReport: YearlyReportHelper.YearlyReportData?,
        includeVacationEstimate: Boolean = true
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
            val bundledShifts = ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)
            monthlyShifts[mIdx] += bundledShifts.size
            for (bundled in bundledShifts) {
                for (part in bundled.parts) {
                    val shMins = ShiftDomainUtils.shiftDurationMinutes(date, part)
                    monthlyMinutes[mIdx] += shMins
                    weekdayMinutes[dowIdx] += shMins
                }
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
        var curYearMonthlyCount = 0
        var curYearMonthlyBasePaySum = 0.0
        var curYearMonthlyAllowSum = 0.0
        var curYearWorkFactorSum = 0.0
        var curYearHourlyBasePaySum = 0.0
        var dedMonthlyBasePaySum = 0.0
        var dedHourlyBasePaySum = 0.0
        var dedAllowEurSum = 0.0
        var dedActiveMonths = 0
        val todayDate = LocalDate.now()
        val curYearMonthAllowEur = DoubleArray(12)
        val curYearMonthBasePayEur = DoubleArray(12)
        val curYearMonthHasData = BooleanArray(12)
        val salaryActive = ShiftAllowanceHelper.isSalaryEstimatesActive(context)
        for ((d, day) in allDays) {
            if (d.year == year && (day.shifts.isNotEmpty() || day.absences.isNotEmpty())) {
                curYearMonthHasData[(d.monthValue - 1).coerceIn(0, 11)] = true
            }
        }

        for (month in 1..12) {
            val ym = YearMonth.of(year, month)
            val mStart = ym.atDay(1)
            val mEnd = ym.atEndOfMonth()
            val summary = ShiftAllowanceHelper.computeRangeAllowances(context, mStart, mEnd, allDays)
            val proratedMonthlyVal = ShiftAllowanceHelper.resolveProratedMonthlySalaryValue(context, ym)
            var monthAllowEur = 0.0
            if (summary.shiftCount > 0) {
                evMin += summary.eveningMinutes
                niMin += summary.nightMinutes
                saMin += summary.saturdayMinutes
                suMin += summary.sundayMinutes

                val est = if (salaryActive) {
                    ShiftAllowanceHelper.computeRangeEuroEstimate(
                        context = context,
                        startDate = mStart,
                        endDate = mEnd,
                        dayMap = allDays,
                        precomputedSummary = summary
                    )
                } else {
                    null
                }
                if (est != null) {
                    hasAnyEuro = true
                    evEurSum += est.eveningEuros
                    niEurSum += est.nightEuros
                    saEurSum += est.saturdayEuros
                    suEurSum += est.sundayEuros
                    monthAllowEur = est.totalAllowanceEuros
                    if (!(year == todayDate.year && month > todayDate.monthValue)) {
                        dedAllowEurSum += monthAllowEur
                    }
                    if (est.appliedEntry?.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                        curYearHourlyBasePaySum += est.basePayEuros
                        curYearMonthBasePayEur[month - 1] += est.basePayEuros
                        if (!(year == todayDate.year && month > todayDate.monthValue)) {
                            dedHourlyBasePaySum += est.basePayEuros
                        }
                    }
                    if (summary.totalMinutes > 0 && est.hourlyRate > 0.0) {
                        weightedBaseRateSum += est.hourlyRate * summary.totalMinutes
                        weightedBaseMinutes += summary.totalMinutes
                    }
                }
            }
            curYearMonthAllowEur[month - 1] = monthAllowEur
            if (curYearMonthHasData[month - 1] &&
                proratedMonthlyVal != null &&
                proratedMonthlyVal > 0.0
            ) {
                val monthWorkFactor = ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(context, ym)
                val monthBase = proratedMonthlyVal * monthWorkFactor
                curYearMonthBasePayEur[month - 1] += monthBase
                curYearMonthlyCount++
                curYearMonthlyBasePaySum += monthBase
                curYearMonthlyAllowSum += monthAllowEur
                curYearWorkFactorSum += monthWorkFactor
                if (!(year == todayDate.year && month > todayDate.monthValue)) {
                    dedMonthlyBasePaySum += monthBase
                }
            }
            if (curYearMonthHasData[month - 1] && !(year == todayDate.year && month > todayDate.monthValue)) {
                dedActiveMonths++
            }
        }

        val vacationEstimate = if (includeVacationEstimate && salaryActive) {
            computeYearlyVacationEstimate(
                context = context,
                year = year,
                allDays = allDays,
                curYearMonthHasData = curYearMonthHasData,
                curYearMonthAllowEur = curYearMonthAllowEur,
                curYearMonthlyCount = curYearMonthlyCount,
                curYearMonthlyBasePaySum = curYearMonthlyBasePaySum,
                curYearMonthlyAllowSum = curYearMonthlyAllowSum,
                curYearWorkFactorSum = curYearWorkFactorSum
            )
        } else {
            null
        }
        val yearlyOvertime = if (includeVacationEstimate && salaryActive) {
            computeYearlyOvertimeTotals(
                context = context,
                year = year,
                allDays = allDays,
                curYearMonthHasData = curYearMonthHasData
            )
        } else {
            YearlyOvertimeTotals(0, 0, null, null, 0)
        }

        val totalAllowMin = evMin + niMin + saMin + suMin
        val totalAllowEur = if (hasAnyEuro) evEurSum + niEurSum + saEurSum + suEurSum else null

        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31)
        val comps = DayNotesManager.getCompensationsInRange(context, yearStart, yearEnd)
        val compTotal = comps.values.sumOf { it.amountEuros }
        val monthlyAllowAndComp = curYearMonthAllowEur.copyOf()
        for ((cDate, cItem) in comps) {
            if (cDate.year == year) {
                monthlyAllowAndComp[(cDate.monthValue - 1).coerceIn(0, 11)] += cItem.amountEuros
            }
        }

        val combinedEur = when {
            totalAllowEur != null -> totalAllowEur + compTotal
            compTotal > 0.0 -> compTotal
            else -> null
        }

        val useYtdDedCutoff = year == todayDate.year && dedActiveMonths > 0
        val hasFutureMonthsInYear = useYtdDedCutoff &&
            (todayDate.monthValue + 1..12).any { curYearMonthHasData[it - 1] }
        val annualBasePay = if (useYtdDedCutoff) {
            dedMonthlyBasePaySum + dedHourlyBasePaySum
        } else {
            curYearMonthlyBasePaySum + curYearHourlyBasePaySum
        }
        val dedCompTotal = if (useYtdDedCutoff) {
            comps.filterKeys { it.monthValue <= todayDate.monthValue }.values.sumOf { it.amountEuros }
        } else {
            compTotal
        }
        val dedOvertimeCash = if (hasFutureMonthsInYear && includeVacationEstimate && salaryActive) {
            computeYearlyOvertimeTotals(
                context = context,
                year = year,
                allDays = allDays,
                curYearMonthHasData = curYearMonthHasData,
                maxPeriodEnd = YearMonth.of(year, todayDate.monthValue).atEndOfMonth()
            ).cashEuros ?: 0.0
        } else {
            yearlyOvertime.cashEuros ?: 0.0
        }
        val bonusMonthForDed = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        val dedHolidayBonus = if (useYtdDedCutoff && todayDate.monthValue < bonusMonthForDed) {
            0.0
        } else {
            vacationEstimate?.holidayBonusEuros ?: 0.0
        }
        val dedVacInc = if (hasFutureMonthsInYear && (vacationEstimate?.vacationCalendarDays ?: 0) > 0) {
            val allVacCnt = vacationEstimate?.vacationCalendarDays ?: 0
            val upToMonthEnd = YearMonth.of(year, todayDate.monthValue).atEndOfMonth()
            val soFarVacCnt = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(yearStart, upToMonthEnd, allDays).size
            (vacationEstimate?.vacationIncrementEuros ?: 0.0) * (soFarVacCnt.toDouble() / allVacCnt.toDouble())
        } else {
            vacationEstimate?.vacationIncrementEuros ?: 0.0
        }
        val dedExtrasBase = if (useYtdDedCutoff) (dedAllowEurSum + dedCompTotal) else (combinedEur ?: 0.0)
        val annualExtrasAndVac = dedExtrasBase + dedOvertimeCash + dedVacInc + dedHolidayBonus
        val effectiveDedMonths = if (useYtdDedCutoff) dedActiveMonths else curYearMonthHasData.count { it }
        val yearTaxCoverage = if (salaryActive) {
            ShiftAllowanceHelper.resolveYearlyTaxCoverage(context, year, todayDate)
        } else {
            null
        }
        val yearEffectiveTaxPct = if (yearTaxCoverage != null && yearTaxCoverage.isSufficientForNet) {
            yearTaxCoverage.weightedAverageTaxPercent
        } else {
            null
        }
        val yearEffectiveDedPct = if (salaryActive && yearEffectiveTaxPct != null) {
            ShiftAllowanceHelper.resolveYearlyEffectiveDeductionPercent(context, year, todayDate)
        } else {
            null
        }
        val yearlyBenefits = if (salaryActive) {
            ShiftAllowanceHelper.computeYearlyBenefitsImpactPure(
                benefits = ShiftAllowanceHelper.getFringeBenefits(context),
                year = year,
                activeMonthFlags = curYearMonthHasData,
                maxMonthInclusive = if (useYtdDedCutoff) todayDate.monthValue else 12
            )
        } else {
            BenefitsImpactSummary()
        }
        val deductionEstimate = if (salaryActive && yearEffectiveTaxPct != null && (annualBasePay + annualExtrasAndVac) > 0.0) {
            ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
                basePayEuros = annualBasePay,
                extrasAndVacationEuros = annualExtrasAndVac,
                taxPercent = yearEffectiveTaxPct,
                includeStatutory = ShiftAllowanceHelper.isIncludeStatutoryDeductions(context),
                statutoryPercent = ShiftAllowanceHelper.getStatutoryDeductionsPercent(context),
                unionMode = ShiftAllowanceHelper.getUnionFeeMode(context),
                unionRateOrFixed = ShiftAllowanceHelper.getUnionFeeRawValue(context),
                activeMonthsCount = effectiveDedMonths,
                coveredMonths = effectiveDedMonths,
                oneOffHolidayBonusIncludedEuros = dedHolidayBonus,
                annualHolidayBonusEstimateEuros = vacationEstimate?.holidayBonusEuros ?: 0.0,
                holidayBonusPayoutMonth = bonusMonthForDed,
                taxFreeBenefitsEuros = yearlyBenefits.taxFreeDeductionEuros,
                taxableBenefitsOnTopEuros = yearlyBenefits.taxableOnTopEuros,
                netBenefitDeductionsEuros = yearlyBenefits.netDeductionEuros
            )
        } else {
            null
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
            },
            vacationEstimate = vacationEstimate,
            overtime50Minutes = yearlyOvertime.ot50Minutes,
            overtime100Minutes = yearlyOvertime.ot100Minutes,
            overtimePremiumEuros = yearlyOvertime.premiumEuros,
            overtimeCashEuros = yearlyOvertime.cashEuros,
            overtimePeriodCount = yearlyOvertime.periodCount,
            deductionEstimate = deductionEstimate,
            effectiveDeductionPercent = yearEffectiveDedPct
        )

        val commuteMap = YearlyReportHelper.getUnitCommuteKmMap(context)
        val commuteTotalKm = units.sumOf { u ->
            val oneWay = commuteMap[u.unitName] ?: 0.0
            u.commuteDays * 2.0 * oneWay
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
            weekdayMinutes = weekdayMinutes,
            monthlyActiveFlags = curYearMonthHasData.copyOf(),
            monthlyBasePayEuros = curYearMonthBasePayEur,
            monthlyAllowAndCompEuros = monthlyAllowAndComp
        )
    }



    private data class MonthlyAllowanceRatioStats(
        val months: Int,
        val basePaySum: Double,
        val allowSum: Double,
        val workFactorSum: Double = 0.0
    )

    private data class CachedCreditRatioResult(
        val creditStats: MonthlyAllowanceRatioStats,
        val fallbackStats: MonthlyAllowanceRatioStats,
        val fallbackYear: Int?
    )

    private val creditRatioCacheLock = Any()
    private val creditRatioCache = LinkedHashMap<String, CachedCreditRatioResult>()

    internal data class YearlyOvertimeTotals(
        val ot50Minutes: Int,
        val ot100Minutes: Int,
        val premiumEuros: Double?,
        val cashEuros: Double?,
        val periodCount: Int
    )

    internal fun computeYearlyOvertimeTotals(
        context: Context,
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        curYearMonthHasData: BooleanArray,
        maxPeriodEnd: LocalDate? = null
    ): YearlyOvertimeTotals {
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val firstPeriod = ShiftDomainUtils.resolvePeriodRange(LocalDate.of(year, 1, 1), anchorMonday)
        val needsPrevDec = firstPeriod.start.year < year

        val mergedDays = LinkedHashMap<LocalDate, CalendarDisplayDay>(allDays.size + 32)
        val availableMonths = HashSet<String>(14)
        for (m in 1..12) {
            if (curYearMonthHasData[m - 1]) {
                availableMonths.add(YearMonth.of(year, m).toString())
            }
        }
        if (needsPrevDec) {
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
            val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
            val decMd = YearDataLoader.loadMonthDetailed(context, year - 1, 12, isDemo, demoLazy, fallbackLazy).data
            if (decMd != null && decMd.days.isNotEmpty()) {
                mergedDays.putAll(decMd.days)
                availableMonths.add(YearMonth.of(year - 1, 12).toString())
            }
        }
        mergedDays.putAll(allDays)

        var ot50Sum = 0
        var ot100Sum = 0
        var premSum = 0.0
        var cashSum = 0.0
        var hasEuro = false
        var otPeriods = 0

        var pStart = firstPeriod.start
        while (true) {
            val pEnd = pStart.plusDays(20)
            if (pEnd.year > year || (maxPeriodEnd != null && pEnd.isAfter(maxPeriodEnd))) break
            if (pEnd.year == year) {
                val tesRulesOt = ShiftAllowanceHelper.getAllowanceTesRules(context)
                val pSummary = ShiftAllowanceHelper.computeRangeAllowances(pStart, pEnd, mergedDays, rules = tesRulesOt)
                val sal = ShiftAllowanceHelper.resolveSalaryForDate(context, pEnd)
                val hourly = sal?.let {
                    if (it.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) it.value
                    else it.value / it.monthlyDivisor.toDouble()
                }
                val pBal = PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = pStart,
                    periodEnd = pEnd,
                    combinedDayMap = mergedDays,
                    availableMonths = availableMonths
                )
                val ot = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
                    periodStart = pStart,
                    periodEnd = pEnd,
                    totalWorkedMinutes = pSummary.totalMinutes,
                    dayMap = mergedDays,
                    periodBalance = pBal,
                    hourlyRate = hourly,
                    workTimePercent = ShiftAllowanceHelper.resolveWorkTimePercentForPeriod(context, pStart),
                    fullPeriodRegularMinutes = tesRulesOt.fullPeriodRegularMinutes,
                    holidayReductionMinutes = tesRulesOt.holidayReductionMinutes
                )
                if (ot != null && ot.totalOvertimeMinutes > 0) {
                    otPeriods++
                    ot50Sum += ot.ot50Minutes
                    ot100Sum += ot.ot100Minutes
                    if (ot.premiumEuros != null && ot.totalCashEuros != null) {
                        hasEuro = true
                        premSum += ot.premiumEuros
                        cashSum += ot.totalCashEuros
                    }
                }
            }
            pStart = pStart.plusDays(21)
        }

        return YearlyOvertimeTotals(
            ot50Minutes = ot50Sum,
            ot100Minutes = ot100Sum,
            premiumEuros = if (hasEuro && (ot50Sum + ot100Sum) > 0) premSum else null,
            cashEuros = if (hasEuro && (ot50Sum + ot100Sum) > 0) cashSum else null,
            periodCount = otPeriods
        )
    }

    private fun accumulateMonthlyAllowanceRatio(
        context: Context,
        months: List<YearMonth>,
        isDemo: Boolean,
        demoLazy: Lazy<List<WorkShift>>,
        fallbackLazy: Lazy<List<WorkShift>>
    ): MonthlyAllowanceRatioStats {
        var count = 0
        var baseSum = 0.0
        var allowSum = 0.0
        var wfSum = 0.0
        for (ym in months) {
            val md = YearDataLoader.loadMonthDetailed(context, ym.year, ym.monthValue, isDemo, demoLazy, fallbackLazy).data
            if (md == null || md.days.values.none { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }) continue
            val mStart = ym.atDay(1)
            val mEnd = ym.atEndOfMonth()
            val proratedMonthly = ShiftAllowanceHelper.resolveProratedMonthlySalaryValue(context, ym) ?: continue
            if (proratedMonthly <= 0.0) continue
            val wf = ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(context, ym)
            count++
            baseSum += proratedMonthly * wf
            wfSum += wf
            val summary = ShiftAllowanceHelper.computeRangeAllowances(context, mStart, mEnd, md.days)
            if (summary.shiftCount > 0) {
                val est = ShiftAllowanceHelper.computeRangeEuroEstimate(
                    context = context,
                    startDate = mStart,
                    endDate = mEnd,
                    dayMap = md.days,
                    precomputedSummary = summary
                )
                if (est != null) {
                    allowSum += est.totalAllowanceEuros
                }
            }
        }
        return MonthlyAllowanceRatioStats(count, baseSum, allowSum, wfSum)
    }

    internal fun computeRangeVacationPayEstimate(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>
    ): VacationPayEstimate? {
        val vacDates = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(rangeStart, rangeEnd, dayMap)
        val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        val isBonusMonthRange = rangeStart.monthValue == bonusMonth || rangeEnd.monthValue == bonusMonth
        val resolvedBonusRule = ShiftAllowanceHelper.resolveHolidayBonusRuleForYear(context, rangeEnd.year)
        val bonusMode = resolvedBonusRule.effectiveMode
        if (vacDates.isEmpty() && !(isBonusMonthRange && bonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE && resolvedBonusRule.creditMonths > 0)) {
            return null
        }
        val bonusRefDate = LocalDate.of(rangeEnd.year, bonusMonth, 1)
        val refSalary = ShiftAllowanceHelper.resolveSalaryForDate(context, bonusRefDate)
            ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
            ?: ShiftAllowanceHelper.resolveSalaryForDate(context, rangeEnd)
                ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
            ?: return null

        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }

        // Lomanmääräytymisvuosi: tammi–maaliskuun talviloma kuuluu edelliseen 1.4.–31.3.-jaksoon,
        // huhti–joulukuun loma kuluvan vuoden 31.3. päättyneeseen jaksoon (välimuistitettu).
        val creditEndYear = if (rangeEnd.monthValue <= 3) rangeEnd.year - 1 else rangeEnd.year
        val ratioCacheKey = "${rangeEnd.year}|$creditEndYear|$isDemo|${ShiftAllowanceHelper.version}|${NumeronCacheStore.monthCacheVersion}|${YearlyArchiveStore.version}"
        val cachedRatio = synchronized(creditRatioCacheLock) { creditRatioCache[ratioCacheKey] }
        val resolvedRatio = if (cachedRatio != null) {
            cachedRatio
        } else {
            val creditMonthsList = (4..12).map { YearMonth.of(creditEndYear - 1, it) } +
                (1..3).map { YearMonth.of(creditEndYear, it) }
            val cStats = accumulateMonthlyAllowanceRatio(context, creditMonthsList, isDemo, demoLazy, fallbackLazy)
            var fbStats = MonthlyAllowanceRatioStats(0, 0.0, 0.0)
            var fbYear: Int? = null
            if (cStats.months < 6) {
                val nowYear = LocalDate.now().year
                val candidateYears = listOf(rangeEnd.year, nowYear, nowYear - 1, nowYear - 2).distinct()
                for (candYr in candidateYears) {
                    val yrMonths = (1..12).map { YearMonth.of(candYr, it) }
                    val st = accumulateMonthlyAllowanceRatio(context, yrMonths, isDemo, demoLazy, fallbackLazy)
                    if (st.months > fbStats.months) {
                        fbStats = st
                        fbYear = candYr
                        if (st.months >= 6) break
                    }
                }
            }
            val computed = CachedCreditRatioResult(cStats, fbStats, fbYear)
            synchronized(creditRatioCacheLock) {
                if (creditRatioCache.size >= 16) creditRatioCache.clear()
                creditRatioCache[ratioCacheKey] = computed
            }
            computed
        }
        val creditStats = resolvedRatio.creditStats
        val fallbackStats = resolvedRatio.fallbackStats
        val fallbackYear = resolvedRatio.fallbackYear

        val avgVacWorkFactor = when {
            creditStats.months >= 6 && creditStats.workFactorSum > 0.0 ->
                (creditStats.workFactorSum / creditStats.months.toDouble()).coerceIn(0.1, 1.0)
            fallbackStats.months > 0 && fallbackStats.workFactorSum > 0.0 ->
                (fallbackStats.workFactorSum / fallbackStats.months.toDouble()).coerceIn(0.1, 1.0)
            else -> ShiftAllowanceHelper.resolveWorkTimePercentForDate(context, rangeEnd) / 100.0
        }
        val vacBasePay = ShiftAllowanceHelper.computeVacationBasePayForDates(vacDates) { date ->
            ShiftAllowanceHelper.resolveSalaryForDate(context, date)
                ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
                ?.let { it.value * avgVacWorkFactor }
        }
        // Yksityisen sektorin 50 % lomaraha perustuu koko vuoden lomapäiviin myös maksukuukausikortissa
        var privBonusVacDays: Int? = null
        var privBonusVacBasePay: Double? = null
        if (bonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 && isBonusMonthRange) {
            val yearVacDates = ArrayList<LocalDate>()
            for (m in 1..12) {
                val ym = YearMonth.of(rangeEnd.year, m)
                val mDays = if (m == rangeStart.monthValue && m == rangeEnd.monthValue) {
                    dayMap
                } else {
                    YearDataLoader.loadMonthDetailed(context, rangeEnd.year, m, isDemo, demoLazy, fallbackLazy).data?.days.orEmpty()
                }
                if (mDays.isNotEmpty()) {
                    yearVacDates.addAll(
                        ShiftAllowanceHelper.collectAnnualVacationDatesInRange(ym.atDay(1), ym.atEndOfMonth(), mDays)
                    )
                }
            }
            if (yearVacDates.isNotEmpty()) {
                privBonusVacDays = yearVacDates.size
                privBonusVacBasePay = ShiftAllowanceHelper.computeVacationBasePayForDates(yearVacDates) { date ->
                    ShiftAllowanceHelper.resolveSalaryForDate(context, date)
                        ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
                        ?.let { it.value * avgVacWorkFactor }
                }
            }
        }
        val julyPayableSalary = refSalary.value * ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(
            context,
            YearMonth.of(rangeEnd.year, bonusMonth)
        )

        return ShiftAllowanceHelper.computeVacationPayEstimate(
            creditYearAllowEuros = creditStats.allowSum,
            creditYearBasePayEuros = creditStats.basePaySum,
            creditYearMonths = creditStats.months,
            fallbackAllowEuros = fallbackStats.allowSum,
            fallbackBasePayEuros = fallbackStats.basePaySum,
            fallbackMonths = fallbackStats.months,
            fallbackYear = fallbackYear,
            vacationCalendarDays = vacDates.size,
            vacationBasePayEuros = vacBasePay,
            referenceMonthlySalary = julyPayableSalary,
            holidayBonusMode = bonusMode,
            bonusVacationCalendarDays = privBonusVacDays,
            bonusVacationBasePayEuros = privBonusVacBasePay,
            holidayBonusCreditMonths = resolvedBonusRule.creditMonths
        )
    }

    internal fun computeYearlyVacationEstimate(
        context: Context,
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        curYearMonthHasData: BooleanArray,
        curYearMonthAllowEur: DoubleArray,
        curYearMonthlyCount: Int,
        curYearMonthlyBasePaySum: Double,
        curYearMonthlyAllowSum: Double,
        curYearWorkFactorSum: Double
    ): VacationPayEstimate? {
        val bonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        val julyEntry = ShiftAllowanceHelper.resolveSalaryForDate(context, LocalDate.of(year, bonusMonth, 1))
            ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
            ?: ShiftAllowanceHelper.resolveSalaryForDate(context, LocalDate.of(year, 12, 31))
                ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
            ?: return null

        // 1. Lomanmääräytymisvuosi 1.4.(year - 1) – 31.3.(year)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val prevPart = accumulateMonthlyAllowanceRatio(
            context = context,
            months = (4..12).map { YearMonth.of(year - 1, it) },
            isDemo = isDemo,
            demoLazy = demoLazy,
            fallbackLazy = fallbackLazy
        )
        var creditMonths = prevPart.months
        var creditBasePaySum = prevPart.basePaySum
        var creditAllowSum = prevPart.allowSum
        var creditWorkFactorSum = prevPart.workFactorSum
        for (m in 1..3) {
            if (!curYearMonthHasData[m - 1]) continue
            val ym = YearMonth.of(year, m)
            val proratedMonthly = ShiftAllowanceHelper.resolveProratedMonthlySalaryValue(context, ym) ?: continue
            if (proratedMonthly <= 0.0) continue
            val wf = ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(context, ym)
            creditMonths++
            creditBasePaySum += proratedMonthly * wf
            creditAllowSum += curYearMonthAllowEur[m - 1]
            creditWorkFactorSum += wf
        }

        // 2. Kalenterissa olevat vuosilomapäivät vuonna `year` (lomarahavapaa ja osapoissaolot rajattu pois)
        // SOTE-TES / HYVTES IV luku 13 § 2 mom.: työaikaprosentin muuttuessa lomanmääräytymisvuonna
        // vuosilomapalkka perustuu lomanmääräytymisvuoden keskimääräiseen työaikaprosenttiin.
        val avgVacWorkFactor = when {
            creditMonths >= 6 && creditWorkFactorSum > 0.0 ->
                (creditWorkFactorSum / creditMonths.toDouble()).coerceIn(0.1, 1.0)
            curYearMonthlyCount > 0 && curYearWorkFactorSum > 0.0 ->
                (curYearWorkFactorSum / curYearMonthlyCount.toDouble()).coerceIn(0.1, 1.0)
            else -> ShiftAllowanceHelper.getDefaultWorkTimePercent(context) / 100.0
        }
        val vacDates = ShiftAllowanceHelper.collectAnnualVacationDatesInRange(
            LocalDate.of(year, 1, 1),
            LocalDate.of(year, 12, 31),
            allDays
        )
        val vacBasePaySum = ShiftAllowanceHelper.computeVacationBasePayForDates(vacDates) { date ->
            ShiftAllowanceHelper.resolveSalaryForDate(context, date)
                ?.takeIf { it.mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && it.value > 0.0 }
                ?.let { it.value * avgVacWorkFactor }
        }
        val julyPayableSalary = julyEntry.value * ShiftAllowanceHelper.resolveMonthAverageWorkTimeFactor(
            context,
            YearMonth.of(year, bonusMonth)
        )

        val yrBonusRule = ShiftAllowanceHelper.resolveHolidayBonusRuleForYear(context, year)
        return ShiftAllowanceHelper.computeVacationPayEstimate(
            creditYearAllowEuros = creditAllowSum,
            creditYearBasePayEuros = creditBasePaySum,
            creditYearMonths = creditMonths,
            fallbackAllowEuros = curYearMonthlyAllowSum,
            fallbackBasePayEuros = curYearMonthlyBasePaySum,
            fallbackMonths = curYearMonthlyCount,
            fallbackYear = year,
            vacationCalendarDays = vacDates.size,
            vacationBasePayEuros = vacBasePaySum,
            referenceMonthlySalary = julyPayableSalary,
            holidayBonusMode = yrBonusRule.effectiveMode,
            holidayBonusCreditMonths = yrBonusRule.creditMonths
        )
    }

    internal fun formatVacationBasisSubtitle(
        context: Context,
        vac: VacationPayEstimate,
        fallbackYear: Int? = null
    ): String {
        if (vac.isCreditYearBasis) {
            return DemoModeHelper.str(context, R.string.yearly_vac_inc_basis_credit, vac.basisMonths)
        }
        val yr = vac.basisYear ?: fallbackYear
        return if (yr != null) {
            DemoModeHelper.str(context, R.string.yearly_vac_inc_basis_year, yr, vac.basisMonths)
        } else {
            DemoModeHelper.str(context, R.string.yearly_vac_inc_basis_credit, vac.basisMonths)
        }
    }

    internal fun formatHolidayBonusSubtitle(
        context: Context,
        vac: VacationPayEstimate,
        isMonthContext: Boolean = false,
        isPayoutMonth: Boolean = false
    ): String {
        val monthIdx = (ShiftAllowanceHelper.getHolidayBonusMonth(context) - 1).coerceIn(0, 11)
        val monthName = DemoModeHelper.strArray(context, R.array.months_full).getOrElse(monthIdx) { (monthIdx + 1).toString() }
        val creditMo = vac.holidayBonusCreditMonths.coerceIn(1, 12)
        return when (vac.holidayBonusMode) {
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 -> ktBonusSub(context, 4, creditMo, monthName, isMonthContext && isPayoutMonth)
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 -> ktBonusSub(context, 5, creditMo, monthName, isMonthContext && isPayoutMonth)
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 -> ktBonusSub(context, 6, creditMo, monthName, isMonthContext && isPayoutMonth)
            ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 -> {
                if (vac.holidayBonusUsesCalendarDays && vac.vacationCalendarDays > 0) {
                    DemoModeHelper.str(context, R.string.yearly_vac_bonus_sub_priv_days, vac.vacationCalendarDays)
                } else {
                    DemoModeHelper.str(context, R.string.yearly_vac_bonus_sub_priv_month)
                }
            }
            else -> ""
        }
    }

    private fun ktBonusSub(context: Context, pct: Int, creditMonths: Int, monthName: String, isPayoutMonthBanner: Boolean): String {
        if (creditMonths < 12) {
            return DemoModeHelper.str(context, R.string.yearly_vac_bonus_sub_kt_months_n, pct, creditMonths, monthName)
        }
        return if (isPayoutMonthBanner) {
            DemoModeHelper.str(context, R.string.range_vac_bonus_sub_kt_payout, pct, monthName)
        } else {
            DemoModeHelper.str(context, R.string.yearly_vac_bonus_sub_kt_month, pct, monthName)
        }
    }

    private fun formatSignedInt(diff: Int): String = when {
        diff > 0 -> "+$diff"
        diff < 0 -> "−${abs(diff)}"
        else -> "±0"
    }

    private fun formatSignedHours(diffMinutes: Int, en: Boolean): String =
        ShiftDomainUtils.formatSignedHoursDecimal(diffMinutes, en)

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
                setPadding(0, context.dp(2), 0, context.dp(6))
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
                        radiusDp = 14f,
                        accentHex = tileAccentHex,
                        strong = false
                    )
                    setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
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
                            if (!wide) setPadding(0, context.dp(4), 0, 0)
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
                        LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = context.dp(4) }
                    )
                    pairRow.addView(
                        buildCmpTile(rightTriple.first, rightTriple.second, rightTriple.third, rightAcc, wide = false),
                        LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = context.dp(4) }
                    )
                    cmpGrid.addView(
                        pairRow,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            if (rIdx + 2 < rows.size) bottomMargin = context.dp(8)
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
            parent.addView(cmpGrid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
                setPadding(0, context.dp(2), 0, context.dp(6))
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
                setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(8))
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
            barCard.addView(barChart, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(116)))
            parent.addView(barCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val shortWeekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val fullWeekdays = ShiftDomainUtils.getWeekdaysFull(context)
        val peakDowIdx = weekdayWorkedDays.indices.maxByOrNull { weekdayWorkedDays[it] } ?: 0
        val peakDays = weekdayWorkedDays[peakDowIdx]
        val peakShort = shortWeekdays.getOrElse(peakDowIdx) { "" }
        val defaultWeekdayDetail = DemoModeHelper.str(context, R.string.yearly_weekday_most_summary, peakShort, peakDays)

        val dowHeaderRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(2), 0, context.dp(6))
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
            setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(8))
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
        dowCard.addView(dowChart, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(116)))
        parent.addView(dowCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
    }

    fun appendAllowancesSection(
        context: Context,
        parent: LinearLayout,
        report: YearlyReportHelper.YearlyReportData,
        onEditSalary: (() -> Unit)? = null
    ) {
        val allow = report.extras?.allowances ?: return
        appendAllowancesBreakdownSection(context, parent, allow, reportYear = report.year, onEditSalary = onEditSalary)
    }

    internal fun appendAllowancesBreakdownSection(
        context: Context,
        parent: LinearLayout,
        allow: YearlyAllowanceBreakdown,
        reportYear: Int? = null,
        onEditSalary: (() -> Unit)? = null,
        headerRes: Int? = null,
        customNoticeText: String? = null,
        customNoticeIsWarning: Boolean = false
    ) {
        val dedEst = allow.deductionEstimate
        val hasAllowanceRows = allow.totalAllowanceMinutes > 0 || allow.compensationCount > 0
        val vacEstTop = allow.vacationEstimate
        val hasVacRows = vacEstTop != null && (vacEstTop.incrementPercent > 0.0 || (vacEstTop.holidayBonusEuros ?: 0.0) > 0.0)
        val hasAllowanceSection = hasAllowanceRows || allow.overtimeTotalMinutes > 0 || hasVacRows
        if (!hasAllowanceSection && dedEst == null) return

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val posFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        if (hasAllowanceSection) {
            val sectionHeaderRes = headerRes ?: when {
                hasAllowanceRows -> R.string.yearly_allowances_header
                allow.overtimeTotalMinutes > 0 && !hasVacRows -> R.string.yearly_overtime_label
                else -> R.string.yearly_vac_section_kicker
            }
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, sectionHeaderRes)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                    setPadding(0, context.dp(2), 0, context.dp(6))
                }
            )
        }

        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

        fun addAllowanceRow(label: String, mins: Int, dotHex: String, euroAmount: Double?) {
            if (mins <= 0) return
            val r = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            r.addView(
                View(context).apply {
                    background = UiStyleHelper.ovalBg(dotHex)
                },
                LayoutParams(context.dp(7), context.dp(7)).apply { marginEnd = context.dp(8) }
            )
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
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

        val activeTesRules = ShiftAllowanceHelper.getAllowanceTesRules(context)
        addAllowanceRow(
            ShiftAllowanceHelper.formatEveningAllowanceLabel(context, activeTesRules),
            allow.eveningMinutes,
            UiStyleHelper.warningIconHex(context),
            allow.eveningEuros
        )
        addAllowanceRow(
            ShiftAllowanceHelper.formatNightAllowanceLabel(context, activeTesRules),
            allow.nightMinutes,
            UiStyleHelper.requestColors(context).third,
            allow.nightEuros
        )
        addAllowanceRow(
            ShiftAllowanceHelper.formatSaturdayAllowanceLabel(context, activeTesRules),
            allow.saturdayMinutes,
            accentHex,
            allow.saturdayEuros
        )
        addAllowanceRow(
            ShiftAllowanceHelper.formatSundayAllowanceLabel(context, activeTesRules),
            allow.sundayMinutes,
            UiStyleHelper.negativeTextHex(context),
            allow.sundayEuros
        )

        if (allow.compensationCount > 0 && allow.compensationTotalEuros > 0.0) {
            val compRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            compRow.addView(
                View(context).apply {
                    background = UiStyleHelper.ovalBg(posFgColor)
                },
                LayoutParams(context.dp(7), context.dp(7)).apply { marginEnd = context.dp(8) }
            )
            compRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.allowance_extra_comp_row, allow.compensationCount)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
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

        val showEuroTotal = allow.combinedEuros != null && allow.combinedEuros > 0.0
        if (hasAllowanceRows) {
            // Yhteensä-rivi
            box.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = context.dp(6)
                    bottomMargin = context.dp(6)
                }
            )
        }
        val totalRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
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
        if (hasAllowanceRows) {
            box.addView(totalRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val yearDedPct = allow.effectiveDeductionPercent
        if (showEuroTotal && yearDedPct != null) {
            val netCombined = ShiftAllowanceHelper.computeNetEuros(allow.combinedEuros ?: 0.0, yearDedPct)
            val dedPctStr = ShiftDomainUtils.formatDecimal(yearDedPct, en, 1)
            if (netCombined > 0.0) {
                val netRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(3), 0, 0)
                }
                netRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_euro_net_extras_line, dedPctStr)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                )
                netRow.addView(
                    TextView(context).apply {
                        text = "+~${ShiftAllowanceHelper.formatEuros(netCombined, en)}"
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(netRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }

        val baseKta = allow.baseHourlyRate
        val effKta = allow.effectiveHourlyRate
        if (baseKta != null && effKta != null && baseKta > 0.0 && effKta > baseKta) {
            val boostPct = Math.round(((effKta - baseKta) / baseKta) * 100.0).toInt()
            val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
            val ktaRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, pBg, 9f, pBd)
                setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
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
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) }
            )
        }

        if (allow.overtimeTotalMinutes > 0) {
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            if (box.childCount > 0) {
                box.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = context.dp(10)
                        bottomMargin = context.dp(8)
                    }
                )
            }
            val otRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(2), 0, context.dp(2))
            }
            val otLeft = LinearLayout(context).apply { orientation = VERTICAL }
            otLeft.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_overtime_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            val otSub = if (allow.overtime100Minutes > 0) {
                DemoModeHelper.str(
                    context,
                    R.string.yearly_overtime_sub_50_100,
                    ShiftDomainUtils.formatHoursDecimal(allow.overtime50Minutes, en),
                    ShiftDomainUtils.formatHoursDecimal(allow.overtime100Minutes, en),
                    allow.overtimePeriodCount
                )
            } else {
                DemoModeHelper.str(
                    context,
                    R.string.yearly_overtime_sub_50,
                    allow.overtimePeriodCount
                )
            }
            otLeft.addView(
                TextView(context).apply {
                    text = otSub
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            otRow.addView(otLeft, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) })
            val otRight = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.END
            }
            val otCash = allow.overtimeCashEuros
            if (otCash != null && otCash > 0.0) {
                otRight.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(
                            context,
                            R.string.allowance_overtime_cash_val,
                            ShiftAllowanceHelper.formatEuros(otCash, en)
                        )
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val otNet = yearDedPct?.let { ShiftAllowanceHelper.computeNetEuros(otCash, it) }
                val otSubRight = if (otNet != null) {
                    "${ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, allow.overtimeTotalMinutes)} • ${
                        DemoModeHelper.str(context, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(otNet, en))
                    }"
                } else {
                    ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, allow.overtimeTotalMinutes)
                }
                otRight.addView(
                    TextView(context).apply {
                        text = otSubRight
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            } else {
                otRight.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, allow.overtimeTotalMinutes)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            otRow.addView(otRight)
            box.addView(otRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val vacEst = allow.vacationEstimate
        if (vacEst != null && (vacEst.incrementPercent > 0.0 || (vacEst.holidayBonusEuros ?: 0.0) > 0.0)) {
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            if (box.childCount > 0) {
                box.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = context.dp(10)
                        bottomMargin = context.dp(8)
                    }
                )
            }
            val vacHdrRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, context.dp(4))
            }
            vacHdrRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_vac_section_kicker)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            if (onEditSalary != null) {
                vacHdrRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_vac_edit_salary)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setPadding(context.dp(6), context.dp(2), context.dp(2), context.dp(2))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onEditSalary.invoke()
                        }
                    }
                )
            }
            box.addView(vacHdrRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            fun addVacRow(title: String, sub: String, primaryVal: String, subVal: String? = null) {
                val r = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(3), 0, context.dp(3))
                }
                val leftCol = LinearLayout(context).apply { orientation = VERTICAL }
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
                r.addView(leftCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) })
                val rightCol = LinearLayout(context).apply {
                    orientation = VERTICAL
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
                box.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }

            if (vacEst.incrementPercent > 0.0) {
                val pctStr = "${ShiftDomainUtils.formatDecimal(vacEst.incrementPercent * 100.0, en, 1)} %"
                val basisSub = formatVacationBasisSubtitle(context, vacEst, fallbackYear = reportYear)
                val incEur = vacEst.vacationIncrementEuros
                if (incEur != null && incEur > 0.0) {
                    val baseSubVal = DemoModeHelper.str(context, R.string.yearly_vac_inc_days_val, pctStr, vacEst.vacationCalendarDays)
                    val incNet = yearDedPct?.let { ShiftAllowanceHelper.computeNetEuros(incEur, it) }
                    val fullSubVal = if (incNet != null) {
                        "$baseSubVal • ${DemoModeHelper.str(context, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(incNet, en))}"
                    } else {
                        baseSubVal
                    }
                    addVacRow(
                        title = DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                        sub = basisSub,
                        primaryVal = "+~${ShiftAllowanceHelper.formatEuros(incEur, en)}",
                        subVal = fullSubVal
                    )
                } else {
                    addVacRow(
                        title = DemoModeHelper.str(context, R.string.yearly_vac_increment_label),
                        sub = basisSub,
                        primaryVal = "+$pctStr"
                    )
                }
            }

            val bonusEur = vacEst.holidayBonusEuros
            if (bonusEur != null && bonusEur > 0.0) {
                val bonusNet = yearDedPct?.let { ShiftAllowanceHelper.computeNetEuros(bonusEur, it) }
                addVacRow(
                    title = DemoModeHelper.str(context, R.string.yearly_vac_bonus_label),
                    sub = formatHolidayBonusSubtitle(context, vacEst),
                    primaryVal = "+~${ShiftAllowanceHelper.formatEuros(bonusEur, en)}",
                    subVal = bonusNet?.let { DemoModeHelper.str(context, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(it, en)) }
                )
            }
        }

        val hasYearlyEuroDisplay = showEuroTotal ||
            (allow.overtimeCashEuros ?: 0.0) > 0.0 ||
            (vacEst?.vacationIncrementEuros ?: 0.0) > 0.0 ||
            (vacEst?.holidayBonusEuros ?: 0.0) > 0.0
        val yearBasisNotice = when {
            !customNoticeText.isNullOrBlank() -> SalaryBasisNotice(
                text = customNoticeText,
                isWarning = customNoticeIsWarning
            )
            hasYearlyEuroDisplay && reportYear != null -> ShiftAllowanceHelper.resolveSalaryBasisNotice(
                context = context,
                rangeStart = LocalDate.of(reportYear, 1, 1),
                rangeEnd = LocalDate.of(reportYear, 12, 31)
            )
            else -> null
        }
        if (yearBasisNotice != null) {
            val (nBg, nBd, nFg) = if (yearBasisNotice.isWarning) {
                UiStyleHelper.warningColors(context)
            } else {
                UiStyleHelper.infoColors(context)
            }
            box.addView(
                TextView(context).apply {
                    text = yearBasisNotice.text
                    setTextColor(UiStyleHelper.parseColorCached(nFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setLineSpacing(0f, 1.2f)
                    background = if (onEditSalary != null) {
                        UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                    } else {
                        UiStyleHelper.hairlineBg(context, nBg, 8f, nBd)
                    }
                    setPadding(context.dp(9), context.dp(6), context.dp(9), context.dp(6))
                    UiStyleHelper.applyTabularNums(this)
                    if (onEditSalary != null) {
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onEditSalary.invoke()
                        }
                    }
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(8)
                }
            )
        }

        if (hasAllowanceSection) {
            parent.addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
        }

        if (dedEst != null) {
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            val negColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_ded_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.05f
                    setPadding(0, context.dp(6), 0, context.dp(6))
                }
            )
            val dedBox = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            }
            fun addDedRow(label: String, valStr: String, valColor: Int = primaryColor, bold: Boolean = false) {
                val r = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, context.dp(3), 0, context.dp(3))
                }
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(if (bold) primaryColor else secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) 12.5f else 12f)
                        setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                )
                r.addView(
                    TextView(context).apply {
                        text = valStr
                        setTextColor(valColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) 13f else 12f)
                        setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                dedBox.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }

            addDedRow(
                DemoModeHelper.str(context, R.string.yearly_ded_gross_label),
                "~${ShiftAllowanceHelper.formatEuros(dedEst.annualGrossEuros, en)}",
                bold = true
            )
            if (dedEst.taxFreeBenefitsEuros > 0.0) {
                addDedRow(
                    DemoModeHelper.str(context, R.string.yearly_ded_benefit_tax_free_row),
                    "−${ShiftAllowanceHelper.formatEuros(dedEst.taxFreeBenefitsEuros, en)}",
                    valColor = secondaryColor
                )
            }
            if (dedEst.taxableBenefitsOnTopEuros > 0.0) {
                addDedRow(
                    DemoModeHelper.str(context, R.string.yearly_ded_benefit_taxable_row),
                    "+${ShiftAllowanceHelper.formatEuros(dedEst.taxableBenefitsOnTopEuros, en)}",
                    valColor = secondaryColor
                )
            }
            if (dedEst.taxFreeBenefitsEuros > 0.0 || dedEst.taxableBenefitsOnTopEuros > 0.0) {
                addDedRow(
                    DemoModeHelper.str(context, R.string.yearly_ded_taxable_income_row),
                    "~${ShiftAllowanceHelper.formatEuros(dedEst.taxableAnnualIncomeEuros, en)}",
                    bold = false
                )
            }
            val taxPctStr = ShiftDomainUtils.formatDecimal(dedEst.taxPercent, en, 1)
            addDedRow(
                DemoModeHelper.str(context, R.string.yearly_ded_tax_row, taxPctStr),
                "−${ShiftAllowanceHelper.formatEuros(dedEst.taxEuros, en)}",
                valColor = negColor
            )
            if (dedEst.includeStatutory && dedEst.statutoryEuros > 0.0) {
                val statPctStr = ShiftDomainUtils.formatDecimal(dedEst.statutoryPercent, en, 1)
                addDedRow(
                    DemoModeHelper.str(context, R.string.yearly_ded_statutory_row, statPctStr),
                    "−${ShiftAllowanceHelper.formatEuros(dedEst.statutoryEuros, en)}",
                    valColor = negColor
                )
            }
            if (dedEst.unionEuros > 0.0) {
                val unionLbl = if (dedEst.unionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                    val fStr = ShiftAllowanceHelper.formatEuros(dedEst.unionRateOrFixed, en)
                    DemoModeHelper.str(context, R.string.yearly_ded_union_fixed_row, fStr, dedEst.unionMonthsCount)
                } else {
                    val uStr = ShiftDomainUtils.formatDecimal(dedEst.unionRateOrFixed, en, 1)
                    DemoModeHelper.str(context, R.string.yearly_ded_union_pct_row, uStr)
                }
                addDedRow(
                    unionLbl,
                    "−${ShiftAllowanceHelper.formatEuros(dedEst.unionEuros, en)}",
                    valColor = negColor
                )
            }
            if (dedEst.netBenefitDeductionsEuros > 0.0) {
                addDedRow(
                    DemoModeHelper.str(context, R.string.yearly_ded_benefit_net_row),
                    "−${ShiftAllowanceHelper.formatEuros(dedEst.netBenefitDeductionsEuros, en)}",
                    valColor = negColor
                )
            }
            dedBox.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = context.dp(5)
                    bottomMargin = context.dp(5)
                }
            )
            addDedRow(
                DemoModeHelper.str(context, R.string.yearly_ded_total_row),
                "−${ShiftAllowanceHelper.formatEuros(dedEst.totalDeductionsEuros, en)}",
                valColor = negColor,
                bold = true
            )
            val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
            val netRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, pBg, 9f, pBd)
                setPadding(context.dp(10), context.dp(7), context.dp(10), context.dp(7))
            }
            netRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_ded_net_row)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
            )
            netRow.addView(
                TextView(context).apply {
                    text = "~${ShiftAllowanceHelper.formatEuros(dedEst.netEuros, en)}"
                    setTextColor(UiStyleHelper.parseColorCached(pFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            dedBox.addView(
                netRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(5)
                }
            )

            val isCurrentYrReport = reportYear == LocalDate.now().year
            val incomeLimitEur = if (isCurrentYrReport) ShiftAllowanceHelper.getTaxIncomeLimitEuros(context) else null
            val limitProgress = if (incomeLimitEur != null) {
                ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
                    annualGrossEuros = dedEst.taxableAnnualIncomeEuros,
                    limitEuros = incomeLimitEur,
                    coveredMonths = dedEst.coveredMonths,
                    isCurrentYear = true,
                    oneOffHolidayBonusIncludedEuros = dedEst.oneOffHolidayBonusIncludedEuros,
                    annualHolidayBonusEstimateEuros = dedEst.annualHolidayBonusEstimateEuros,
                    holidayBonusPayoutMonth = dedEst.holidayBonusPayoutMonth
                )
            } else {
                null
            }
            if (limitProgress != null) {
                val pctInt = Math.round(limitProgress.usedRatio * 100.0).toInt().coerceAtLeast(0)
                val barHex = when {
                    limitProgress.remainingEuros <= 0.0 -> UiStyleHelper.negativeAccentHex(context)
                    limitProgress.usedRatio >= 0.85 || limitProgress.projectedExceedMonth != null -> UiStyleHelper.warningAccentHex(context)
                    else -> UiStyleHelper.accentHex(context)
                }
                val barCol = UiStyleHelper.parseColorCached(barHex)
                val limitBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardHex(context), 9f)
                    setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
                }
                val limHead = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                limHead.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_tax_limit_title)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6) }
                )
                val usedStr = ShiftAllowanceHelper.formatEuros(limitProgress.currentGrossEuros, en)
                val maxStr = ShiftAllowanceHelper.formatEuros(limitProgress.limitEuros, en)
                limHead.addView(
                    TextView(context).apply {
                        text = "~$usedStr / $maxStr ($pctInt %)"
                        setTextColor(barCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                limitBox.addView(limHead, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                val fillWeight = limitProgress.usedRatio.toFloat().coerceIn(0.02f, 1f)
                val track = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    weightSum = 1f
                    background = UiStyleHelper.roundedBg(context, UiStyleHelper.hairlineHex(context), "#00000000", 99f, 0)
                }
                track.addView(
                    View(context).apply {
                        background = UiStyleHelper.roundedBg(context, barHex, "#00000000", 99f, 0)
                    },
                    LayoutParams(0, LayoutParams.MATCH_PARENT, fillWeight)
                )
                if (fillWeight < 1f) {
                    track.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f - fillWeight))
                }
                limitBox.addView(
                    track,
                    LayoutParams(LayoutParams.MATCH_PARENT, context.dp(7)).apply {
                        topMargin = context.dp(6)
                        bottomMargin = context.dp(5)
                    }
                )

                val statusText = when {
                    limitProgress.remainingEuros <= 0.0 -> {
                        val overStr = ShiftAllowanceHelper.formatEuros(-limitProgress.remainingEuros, en)
                        DemoModeHelper.str(context, R.string.yearly_tax_limit_exceeded, overStr)
                    }
                    limitProgress.projectedExceedMonth != null && limitProgress.projectedFullYearGrossEuros != null -> {
                        val mNames = DemoModeHelper.strArray(context, R.array.months_full)
                        val mName = mNames.getOrElse(limitProgress.projectedExceedMonth - 1) { limitProgress.projectedExceedMonth.toString() }
                        val projStr = ShiftAllowanceHelper.formatEuros(limitProgress.projectedFullYearGrossEuros, en)
                        DemoModeHelper.str(context, R.string.yearly_tax_limit_projected_warn, mName, projStr)
                    }
                    else -> {
                        val remStr = ShiftAllowanceHelper.formatEuros(limitProgress.remainingEuros, en)
                        val proj = limitProgress.projectedFullYearGrossEuros
                        if (proj != null) {
                            DemoModeHelper.str(
                                context,
                                R.string.yearly_tax_limit_remaining_with_proj,
                                remStr,
                                ShiftAllowanceHelper.formatEuros(proj, en)
                            )
                        } else {
                            DemoModeHelper.str(context, R.string.yearly_tax_limit_remaining, remStr)
                        }
                    }
                }
                limitBox.addView(
                    TextView(context).apply {
                        text = statusText
                        setTextColor(if (limitProgress.remainingEuros <= 0.0 || limitProgress.projectedExceedMonth != null) barCol else mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                dedBox.addView(
                    limitBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = context.dp(7)
                    }
                )
            }

            val isWarnCaveat = (reportYear != null && reportYear < LocalDate.now().year) || dedEst.coveredMonths < 12
            val (cBg, cBd, cFg) = if (isWarnCaveat) {
                UiStyleHelper.warningColors(context)
            } else {
                UiStyleHelper.infoColors(context)
            }
            val caveatText = "${DemoModeHelper.str(context, R.string.yearly_ded_caveat_rates)} ${
                DemoModeHelper.str(context, R.string.yearly_ded_caveat_exclusions)
            }"
            dedBox.addView(
                TextView(context).apply {
                    text = caveatText
                    setTextColor(UiStyleHelper.parseColorCached(cFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setLineSpacing(0f, 1.2f)
                    background = if (onEditSalary != null) {
                        UiStyleHelper.rippleHairlineBg(context, cBg, 8f, strokeHex = cBd)
                    } else {
                        UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                    }
                    setPadding(context.dp(9), context.dp(6), context.dp(9), context.dp(6))
                    if (onEditSalary != null) {
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onEditSalary.invoke()
                        }
                    }
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(8)
                }
            )
            parent.addView(dedBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
        }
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
        private val onMonthSelected: (Int?) -> Unit,
        private val accentHexOverride: String? = null,
        private val barValueFormatter: ((Int) -> String)? = null
    ) : View(context) {

        private val accentColor = UiStyleHelper.parseColorCached(accentHexOverride ?: UiStyleHelper.accentHex(context))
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
                        val hStr = barValueFormatter?.invoke(mins) ?: ShiftDomainUtils.formatHoursDecimal(mins, en)
                        val labelY = (baselineY - barH - UiStyleHelper.dpF(context, 4f)).coerceAtLeast(UiStyleHelper.dpF(context, 10f))
                        val minX = UiStyleHelper.dpF(context, 16f)
                        val clampedX = cx.coerceIn(minX, (w - minX).coerceAtLeast(minX))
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
                        val minX = UiStyleHelper.dpF(context, 14f)
                        val clampedX = cx.coerceIn(minX, (w - minX).coerceAtLeast(minX))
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
