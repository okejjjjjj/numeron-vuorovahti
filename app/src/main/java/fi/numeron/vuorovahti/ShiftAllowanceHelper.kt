package fi.numeron.vuorovahti

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap
import java.time.Duration
import java.time.ZoneId
import android.content.Context
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

data class SalaryHistoryEntry(
    val effectiveFrom: LocalDate,
    val mode: String,
    val value: Double,
    val monthlyDivisor: Int
)

data class SalaryBasisSlice(
    val entry: SalaryHistoryEntry,
    val validUntilExclusive: LocalDate?
)

data class SalaryBasisInfo(
    val slices: List<SalaryBasisSlice>,
    val isHistoricalRange: Boolean,
    val hasUnboundedOrLaterStart: Boolean
)

data class SalaryBasisNotice(
    val text: String,
    val isWarning: Boolean
)

data class AllowanceEuroEstimate(
    val hourlyRate: Double,
    val eveningEuros: Double,
    val nightEuros: Double,
    val saturdayEuros: Double,
    val sundayEuros: Double,
    val totalAllowanceEuros: Double,
    val basePayEuros: Double,
    val totalGrossEstimateEuros: Double,
    val appliedEntry: SalaryHistoryEntry? = null,
    val paidHolidayMinutes: Int = 0
)

data class ShiftAllowanceSummary(
    val shiftCount: Int,
    val totalMinutes: Int,
    val eveningMinutes: Int,
    val nightMinutes: Int,
    val saturdayMinutes: Int,
    val sundayMinutes: Int,
    val dstAdjustmentMinutes: Int = 0
)

data class VacationPayEstimate(
    val incrementPercent: Double,
    val isCreditYearBasis: Boolean,
    val basisYear: Int? = null,
    val basisMonths: Int,
    val vacationCalendarDays: Int,
    val vacationIncrementEuros: Double?,
    val holidayBonusMode: String,
    val holidayBonusEuros: Double?,
    val holidayBonusUsesCalendarDays: Boolean = false
)

data class PeriodOvertimeEstimate(
    val totalOvertimeMinutes: Int,
    val ot50Minutes: Int,
    val ot100Minutes: Int,
    val thresholdMinutes: Int,
    val isInterruptedPeriod: Boolean,
    val hourlyRate: Double? = null,
    val premiumEuros: Double? = null,
    val totalCashEuros: Double? = null,
    val additionalWorkMinutes: Int = 0,
    val additionalWorkCashEuros: Double? = null,
    val additionalWorkThresholdMinutes: Int = 0,
    val workTimePercent: Int = 100
)

data class RangeWorkTimeSummary(
    val minPercent: Int,
    val maxPercent: Int,
    val averagePercent: Int
) {
    val isMixed: Boolean get() = minPercent != maxPercent
}

data class PaydayPeriodItem(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val payoutDate: LocalDate,
    val isOverridden: Boolean,
    val hourlyBasePayEuros: Double = 0.0,
    val allowanceEuros: Double,
    val compensationEuros: Double,
    val additionalWorkCashEuros: Double,
    val overtimeCashEuros: Double,
    val shiftCount: Int,
    val hasShiftData: Boolean,
    val totalMinutes: Int = 0
) {
    val totalEuros: Double
        get() = hourlyBasePayEuros + allowanceEuros + compensationEuros + additionalWorkCashEuros + overtimeCashEuros
}

data class PaydayPayoutGroup(
    val payoutDate: LocalDate,
    val isMainPayday: Boolean,
    val basePayEuros: Double,
    val workTimePercent: Int,
    val periods: List<PaydayPeriodItem>,
    val vacationIncrementEuros: Double,
    val holidayBonusEuros: Double,
    val grossEuros: Double,
    val netEuros: Double?,
    val deductionPercentLabel: String? = null,
    val fixedMonthlyFeeApplied: Double = 0.0,
    val baseHourlyRate: Double? = null,
    val effectiveHourlyRate: Double? = null,
    val hourlyBoostPercent: Int = 0
)

data class MonthlyPaydayEstimate(
    val targetMonth: YearMonth,
    val payoutRule: String,
    val groups: List<PaydayPayoutGroup>,
    val anyMissingPeriodData: Boolean
)

data class YearlyDeductionEstimate(
    val annualGrossEuros: Double,
    val basePayEuros: Double,
    val extrasAndVacationEuros: Double,
    val taxPercent: Double,
    val taxEuros: Double,
    val includeStatutory: Boolean,
    val statutoryPercent: Double,
    val statutoryEuros: Double,
    val unionMode: String,
    val unionRateOrFixed: Double,
    val unionMonthsCount: Int,
    val unionEuros: Double,
    val totalDeductionsEuros: Double,
    val netEuros: Double,
    val coveredMonths: Int
)

data class WorkTimeHistoryEntry(
    val effectiveFrom: LocalDate,
    val percent: Int
)

data class PeriodWorkPercentMismatch(
    val periodStart: LocalDate,
    val configuredPercent: Int,
    val suggestedPercent: Int,
    val rawEstimatedPercent: Int,
    val expectedMinutes: Int,
    val actualMinutes: Int
)

/**
 * Laskee arvioidut SOTE-TES:n mukaiset haittatyölisätunnit (II luku 11–13 §):
 * - Iltatyö (15 %): klo 18:00–22:00
 * - Yötyö (40 %): klo 22:00–07:00
 * - Lauantaityö (20 %): lauantai klo 06:00–18:00 (paitsi jos päivä on virallinen pyhä)
 * - Sunnuntai- ja arkipyhätyö (100 %): sunnuntait ja viralliset arkipyhät klo 00:00–24:00
 *   sekä lauantai ja arkipyhien aattopäivät (ml. joulu- ja juhannusaatto) klo 18:00–24:00
 */
object ShiftAllowanceHelper {

    const val ARKIPYHA_REDUCTION_MINUTES = 459 // 7 h 39 min (SOTE-TES arkipyhälyhennys)
    const val FULL_PERIOD_REGULAR_MINUTES = 6885 // 114 h 45 min (SOTE-TES / HYVTES 3 vko jaksotyö)
    const val FULL_PERIOD_OT50_CAP_MINUTES = 1080 // 18 h (50 % ylityöraja täydellä 3 vko jaksolla)
    const val INTERRUPTED_OT50_PER_DAY_MINUTES = 120 // 2 h / työpäivä keskeytyneellä jaksolla
    private const val MAX_CACHED_YEARS = 32
    private val officialHolidayCache = ConcurrentHashMap<Int, Set<LocalDate>>()
    private val weekdayHolidayReductionCache = ConcurrentHashMap<Int, Set<LocalDate>>()

    private fun officialHolidaysForYear(year: Int): Set<LocalDate> {
        officialHolidayCache[year]?.let { return it }
        if (officialHolidayCache.size >= MAX_CACHED_YEARS) {
            officialHolidayCache.clear()
        }
        return officialHolidayCache.getOrPut(year) {
            val easter = FinnishHolidays.easterSunday(year)
            val midsummerDay = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val allSaintsDay = LocalDate.of(year, 10, 31)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

            setOf(
                LocalDate.of(year, 1, 1),
                LocalDate.of(year, 1, 6),
                easter.minusDays(2),
                easter,
                easter.plusDays(1),
                LocalDate.of(year, 5, 1),
                easter.plusDays(39),
                easter.plusDays(49),
                midsummerDay,
                allSaintsDay,
                LocalDate.of(year, 12, 6),
                LocalDate.of(year, 12, 25),
                LocalDate.of(year, 12, 26)
            )
        }
    }

    fun isSundayOrOfficialHoliday(date: LocalDate): Boolean {
        return date.dayOfWeek == DayOfWeek.SUNDAY || date in officialHolidaysForYear(date.year)
    }

    fun isEveOfSundayOrHoliday(date: LocalDate): Boolean {
        return date.dayOfWeek == DayOfWeek.SATURDAY || isSundayOrOfficialHoliday(date.plusDays(1))
    }

    fun computeRangeAllowances(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        zone: ZoneId = ZoneId.systemDefault()
    ): ShiftAllowanceSummary {
        var shiftCount = 0
        var totalMin = 0
        var eveningMin = 0
        var nightMin = 0
        var saturdayMin = 0
        var sundayMin = 0
        var dstAdjMin = 0
        val zoneRules = zone.rules

        var d = startDate
        while (!d.isAfter(endDate)) {
            val shifts = dayMap[d]?.shifts.orEmpty()
            for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(shifts)) {
                var countedBundledShift = false
                for (shift in bundled.parts) {
                    val wallDur = ShiftDomainUtils.shiftDurationMinutes(shift.startMinutes, shift.endMinutes)
                    val (startZdt, endZdt) = ShiftDomainUtils.resolveShiftZonedBounds(
                        d,
                        shift.startMinutes,
                        shift.endMinutes,
                        zone
                    )
                    val dur = Duration.between(startZdt, endZdt).toMinutes().toInt()
                    if (dur <= 0) continue
                    if (!countedBundledShift) {
                        shiftCount++
                        countedBundledShift = true
                    }
                    totalMin += dur
                    if (wallDur > 0 && dur != wallDur) {
                        dstAdjMin += (dur - wallDur)
                    }

                    // Käydään vuoro läpi todellisina aikaväleinä pilkkoen keskiyön ja kellojen siirron rajoilta,
                    // jolloin jokaisen välin sisällä kellonaika etenee 1:1 todellisen työajan kanssa.
                    var cur = startZdt
                    while (cur.isBefore(endZdt)) {
                        val curDate = cur.toLocalDate()
                        val nextMidnight = curDate.plusDays(1).atStartOfDay(zone)
                        var segEndZdt = if (nextMidnight.isAfter(cur) && nextMidnight.isBefore(endZdt)) {
                            nextMidnight
                        } else {
                            endZdt
                        }
                        val nextTrans = zoneRules.nextTransition(cur.toInstant())
                        if (nextTrans != null) {
                            val transZdt = nextTrans.instant.atZone(zone)
                            if (transZdt.isAfter(cur) && transZdt.isBefore(segEndZdt)) {
                                segEndZdt = transZdt
                            }
                        }

                        val minsInSeg = Duration.between(cur, segEndZdt).toMinutes().toInt()
                        if (minsInSeg <= 0) break

                        val segStart = cur.hour * 60 + cur.minute
                        val segEnd = (segStart + minsInSeg).coerceAtMost(24 * 60)

                        // Iltatyö 18:00–22:00
                        eveningMin += overlap(segStart, segEnd, 18 * 60, 22 * 60)

                        // Yötyö 00:00–07:00 ja 22:00–24:00
                        nightMin += overlap(segStart, segEnd, 0, 7 * 60)
                        nightMin += overlap(segStart, segEnd, 22 * 60, 24 * 60)

                        // Sunnuntai / pyhä / aatto vs. lauantai
                        if (isSundayOrOfficialHoliday(curDate)) {
                            sundayMin += minsInSeg
                        } else {
                            if (isEveOfSundayOrHoliday(curDate)) {
                                sundayMin += overlap(segStart, segEnd, 18 * 60, 24 * 60)
                            }
                            if (curDate.dayOfWeek == DayOfWeek.SATURDAY) {
                                saturdayMin += overlap(segStart, segEnd, 6 * 60, 18 * 60)
                            }
                        }

                        cur = segEndZdt
                    }
                }
            }
            d = d.plusDays(1)
        }

        return ShiftAllowanceSummary(
            shiftCount = shiftCount,
            totalMinutes = totalMin,
            eveningMinutes = eveningMin,
            nightMinutes = nightMin,
            saturdayMinutes = saturdayMin,
            sundayMinutes = sundayMin,
            dstAdjustmentMinutes = dstAdjMin
        )
    }

    private fun overlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        val s = maxOf(aStart, bStart)
        val e = minOf(aEnd, bEnd)
        return (e - s).coerceAtLeast(0)
    }

    fun formatMinutesAsHoursAndMins(context: Context, minutes: Int): String {
        val en = DemoModeHelper.isEnglish(context)
        val safeMin = minutes.coerceAtLeast(0)
        val h = safeMin / 60
        val m = safeMin % 60
        if (m == 0) return DemoModeHelper.str(context, R.string.dur_h, h)
        val dec = ShiftDomainUtils.formatHoursDecimal(safeMin, en)
        return DemoModeHelper.str(context, R.string.dur_hm_dec, h, m, dec)
    }

    const val SALARY_MODE_MONTHLY = "monthly"
    const val SALARY_MODE_HOURLY = "hourly"
    const val DEFAULT_MONTHLY_DIVISOR = 163

    const val HOLIDAY_BONUS_NONE = "none"
    const val HOLIDAY_BONUS_KT_4 = "kt_4"
    const val HOLIDAY_BONUS_KT_5 = "kt_5"
    const val HOLIDAY_BONUS_KT_6 = "kt_6"
    const val HOLIDAY_BONUS_PRIV_50 = "priv_50"
    const val MAX_VACATION_INCREMENT_PCT = 0.35
    const val DEFAULT_HOLIDAY_BONUS_MONTH = 7
    const val DEFAULT_WORK_TIME_PERCENT = 100
    const val MIN_WORK_TIME_PERCENT = 10
    const val MAX_WORK_TIME_PERCENT = 100
    const val PAYDAY_OFF = 0
    const val DEFAULT_PAYDAY_DAY = 15
    const val PAYDAY_MONTH_END = 32
    const val PAYOUT_RULE_NEXT_MONTH_PAYDAY = "next_month_payday"
    const val PAYOUT_RULE_MONTH_END = "month_end"
    const val PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG = "next_payday_min_lag"
    const val PAYOUT_MIN_PROCESSING_LAG_DAYS = 14L
    const val DEFAULT_STATUTORY_DEDUCTIONS_PERCENT = 8.0
    const val MAX_TAX_PERCENT = 60.0
    const val MAX_STATUTORY_DEDUCTIONS_PERCENT = 20.0
    const val MAX_TOTAL_DEDUCTION_PERCENT = 75.0
    const val MAX_UNION_FEE_PERCENT = 5.0
    const val UNION_FEE_MODE_PERCENT = "percent"
    const val UNION_FEE_MODE_FIXED = "fixed"
    const val MAX_UNION_FEE_FIXED_EUROS = 100.0
    private const val WEEKDAY_MONTHLY_DIVISOR = 21.5

    private const val PREF_ESTIMATES_ENABLED = PrefKeys.ALLOWANCE_ESTIMATES_ENABLED
    private const val PREF_SALARY_MODE = PrefKeys.ALLOWANCE_SALARY_MODE
    private const val PREF_SALARY_VALUE = PrefKeys.ALLOWANCE_SALARY_VALUE
    private const val PREF_MONTHLY_DIVISOR = PrefKeys.ALLOWANCE_MONTHLY_DIVISOR
    private const val PREF_SALARY_HISTORY = PrefKeys.ALLOWANCE_SALARY_HISTORY_JSON
    private const val PREF_HOLIDAY_BONUS_MODE = PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MODE
    private const val PREF_HOLIDAY_BONUS_MONTH = PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MONTH
    private const val PREF_WORK_TIME_PERCENT = PrefKeys.ALLOWANCE_WORK_TIME_PERCENT
    private const val PREF_PERIOD_WORK_PERCENT_JSON = PrefKeys.ALLOWANCE_PERIOD_WORK_PERCENT_JSON
    private const val PREF_WORK_PERCENT_HISTORY_JSON = PrefKeys.ALLOWANCE_WORK_PERCENT_HISTORY_JSON
    private const val PREF_DISMISSED_WORK_PCT_HINTS = PrefKeys.DISMISSED_WORK_PCT_HINT_PERIODS
    private const val PREF_PAYDAY_DAY = PrefKeys.ALLOWANCE_PAYDAY_DAY
    private const val PREF_PAYOUT_RULE = PrefKeys.ALLOWANCE_PAYOUT_RULE
    private const val PREF_PERIOD_PAYOUT_OVERRIDES_JSON = PrefKeys.ALLOWANCE_PERIOD_PAYOUT_OVERRIDES_JSON
    private const val PREF_TAX_PERCENT = PrefKeys.ALLOWANCE_TAX_PERCENT
    private const val PREF_INCLUDE_STATUTORY = PrefKeys.ALLOWANCE_INCLUDE_STATUTORY_DEDUCTIONS
    private const val PREF_STATUTORY_PERCENT = PrefKeys.ALLOWANCE_STATUTORY_DEDUCTIONS_PERCENT
    private const val PREF_UNION_FEE_PERCENT = PrefKeys.ALLOWANCE_UNION_FEE_PERCENT
    private const val PREF_UNION_FEE_MODE = PrefKeys.ALLOWANCE_UNION_FEE_MODE

    private const val RATE_EVENING = 0.15
    private const val RATE_NIGHT = 0.40
    private const val RATE_SATURDAY = 0.20
    private const val RATE_SUNDAY = 1.00

    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)
    @Volatile
    var version: Int = 0
        private set

    private val salaryCacheLock = Any()
    private var cachedHistoryDemo: Boolean? = null
    private var cachedHistoryEntries: List<SalaryHistoryEntry>? = null
    private var cachedPeriodWorkPctDemo: Boolean? = null
    private var cachedPeriodWorkPctMap: Map<LocalDate, Int>? = null
    private var cachedWorkPctHistoryDemo: Boolean? = null
    private var cachedWorkPctHistoryEntries: List<WorkTimeHistoryEntry>? = null
    private var cachedPeriodPayoutOverridesDemo: Boolean? = null
    private var cachedPeriodPayoutOverridesMap: Map<LocalDate, LocalDate>? = null

    fun invalidateSalaryCache() {
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = null
            cachedHistoryEntries = null
            cachedPeriodWorkPctDemo = null
            cachedPeriodWorkPctMap = null
            cachedWorkPctHistoryDemo = null
            cachedWorkPctHistoryEntries = null
            cachedPeriodPayoutOverridesDemo = null
            cachedPeriodPayoutOverridesMap = null
            version++
        }
    }

    private fun prefKey(context: Context, baseKey: String): String =
        ShiftDomainUtils.demoScopedPrefKey(context, baseKey)

    fun clearDemoSalarySettings(context: Context) {
        context.numeronPrefs()
            .edit()
            .remove("demo_$PREF_ESTIMATES_ENABLED")
            .remove("demo_$PREF_SALARY_MODE")
            .remove("demo_$PREF_SALARY_VALUE")
            .remove("demo_$PREF_MONTHLY_DIVISOR")
            .remove("demo_$PREF_SALARY_HISTORY")
            .remove("demo_$PREF_HOLIDAY_BONUS_MODE")
            .remove("demo_$PREF_HOLIDAY_BONUS_MONTH")
            .remove("demo_$PREF_WORK_TIME_PERCENT")
            .remove("demo_$PREF_PERIOD_WORK_PERCENT_JSON")
            .remove("demo_$PREF_WORK_PERCENT_HISTORY_JSON")
            .remove("demo_$PREF_DISMISSED_WORK_PCT_HINTS")
            .remove("demo_$PREF_PAYDAY_DAY")
            .remove("demo_$PREF_PAYOUT_RULE")
            .remove("demo_$PREF_PERIOD_PAYOUT_OVERRIDES_JSON")
            .remove("demo_$PREF_TAX_PERCENT")
            .remove("demo_$PREF_INCLUDE_STATUTORY")
            .remove("demo_$PREF_STATUTORY_PERCENT")
            .remove("demo_$PREF_UNION_FEE_PERCENT")
            .remove("demo_$PREF_UNION_FEE_MODE")
            .apply()
        invalidateSalaryCache()
    }

    fun getSalaryMode(context: Context): String {
        val prefs = context.numeronPrefs()
        val raw = prefs.getString(prefKey(context, PREF_SALARY_MODE), SALARY_MODE_MONTHLY)
        return if (raw == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
    }

    fun getSalaryValue(context: Context): Double {
        val prefs = context.numeronPrefs()
        val raw = prefs.getString(prefKey(context, PREF_SALARY_VALUE), "").orEmpty().trim().replace(",", ".")
        return raw.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: 0.0
    }

    fun getMonthlyDivisor(context: Context): Int {
        val prefs = context.numeronPrefs()
        return prefs.getInt(prefKey(context, PREF_MONTHLY_DIVISOR), DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
    }

    fun normalizeHolidayBonusMode(raw: String?): String = when (raw) {
        HOLIDAY_BONUS_KT_4,
        HOLIDAY_BONUS_KT_5,
        HOLIDAY_BONUS_KT_6,
        HOLIDAY_BONUS_PRIV_50 -> raw
        else -> HOLIDAY_BONUS_NONE
    }

    fun getHolidayBonusMode(context: Context): String {
        val prefs = context.numeronPrefs()
        return normalizeHolidayBonusMode(prefs.getString(prefKey(context, PREF_HOLIDAY_BONUS_MODE), HOLIDAY_BONUS_NONE))
    }

    fun saveHolidayBonusMode(context: Context, mode: String) {
        val safe = normalizeHolidayBonusMode(mode)
        context.numeronPrefs()
            .edit()
            .putString(prefKey(context, PREF_HOLIDAY_BONUS_MODE), safe)
            .apply()
        invalidateSalaryCache()
    }

    fun isSalaryEstimatesEnabled(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        val key = prefKey(context, PREF_ESTIMATES_ENABLED)
        return if (prefs.contains(key)) {
            prefs.getBoolean(key, false)
        } else {
            getSalaryHistory(context).isNotEmpty()
        }
    }

    fun setSalaryEstimatesEnabled(context: Context, enabled: Boolean) {
        context.numeronPrefs()
            .edit()
            .putBoolean(prefKey(context, PREF_ESTIMATES_ENABLED), enabled)
            .apply()
        invalidateSalaryCache()
    }

    fun isSalaryEstimatesActive(context: Context): Boolean =
        isSalaryEstimatesEnabled(context) && getSalaryHistory(context).isNotEmpty()

    fun getCurrentEffectiveSalary(context: Context, today: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        return history.lastOrNull { !it.effectiveFrom.isAfter(today) } ?: history.first()
    }

    fun hasMonthlySalaryForDate(context: Context, date: LocalDate): Boolean {
        val sal = resolveSalaryForDate(context, date) ?: return false
        return sal.mode == SALARY_MODE_MONTHLY && sal.value > 0.0
    }

    fun normalizeHolidayBonusMonth(month: Int): Int = month.coerceIn(1, 12)

    fun getHolidayBonusMonth(context: Context): Int {
        val prefs = context.numeronPrefs()
        return normalizeHolidayBonusMonth(
            prefs.getInt(prefKey(context, PREF_HOLIDAY_BONUS_MONTH), DEFAULT_HOLIDAY_BONUS_MONTH)
        )
    }

    fun saveHolidayBonusMonth(context: Context, month: Int) {
        context.numeronPrefs()
            .edit()
            .putInt(prefKey(context, PREF_HOLIDAY_BONUS_MONTH), normalizeHolidayBonusMonth(month))
            .apply()
        invalidateSalaryCache()
    }

    fun isHolidayBonusPayoutMonth(context: Context, ym: YearMonth): Boolean {
        if (!isSalaryEstimatesActive(context)) return false
        if (getHolidayBonusMode(context) == HOLIDAY_BONUS_NONE) return false
        if (ym.monthValue != getHolidayBonusMonth(context)) return false
        return hasMonthlySalaryForDate(context, ym.atEndOfMonth())
    }

    fun formatSettingsSummary(context: Context): String {
        val en = DemoModeHelper.isEnglish(context)
        if (!isSalaryEstimatesEnabled(context)) {
            return DemoModeHelper.str(context, R.string.salary_settings_status_off)
        }
        val entry = getCurrentEffectiveSalary(context)
            ?: return DemoModeHelper.str(context, R.string.salary_settings_status_empty)
        val parts = ArrayList<String>(4)
        if (entry.mode == SALARY_MODE_HOURLY) {
            parts.add("${formatEuros(entry.value, en)}/h")
        } else {
            parts.add("${formatEuros(entry.value, en)}/${if (en) "mo" else "kk"}")
            val workPct = getDefaultWorkTimePercent(context)
            if (workPct < 100) parts.add("$workPct %")
            val bonusMode = getHolidayBonusMode(context)
            if (bonusMode != HOLIDAY_BONUS_NONE) {
                val monthIdx = (getHolidayBonusMonth(context) - 1).coerceIn(0, 11)
                val monthShort = DemoModeHelper.strArray(context, R.array.months_short)
                    .getOrElse(monthIdx) { (monthIdx + 1).toString() }
                val bonusTag = when (bonusMode) {
                    HOLIDAY_BONUS_KT_4 -> "4 %"
                    HOLIDAY_BONUS_KT_5 -> "5 %"
                    HOLIDAY_BONUS_KT_6 -> "6 %"
                    HOLIDAY_BONUS_PRIV_50 -> "50 %"
                    else -> ""
                }
                if (bonusTag.isNotEmpty()) {
                    parts.add("${DemoModeHelper.str(context, R.string.month_bonus_badge_short)} $bonusTag ($monthShort)")
                }
            }
        }
        val taxPct = getTaxPercent(context)
        if (taxPct != null) {
            val pctStr = ShiftDomainUtils.formatDecimal(taxPct, en, 1)
            parts.add(DemoModeHelper.str(context, R.string.salary_tax_summary_tag, pctStr))
            val unionPct = getUnionFeePercent(context)
            val unionFixed = getUnionFeeFixedMonthlyEuros(context)
            if (unionPct > 0.0) {
                val uStr = ShiftDomainUtils.formatDecimal(unionPct, en, 1)
                parts.add(DemoModeHelper.str(context, R.string.salary_union_summary_tag, uStr))
            } else if (unionFixed > 0.0) {
                val uStr = "${formatEuros(unionFixed, en)}/${if (en) "mo" else "kk"}"
                parts.add(DemoModeHelper.str(context, R.string.salary_union_summary_fixed_tag, uStr))
            }
        }
        val paydayDay = getPaydayDay(context)
        if (paydayDay > PAYDAY_OFF) {
            parts.add(formatPaydayDayLabel(context, paydayDay))
        }
        return parts.joinToString(" • ")
    }

    fun getTaxPercent(context: Context): Double? {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_TAX_PERCENT), "")
            .orEmpty()
            .trim()
            .replace(",", ".")
        val v = raw.toDoubleOrNull() ?: return null
        return if (v.isFinite() && v > 0.0) v.coerceIn(0.1, MAX_TAX_PERCENT) else null
    }

    fun isIncludeStatutoryDeductions(context: Context): Boolean =
        context.numeronPrefs().getBoolean(prefKey(context, PREF_INCLUDE_STATUTORY), true)

    fun getStatutoryDeductionsPercent(context: Context): Double {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_STATUTORY_PERCENT), "")
            .orEmpty()
            .trim()
            .replace(",", ".")
        val v = raw.toDoubleOrNull()
        return if (v != null && v.isFinite() && v >= 0.0) {
            v.coerceIn(0.0, MAX_STATUTORY_DEDUCTIONS_PERCENT)
        } else {
            DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
        }
    }

    fun getUnionFeeMode(context: Context): String {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_UNION_FEE_MODE), UNION_FEE_MODE_PERCENT)
        return if (raw == UNION_FEE_MODE_FIXED) UNION_FEE_MODE_FIXED else UNION_FEE_MODE_PERCENT
    }

    fun getUnionFeeRawValue(context: Context): Double {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_UNION_FEE_PERCENT), "")
            .orEmpty()
            .trim()
            .replace(",", ".")
        val v = raw.toDoubleOrNull() ?: return 0.0
        if (!v.isFinite() || v <= 0.0) return 0.0
        val maxVal = if (getUnionFeeMode(context) == UNION_FEE_MODE_FIXED) {
            MAX_UNION_FEE_FIXED_EUROS
        } else {
            MAX_UNION_FEE_PERCENT
        }
        return v.coerceIn(0.0, maxVal)
    }

    fun getUnionFeePercent(context: Context): Double {
        if (getUnionFeeMode(context) != UNION_FEE_MODE_PERCENT) return 0.0
        return getUnionFeeRawValue(context).coerceIn(0.0, MAX_UNION_FEE_PERCENT)
    }

    fun getUnionFeeFixedMonthlyEuros(context: Context): Double {
        if (getUnionFeeMode(context) != UNION_FEE_MODE_FIXED) return 0.0
        return getUnionFeeRawValue(context).coerceIn(0.0, MAX_UNION_FEE_FIXED_EUROS)
    }

    fun saveTaxSettings(
        context: Context,
        taxPercent: Double?,
        includeStatutory: Boolean,
        statutoryPercent: Double = DEFAULT_STATUTORY_DEDUCTIONS_PERCENT,
        unionFeePercent: Double = 0.0,
        unionFeeMode: String = UNION_FEE_MODE_PERCENT
    ) {
        val editor = context.numeronPrefs().edit()
        val kTax = prefKey(context, PREF_TAX_PERCENT)
        val kInc = prefKey(context, PREF_INCLUDE_STATUTORY)
        val kStat = prefKey(context, PREF_STATUTORY_PERCENT)
        val kUnion = prefKey(context, PREF_UNION_FEE_PERCENT)
        val kUnionMode = prefKey(context, PREF_UNION_FEE_MODE)
        val safeMode = if (unionFeeMode == UNION_FEE_MODE_FIXED) UNION_FEE_MODE_FIXED else UNION_FEE_MODE_PERCENT
        if (taxPercent != null && taxPercent.isFinite() && taxPercent > 0.0) {
            val safeTax = taxPercent.coerceIn(0.1, MAX_TAX_PERCENT)
            val safeStat = statutoryPercent.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceIn(0.0, MAX_STATUTORY_DEDUCTIONS_PERCENT)
                ?: DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
            val maxUnion = if (safeMode == UNION_FEE_MODE_FIXED) MAX_UNION_FEE_FIXED_EUROS else MAX_UNION_FEE_PERCENT
            val safeUnion = unionFeePercent.takeIf { it.isFinite() && it > 0.0 }
                ?.coerceIn(0.0, maxUnion)
                ?: 0.0
            editor.putString(kTax, String.format(Locale.US, "%.2f", safeTax))
            editor.putBoolean(kInc, includeStatutory)
            editor.putString(kStat, String.format(Locale.US, "%.2f", safeStat))
            if (safeUnion > 0.0) {
                editor.putString(kUnion, String.format(Locale.US, "%.2f", safeUnion))
                editor.putString(kUnionMode, safeMode)
            } else {
                editor.remove(kUnion)
                editor.remove(kUnionMode)
            }
        } else {
            editor.remove(kTax)
            editor.remove(kInc)
            editor.remove(kStat)
            editor.remove(kUnion)
            editor.remove(kUnionMode)
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun getTotalDeductionPercent(context: Context): Double? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val taxPct = getTaxPercent(context) ?: return null
        val extra = if (isIncludeStatutoryDeductions(context)) getStatutoryDeductionsPercent(context) else 0.0
        val unionPct = getUnionFeePercent(context)
        return (taxPct + extra + unionPct).coerceIn(0.1, MAX_TOTAL_DEDUCTION_PERCENT)
    }

    internal fun computeNetEuros(grossEuros: Double, totalDeductionPercent: Double): Double {
        if (!grossEuros.isFinite() || grossEuros <= 0.0) return 0.0
        val safeDed = totalDeductionPercent.takeIf { it.isFinite() }
            ?.coerceIn(0.0, MAX_TOTAL_DEDUCTION_PERCENT)
            ?: 0.0
        return (grossEuros * (1.0 - safeDed / 100.0)).coerceAtLeast(0.0)
    }

    fun estimateNetEuros(context: Context, grossEuros: Double): Double? {
        val totalDed = getTotalDeductionPercent(context) ?: return null
        return computeNetEuros(grossEuros, totalDed)
    }

    internal fun computeMonthlyNetEuros(
        grossEuros: Double,
        totalDeductionPercent: Double,
        fixedMonthlyDeductionEuros: Double = 0.0
    ): Double {
        val afterPct = computeNetEuros(grossEuros, totalDeductionPercent)
        val safeFixed = fixedMonthlyDeductionEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        return (afterPct - safeFixed).coerceAtLeast(0.0)
    }

    fun estimateMonthlyNetEuros(context: Context, grossEuros: Double): Double? {
        val totalDed = getTotalDeductionPercent(context) ?: return null
        val fixedUnion = getUnionFeeFixedMonthlyEuros(context)
        return computeMonthlyNetEuros(grossEuros, totalDed, fixedUnion)
    }

    internal fun computeYearlyDeductionEstimatePure(
        basePayEuros: Double,
        extrasAndVacationEuros: Double,
        taxPercent: Double,
        includeStatutory: Boolean,
        statutoryPercent: Double,
        unionMode: String,
        unionRateOrFixed: Double,
        activeMonthsCount: Int,
        coveredMonths: Int
    ): YearlyDeductionEstimate? {
        val safeBase = basePayEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val safeExtras = extrasAndVacationEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val gross = safeBase + safeExtras
        if (gross <= 0.0 || !taxPercent.isFinite() || taxPercent <= 0.0) return null

        val safeTaxPct = taxPercent.coerceIn(0.1, MAX_TAX_PERCENT)
        val safeStatPct = if (includeStatutory) {
            statutoryPercent.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceIn(0.0, MAX_STATUTORY_DEDUCTIONS_PERCENT)
                ?: DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
        } else {
            0.0
        }
        val safeMode = if (unionMode == UNION_FEE_MODE_FIXED) UNION_FEE_MODE_FIXED else UNION_FEE_MODE_PERCENT
        val safeMonths = activeMonthsCount.coerceIn(0, 12)
        val safeUnionVal = if (unionRateOrFixed.isFinite() && unionRateOrFixed > 0.0) {
            val maxU = if (safeMode == UNION_FEE_MODE_FIXED) MAX_UNION_FEE_FIXED_EUROS else MAX_UNION_FEE_PERCENT
            unionRateOrFixed.coerceIn(0.0, maxU)
        } else {
            0.0
        }

        val taxEur = gross * (safeTaxPct / 100.0)
        val statEur = gross * (safeStatPct / 100.0)
        val unionEur = if (safeMode == UNION_FEE_MODE_FIXED) {
            safeUnionVal * safeMonths.toDouble()
        } else {
            gross * (safeUnionVal / 100.0)
        }
        val rawTotal = taxEur + statEur + unionEur
        val clampedTotal = rawTotal.coerceIn(0.0, gross)
        val netEur = (gross - clampedTotal).coerceAtLeast(0.0)

        return YearlyDeductionEstimate(
            annualGrossEuros = gross,
            basePayEuros = safeBase,
            extrasAndVacationEuros = safeExtras,
            taxPercent = safeTaxPct,
            taxEuros = taxEur,
            includeStatutory = includeStatutory && safeStatPct > 0.0,
            statutoryPercent = safeStatPct,
            statutoryEuros = statEur,
            unionMode = safeMode,
            unionRateOrFixed = safeUnionVal,
            unionMonthsCount = if (safeMode == UNION_FEE_MODE_FIXED) safeMonths else 0,
            unionEuros = unionEur,
            totalDeductionsEuros = clampedTotal,
            netEuros = netEur,
            coveredMonths = coveredMonths.coerceIn(0, 12)
        )
    }

    fun formatDeductionPercentCompact(context: Context): String? {
        val totalDed = getTotalDeductionPercent(context) ?: return null
        val en = DemoModeHelper.isEnglish(context)
        return ShiftDomainUtils.formatDecimal(totalDed, en, 1)
    }

    fun getPaydayDay(context: Context): Int =
        context.numeronPrefs()
            .getInt(prefKey(context, PREF_PAYDAY_DAY), PAYDAY_OFF)
            .coerceIn(PAYDAY_OFF, PAYDAY_MONTH_END)

    fun isPaydayConfigured(context: Context): Boolean = getPaydayDay(context) > PAYDAY_OFF

    fun getPayoutRule(context: Context): String {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_PAYOUT_RULE), PAYOUT_RULE_NEXT_MONTH_PAYDAY)
        return when (raw) {
            PAYOUT_RULE_MONTH_END,
            PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG -> raw
            else -> PAYOUT_RULE_NEXT_MONTH_PAYDAY
        }
    }

    fun savePaydaySettings(
        context: Context,
        paydayDay: Int,
        payoutRule: String = PAYOUT_RULE_NEXT_MONTH_PAYDAY
    ) {
        val safeDay = paydayDay.coerceIn(PAYDAY_OFF, PAYDAY_MONTH_END)
        val safeRule = when (payoutRule) {
            PAYOUT_RULE_MONTH_END,
            PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG -> payoutRule
            else -> PAYOUT_RULE_NEXT_MONTH_PAYDAY
        }
        val editor = context.numeronPrefs().edit()
        val kDay = prefKey(context, PREF_PAYDAY_DAY)
        val kRule = prefKey(context, PREF_PAYOUT_RULE)
        if (safeDay <= PAYDAY_OFF) {
            editor.remove(kDay)
            editor.remove(kRule)
        } else {
            editor.putInt(kDay, safeDay)
            editor.putString(kRule, safeRule)
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun getPeriodPayoutOverrides(context: Context): Map<LocalDate, LocalDate> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedPeriodPayoutOverridesMap
            if (cached != null && cachedPeriodPayoutOverridesDemo == demo) {
                return cached
            }
        }
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_PERIOD_PAYOUT_OVERRIDES_JSON), "")
            .orEmpty()
            .trim()
        val parsed = LinkedHashMap<LocalDate, LocalDate>()
        if (raw.startsWith("{")) {
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val pStart = try { LocalDate.parse(k) } catch (_: Exception) { continue }
                    val pDate = try { LocalDate.parse(obj.optString(k, "")) } catch (_: Exception) { continue }
                    parsed[pStart] = pDate
                }
            } catch (_: Exception) {
            }
        }
        synchronized(salaryCacheLock) {
            cachedPeriodPayoutOverridesDemo = demo
            cachedPeriodPayoutOverridesMap = parsed
        }
        return parsed
    }

    fun getPeriodPayoutOverride(context: Context, periodStart: LocalDate): LocalDate? =
        getPeriodPayoutOverrides(context)[periodStart]

    fun savePeriodPayoutOverride(context: Context, periodStart: LocalDate, payoutDate: LocalDate?) {
        val current = LinkedHashMap(getPeriodPayoutOverrides(context))
        if (payoutDate == null) {
            current.remove(periodStart)
        } else {
            current[periodStart] = payoutDate
        }
        val key = prefKey(context, PREF_PERIOD_PAYOUT_OVERRIDES_JSON)
        val editor = context.numeronPrefs().edit()
        if (current.isEmpty()) {
            editor.remove(key)
        } else {
            val obj = JSONObject()
            for ((k, v) in current.entries.sortedBy { it.key }) {
                obj.put(k.toString(), v.toString())
            }
            editor.putString(key, obj.toString())
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun clearPeriodPayoutOverrides(context: Context) {
        context.numeronPrefs()
            .edit()
            .remove(prefKey(context, PREF_PERIOD_PAYOUT_OVERRIDES_JSON))
            .apply()
        invalidateSalaryCache()
    }

    /**
     * Palauttaa annetun päivän tai sitä edeltävän suomalaisen pankkipäivän
     * (huomioi viikonloput, viralliset arkipyhät sekä juhannus- ja jouluaaton).
     */
    internal fun resolveBusinessDayOnOrBefore(date: LocalDate): LocalDate {
        var d = date
        var guard = 0
        while (guard < 14 &&
            (d.dayOfWeek == DayOfWeek.SATURDAY ||
                d.dayOfWeek == DayOfWeek.SUNDAY ||
                isWeekdayHolidayReductionDate(d))
        ) {
            d = d.minusDays(1)
            guard++
        }
        return d
    }

    internal fun resolvePaydayForMonth(ym: YearMonth, paydayDay: Int): LocalDate? {
        if (paydayDay <= PAYDAY_OFF) return null
        val target = if (paydayDay >= PAYDAY_MONTH_END) {
            ym.atEndOfMonth()
        } else {
            ym.atDay(paydayDay.coerceIn(1, ym.lengthOfMonth()))
        }
        return resolveBusinessDayOnOrBefore(target)
    }

    internal fun resolvePeriodPayoutDatePure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        paydayDay: Int,
        payoutRule: String,
        overrides: Map<LocalDate, LocalDate> = emptyMap()
    ): LocalDate? {
        if (paydayDay <= PAYDAY_OFF) return null
        overrides[periodStart]?.let { return it }
        return when (payoutRule) {
            PAYOUT_RULE_MONTH_END -> {
                val earliest = periodEnd.plusDays(PAYOUT_MIN_PROCESSING_LAG_DAYS)
                val ym = YearMonth.from(earliest)
                val cand = resolveBusinessDayOnOrBefore(ym.atEndOfMonth())
                if (cand.isBefore(earliest)) {
                    resolveBusinessDayOnOrBefore(ym.plusMonths(1).atEndOfMonth())
                } else {
                    cand
                }
            }
            PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG -> {
                val earliest = periodEnd.plusDays(PAYOUT_MIN_PROCESSING_LAG_DAYS)
                var ym = YearMonth.from(earliest)
                var cand = resolvePaydayForMonth(ym, paydayDay) ?: return null
                var step = 0
                while (cand.isBefore(earliest) && step < 4) {
                    ym = ym.plusMonths(1)
                    cand = resolvePaydayForMonth(ym, paydayDay) ?: return null
                    step++
                }
                cand
            }
            else -> {
                val nextYm = YearMonth.from(periodEnd).plusMonths(1)
                resolvePaydayForMonth(nextYm, paydayDay)
            }
        }
    }

    fun resolvePeriodPayoutDate(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): LocalDate? {
        val paydayDay = getPaydayDay(context)
        if (paydayDay <= PAYDAY_OFF) return null
        return resolvePeriodPayoutDatePure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            paydayDay = paydayDay,
            payoutRule = getPayoutRule(context),
            overrides = getPeriodPayoutOverrides(context)
        )
    }

    internal fun findPeriodsPaidInMonthPure(
        targetYm: YearMonth,
        anchorMonday: LocalDate,
        paydayDay: Int,
        payoutRule: String,
        overrides: Map<LocalDate, LocalDate> = emptyMap()
    ): List<Pair<LocalDate, LocalDate>> {
        if (paydayDay <= PAYDAY_OFF) return emptyList()
        val result = ArrayList<Pair<LocalDate, LocalDate>>(3)
        val seen = HashSet<LocalDate>()
        var pStart = ShiftDomainUtils.resolvePeriodRange(targetYm.minusMonths(3).atDay(1), anchorMonday).start
        val scanLimit = targetYm.atEndOfMonth()
        while (!pStart.isAfter(scanLimit)) {
            val pEnd = pStart.plusDays(20)
            val pDate = resolvePeriodPayoutDatePure(pStart, pEnd, paydayDay, payoutRule, overrides)
            if (pDate != null && YearMonth.from(pDate) == targetYm && seen.add(pStart)) {
                result.add(pStart to pEnd)
            }
            pStart = pStart.plusDays(21)
        }
        // Lisätään myös mahdolliset kauempaa juuri tälle kuulle siirretyt poikkeusjaksot
        for ((ovStart, ovDate) in overrides) {
            if (YearMonth.from(ovDate) == targetYm && seen.add(ovStart)) {
                result.add(ovStart to ovStart.plusDays(20))
            }
        }
        result.sortBy { it.first }
        return result
    }

    /**
     * Selvittää aikavälillä (esim. kalenterikuukausi) ansaittujen lisien arvioidut maksupäivät
     * 3 viikon jaksojen maksuaikataulun ja jaksokohtaisten poikkeusten perusteella.
     * Jos dayMap annetaan, mukana näytetään vain jaksot joilla on lisätunteja tai korvauksia
     * kyseisen aikavälin sisällä.
     */
    internal fun resolveAllowancePayoutDatesPure(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        anchorMonday: LocalDate,
        paydayDay: Int,
        payoutRule: String,
        overrides: Map<LocalDate, LocalDate> = emptyMap(),
        dayMap: Map<LocalDate, CalendarDisplayDay>? = null,
        extraCompDates: Set<LocalDate> = emptySet(),
        zone: ZoneId = ZoneId.systemDefault()
    ): List<LocalDate> {
        if (paydayDay <= PAYDAY_OFF || rangeEnd.isBefore(rangeStart)) return emptyList()
        val overlapping = ArrayList<Pair<LocalDate, LocalDate>>(4)
        var pStart = ShiftDomainUtils.resolvePeriodRange(rangeStart, anchorMonday).start
        while (!pStart.isAfter(rangeEnd)) {
            val pEnd = pStart.plusDays(20)
            overlapping.add(pStart to pEnd)
            pStart = pStart.plusDays(21)
        }
        val active = if (dayMap != null) {
            overlapping.filter { (ps, pe) ->
                val subStart = if (ps.isBefore(rangeStart)) rangeStart else ps
                val subEnd = if (pe.isAfter(rangeEnd)) rangeEnd else pe
                val subSummary = computeRangeAllowances(subStart, subEnd, dayMap, zone)
                val hasAllow = subSummary.eveningMinutes > 0 ||
                    subSummary.nightMinutes > 0 ||
                    subSummary.saturdayMinutes > 0 ||
                    subSummary.sundayMinutes > 0
                val hasComp = extraCompDates.any { !it.isBefore(subStart) && !it.isAfter(subEnd) }
                hasAllow || hasComp
            }
        } else {
            overlapping
        }
        val dates = ArrayList<LocalDate>(active.size)
        for ((ps, pe) in active) {
            val pd = resolvePeriodPayoutDatePure(ps, pe, paydayDay, payoutRule, overrides)
            if (pd != null && pd !in dates) {
                dates.add(pd)
            }
        }
        dates.sort()
        return dates
    }

    fun resolveAllowancePayoutDatesForRange(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>? = null
    ): List<LocalDate> {
        val paydayDay = getPaydayDay(context)
        if (paydayDay <= PAYDAY_OFF) return emptyList()
        val compDates = if (dayMap != null) {
            DayNotesManager.getCompensationsInRange(context, rangeStart, rangeEnd).keys
        } else {
            emptySet()
        }
        return resolveAllowancePayoutDatesPure(
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context),
            paydayDay = paydayDay,
            payoutRule = getPayoutRule(context),
            overrides = getPeriodPayoutOverrides(context),
            dayMap = dayMap,
            extraCompDates = compDates
        )
    }

    fun formatPaydayDayLabel(context: Context, paydayDay: Int): String = when {
        paydayDay <= PAYDAY_OFF -> DemoModeHelper.str(context, R.string.payday_opt_off)
        paydayDay >= PAYDAY_MONTH_END -> DemoModeHelper.str(context, R.string.payday_opt_month_end)
        else -> DemoModeHelper.str(context, R.string.payday_opt_day_n, paydayDay)
    }

    /**
     * Laskee kuukauden arvioidut palkanmaksut (pääpalkka + mahdolliset erilliset lisäajot)
     * huomioiden kuluvan kuukauden kiinteän palkan, maksuvuorossa olevien 3 viikon jaksojen
     * lisät/ylityöt/kertakorvaukset sekä lomapalkan lisäyksen ja lomarahan.
     */
    fun computeMonthlyPaydayEstimate(
        context: Context,
        targetYm: YearMonth,
        initialDayMap: Map<LocalDate, CalendarDisplayDay>,
        vacEst: VacationPayEstimate? = null,
        vacDaysCount: Int = 0,
        isBonusPayoutMonth: Boolean = false,
        initialLoadedMonths: Set<String>? = null
    ): MonthlyPaydayEstimate? {
        if (!isSalaryEstimatesActive(context)) return null
        val paydayDay = getPaydayDay(context)
        if (paydayDay <= PAYDAY_OFF) return null
        val mainPayday = resolvePaydayForMonth(targetYm, paydayDay) ?: return null
        val payoutRule = getPayoutRule(context)
        val overrides = getPeriodPayoutOverrides(context)
        val anchor = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val periods = findPeriodsPaidInMonthPure(targetYm, anchor, paydayDay, payoutRule, overrides)

        val mergedDays = LinkedHashMap<LocalDate, CalendarDisplayDay>(initialDayMap.size + 64)
        val loadedMonths = HashSet<String>()
        if (initialLoadedMonths != null) {
            loadedMonths.addAll(initialLoadedMonths)
        } else {
            val initialCountsByYm = HashMap<YearMonth, Int>()
            for (d in initialDayMap.keys) {
                val ym = YearMonth.from(d)
                initialCountsByYm[ym] = (initialCountsByYm[ym] ?: 0) + 1
            }
            for ((ym, cnt) in initialCountsByYm) {
                if (cnt >= ym.lengthOfMonth()) {
                    loadedMonths.add(ym.toString())
                }
            }
        }
        val neededMonths = LinkedHashSet<YearMonth>()
        for ((ps, pe) in periods) {
            neededMonths.add(YearMonth.from(ps))
            neededMonths.add(YearMonth.from(pe))
        }
        val missingMonths = neededMonths.filter { it.toString() !in loadedMonths }
        if (missingMonths.isNotEmpty()) {
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
            val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
            for (ym in missingMonths) {
                val res = YearDataLoader.loadMonthDetailed(context, ym.year, ym.monthValue, isDemo, demoLazy, fallbackLazy)
                if (res.data != null && res.data.days.isNotEmpty()) {
                    mergedDays.putAll(res.data.days)
                }
                if (res.hasPrimarySource || (res.data != null && res.data.days.isNotEmpty())) {
                    loadedMonths.add(ym.toString())
                }
            }
        }
        mergedDays.putAll(initialDayMap)

        val monthSalary = resolveSalaryForDate(context, targetYm.atEndOfMonth())
        val monthlySalaryValue = monthSalary
            ?.takeIf { it.mode == SALARY_MODE_MONTHLY && it.value > 0.0 }
            ?.value
        val isMonthlySalary = monthlySalaryValue != null
        val monthWorkFactor = if (isMonthlySalary) resolveMonthAverageWorkTimeFactor(context, targetYm) else 1.0
        val monthWorkPct = Math.round(monthWorkFactor * 100.0).toInt().coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val basePay = if (monthlySalaryValue != null) monthlySalaryValue * monthWorkFactor else 0.0
        val vacInc = if (isMonthlySalary && vacDaysCount > 0) (vacEst?.vacationIncrementEuros ?: 0.0).coerceAtLeast(0.0) else 0.0
        val bonusEur = if (isMonthlySalary && isBonusPayoutMonth) (vacEst?.holidayBonusEuros ?: 0.0).coerceAtLeast(0.0) else 0.0

        val byDate = LinkedHashMap<LocalDate, MutableList<PaydayPeriodItem>>()
        if (basePay > 0.0 || vacInc > 0.0 || bonusEur > 0.0) {
            byDate[mainPayday] = ArrayList()
        }

        var anyMissingData = false
        for ((pStart, pEnd) in periods) {
            val pDate = resolvePeriodPayoutDatePure(pStart, pEnd, paydayDay, payoutRule, overrides) ?: mainPayday
            val hasStartMo = YearMonth.from(pStart).toString() in loadedMonths
            val hasEndMo = YearMonth.from(pEnd).toString() in loadedMonths
            val pSummary = computeRangeAllowances(pStart, pEnd, mergedDays)
            val hasData = hasStartMo || hasEndMo || pSummary.shiftCount > 0
            if (!hasStartMo || !hasEndMo) anyMissingData = true

            val pEuro = if (pSummary.shiftCount > 0) {
                computeRangeEuroEstimate(
                    context = context,
                    startDate = pStart,
                    endDate = pEnd,
                    dayMap = mergedDays,
                    precomputedSummary = pSummary
                )
            } else {
                null
            }
            val pComps = DayNotesManager.getCompensationsInRange(context, pStart, pEnd).values.sumOf { it.amountEuros }
            val pWorkPct = resolveWorkTimePercentForPeriod(context, pStart)
            val pBal = PeriodBalanceManager.computePeriodBalance(
                context = context,
                periodStart = pStart,
                periodEnd = pEnd,
                combinedDayMap = mergedDays,
                availableMonths = loadedMonths
            )
            val pOt = if (pSummary.shiftCount > 0) {
                computePeriodOvertimeEstimate(
                    periodStart = pStart,
                    periodEnd = pEnd,
                    totalWorkedMinutes = pSummary.totalMinutes,
                    dayMap = mergedDays,
                    periodBalance = pBal,
                    hourlyRate = pEuro?.hourlyRate,
                    workTimePercent = pWorkPct
                )
            } else {
                null
            }
            val hourlyBase = if (pEuro?.appliedEntry?.mode == SALARY_MODE_HOURLY) pEuro.basePayEuros else 0.0
            val item = PaydayPeriodItem(
                periodStart = pStart,
                periodEnd = pEnd,
                payoutDate = pDate,
                isOverridden = overrides.containsKey(pStart),
                hourlyBasePayEuros = hourlyBase,
                allowanceEuros = pEuro?.totalAllowanceEuros ?: 0.0,
                compensationEuros = pComps,
                additionalWorkCashEuros = pOt?.additionalWorkCashEuros ?: 0.0,
                overtimeCashEuros = pOt?.totalCashEuros ?: 0.0,
                shiftCount = pSummary.shiftCount,
                hasShiftData = hasData,
                totalMinutes = pSummary.totalMinutes
            )
            byDate.getOrPut(pDate) { ArrayList() }.add(item)
        }

        val groups = ArrayList<PaydayPayoutGroup>(byDate.size)
        for ((pDate, pItems) in byDate.toSortedMap()) {
            val isMain = (pDate == mainPayday)
            val grpBase = if (isMain) basePay else 0.0
            val grpVac = if (isMain) vacInc else 0.0
            val grpBonus = if (isMain) bonusEur else 0.0
            val grpGross = grpBase + pItems.sumOf { it.totalEuros } + grpVac + grpBonus
            if (grpGross <= 0.0 && pItems.isEmpty()) continue
            val fixedUnion = if (isMain) getUnionFeeFixedMonthlyEuros(context) else 0.0
            val grpNet = if (grpGross > 0.0) {
                if (isMain) estimateMonthlyNetEuros(context, grpGross) else estimateNetEuros(context, grpGross)
            } else {
                null
            }
            val dedLabel = if (grpNet != null) formatDeductionPercentCompact(context) else null
            val periodsWorkedMins = pItems.sumOf { it.totalMinutes }
            var grpBaseHourly: Double? = null
            var grpEffHourly: Double? = null
            var grpBoostPct = 0
            if (isMain && grpBase > 0.0 && monthSalary != null) {
                val baseH = entryHourlyRate(monthSalary)
                if (baseH > 0.0 && periodsWorkedMins > 0) {
                    val workedH = periodsWorkedMins / 60.0
                    val regularExtras = pItems.sumOf { it.allowanceEuros + it.compensationEuros }
                    val effH = baseH + (regularExtras / workedH)
                    grpBaseHourly = baseH
                    grpEffHourly = effH
                    grpBoostPct = Math.round(((effH - baseH) / baseH) * 100.0).toInt().coerceAtLeast(0)
                }
            } else if (grpBase <= 0.0) {
                val hourlyItems = pItems.filter { it.hourlyBasePayEuros > 0.0 && it.totalMinutes > 0 }
                val hourlyWorkedMins = hourlyItems.sumOf { it.totalMinutes }
                if (hourlyWorkedMins > 0) {
                    val workedH = hourlyWorkedMins / 60.0
                    val hourlyBaseSum = hourlyItems.sumOf { it.hourlyBasePayEuros }
                    val hourlyExtrasSum = hourlyItems.sumOf { it.allowanceEuros + it.compensationEuros }
                    val baseH = hourlyBaseSum / workedH
                    val effH = baseH + (hourlyExtrasSum / workedH)
                    if (baseH > 0.0) {
                        grpBaseHourly = baseH
                        grpEffHourly = effH
                        grpBoostPct = Math.round(((effH - baseH) / baseH) * 100.0).toInt().coerceAtLeast(0)
                    }
                }
            }
            groups.add(
                PaydayPayoutGroup(
                    payoutDate = pDate,
                    isMainPayday = isMain,
                    basePayEuros = grpBase,
                    workTimePercent = monthWorkPct,
                    periods = pItems,
                    vacationIncrementEuros = grpVac,
                    holidayBonusEuros = grpBonus,
                    grossEuros = grpGross,
                    netEuros = grpNet,
                    deductionPercentLabel = dedLabel,
                    fixedMonthlyFeeApplied = if (grpNet != null) fixedUnion else 0.0,
                    baseHourlyRate = grpBaseHourly,
                    effectiveHourlyRate = grpEffHourly,
                    hourlyBoostPercent = grpBoostPct
                )
            )
        }
        if (groups.isEmpty()) return null
        return MonthlyPaydayEstimate(
            targetMonth = targetYm,
            payoutRule = payoutRule,
            groups = groups,
            anyMissingPeriodData = anyMissingData
        )
    }

    private fun getStoredDefaultWorkTimePercentRaw(context: Context): Int {
        val prefs = context.numeronPrefs()
        return prefs.getInt(prefKey(context, PREF_WORK_TIME_PERCENT), DEFAULT_WORK_TIME_PERCENT)
            .coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
    }

    fun getWorkTimeHistory(context: Context): List<WorkTimeHistoryEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedWorkPctHistoryEntries
            if (cached != null && cachedWorkPctHistoryDemo == demo) {
                return cached
            }
        }
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON), "")
            .orEmpty()
            .trim()
        val parsed = ArrayList<WorkTimeHistoryEntry>()
        if (raw.startsWith("[")) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val effStr = obj.optString("effectiveFrom", "").trim()
                    val effDate = try { LocalDate.parse(effStr) } catch (_: Exception) { continue }
                    val pct = obj.optInt("percent", -1)
                    if (pct in MIN_WORK_TIME_PERCENT..MAX_WORK_TIME_PERCENT) {
                        parsed.add(WorkTimeHistoryEntry(effDate, pct))
                    }
                }
            } catch (_: Exception) {
            }
        }
        val sorted = parsed.sortedBy { it.effectiveFrom }
        synchronized(salaryCacheLock) {
            cachedWorkPctHistoryDemo = demo
            cachedWorkPctHistoryEntries = sorted
        }
        return sorted
    }

    private fun serializeWorkTimeHistory(entries: List<WorkTimeHistoryEntry>): String {
        val arr = JSONArray()
        for (e in entries.sortedBy { it.effectiveFrom }) {
            arr.put(
                JSONObject().apply {
                    put("effectiveFrom", e.effectiveFrom.toString())
                    put("percent", e.percent)
                }
            )
        }
        return arr.toString()
    }

    private fun resolveBasePercentFromHistory(
        history: List<WorkTimeHistoryEntry>,
        fallbackDefault: Int,
        date: LocalDate
    ): Int {
        if (history.isEmpty()) return fallbackDefault.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val entry = history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
        return entry.percent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
    }

    fun resolveBaseWorkTimePercentForDate(context: Context, date: LocalDate = LocalDate.now()): Int {
        val history = getWorkTimeHistory(context)
        val fallback = getStoredDefaultWorkTimePercentRaw(context)
        return resolveBasePercentFromHistory(history, fallback, date)
    }

    fun getDefaultWorkTimePercent(context: Context): Int =
        resolveBaseWorkTimePercentForDate(context, LocalDate.now())

    fun saveDefaultWorkTimePercent(context: Context, percent: Int) {
        val safe = percent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val existingHistory = getWorkTimeHistory(context)
        val editor = context.numeronPrefs().edit()
            .putInt(prefKey(context, PREF_WORK_TIME_PERCENT), safe)
        if (existingHistory.isNotEmpty()) {
            val today = LocalDate.now()
            val activeIdx = existingHistory.indexOfLast { !it.effectiveFrom.isAfter(today) }
            val updated = existingHistory.toMutableList()
            if (activeIdx >= 0) {
                updated[activeIdx] = updated[activeIdx].copy(percent = safe)
            } else {
                updated[0] = updated[0].copy(percent = safe)
            }
            editor.putString(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON), serializeWorkTimeHistory(updated))
        }
        editor.apply()
        invalidateSalaryCache()
    }

    /**
     * Asettaa uuden työaikaprosentin toistaiseksi voimaan alkaen `periodStart`-jaksosta.
     * Säilyttää aiempien jaksojen ja kuukausien työaikaprosentin koskemattomana.
     */
    fun saveWorkTimePercentFromPeriod(context: Context, periodStart: LocalDate, percent: Int) {
        val safe = percent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val existingHistory = getWorkTimeHistory(context)
        val fallbackDef = getStoredDefaultWorkTimePercentRaw(context)
        val updated = existingHistory
            .filter { it.effectiveFrom.isBefore(periodStart) }
            .toMutableList()
        if (updated.isEmpty()) {
            updated.add(WorkTimeHistoryEntry(EPOCH_DATE, fallbackDef))
        }
        val prevEffective = updated.last().percent
        if (prevEffective != safe) {
            updated.add(WorkTimeHistoryEntry(periodStart, safe))
        }
        val sorted = updated.sortedBy { it.effectiveFrom }
        val activeNow = resolveBasePercentFromHistory(sorted, safe, LocalDate.now())

        val editor = context.numeronPrefs().edit()
            .putInt(prefKey(context, PREF_WORK_TIME_PERCENT), activeNow)
        if (sorted.size <= 1 && sorted.firstOrNull()?.effectiveFrom == EPOCH_DATE) {
            editor.remove(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON))
        } else {
            editor.putString(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON), serializeWorkTimeHistory(sorted))
        }

        // Poistetaan samalla mahdolliset yksittäisjaksopoikkeukset periodStartista eteenpäin
        val remainingOverrides = getPeriodWorkPercentOverrides(context)
            .filterKeys { it.isBefore(periodStart) }
        val ovKey = prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON)
        if (remainingOverrides.isEmpty()) {
            editor.remove(ovKey)
        } else {
            val obj = JSONObject()
            for ((d, p) in remainingOverrides.entries.sortedBy { it.key }) {
                obj.put(d.toString(), p)
            }
            editor.putString(ovKey, obj.toString())
        }
        editor.apply()
        clearWorkPercentHintDismissed(context, periodStart)
        invalidateSalaryCache()
    }

    fun deleteWorkTimeHistoryEntry(context: Context, effectiveFrom: LocalDate) {
        val updated = getWorkTimeHistory(context).filter { it.effectiveFrom != effectiveFrom }
        val editor = context.numeronPrefs().edit()
        val key = prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON)
        if (updated.isEmpty()) {
            editor.remove(key)
        } else {
            val activeNow = resolveBasePercentFromHistory(updated, DEFAULT_WORK_TIME_PERCENT, LocalDate.now())
            editor.putInt(prefKey(context, PREF_WORK_TIME_PERCENT), activeNow)
            if (updated.size == 1 && updated[0].effectiveFrom == EPOCH_DATE) {
                editor.remove(key)
            } else {
                editor.putString(key, serializeWorkTimeHistory(updated))
            }
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun getPeriodWorkPercentOverrides(context: Context): Map<LocalDate, Int> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedPeriodWorkPctMap
            if (cached != null && cachedPeriodWorkPctDemo == demo) {
                return cached
            }
        }
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON), "")
            .orEmpty()
            .trim()
        val parsed = LinkedHashMap<LocalDate, Int>()
        if (raw.startsWith("{")) {
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val date = try { LocalDate.parse(k) } catch (_: Exception) { continue }
                    val pct = obj.optInt(k, -1)
                    if (pct in MIN_WORK_TIME_PERCENT..MAX_WORK_TIME_PERCENT) {
                        parsed[date] = pct
                    }
                }
            } catch (_: Exception) {
            }
        }
        synchronized(salaryCacheLock) {
            cachedPeriodWorkPctDemo = demo
            cachedPeriodWorkPctMap = parsed
        }
        return parsed
    }

    fun getPeriodWorkPercentOverride(context: Context, periodStart: LocalDate): Int? =
        getPeriodWorkPercentOverrides(context)[periodStart]

    fun savePeriodWorkPercentOverride(context: Context, periodStart: LocalDate, percent: Int?) {
        val updated = LinkedHashMap(getPeriodWorkPercentOverrides(context))
        val baseForPeriod = resolveBaseWorkTimePercentForDate(context, periodStart)
        val safe = percent?.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        if (safe == null || safe == baseForPeriod) {
            updated.remove(periodStart)
        } else {
            updated[periodStart] = safe
        }
        val editor = context.numeronPrefs().edit()
        val key = prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON)
        if (updated.isEmpty()) {
            editor.remove(key)
        } else {
            val obj = JSONObject()
            for ((d, p) in updated.entries.sortedBy { it.key }) {
                obj.put(d.toString(), p)
            }
            editor.putString(key, obj.toString())
        }
        editor.apply()
        clearWorkPercentHintDismissed(context, periodStart)
        invalidateSalaryCache()
    }

    fun clearPeriodWorkPercentOverrides(context: Context) {
        context.numeronPrefs()
            .edit()
            .remove(prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON))
            .remove(prefKey(context, PREF_PAYDAY_DAY))
            .remove(prefKey(context, PREF_PAYOUT_RULE))
            .remove(prefKey(context, PREF_PERIOD_PAYOUT_OVERRIDES_JSON))
            .remove(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON))
            .remove(prefKey(context, PREF_DISMISSED_WORK_PCT_HINTS))
            .remove(prefKey(context, PREF_TAX_PERCENT))
            .remove(prefKey(context, PREF_INCLUDE_STATUTORY))
            .remove(prefKey(context, PREF_STATUTORY_PERCENT))
            .remove(prefKey(context, PREF_UNION_FEE_PERCENT))
            .apply()
        invalidateSalaryCache()
    }

    fun isWorkPercentHintDismissed(context: Context, periodStart: LocalDate): Boolean {
        val raw = context.numeronPrefs().getStringSet(prefKey(context, PREF_DISMISSED_WORK_PCT_HINTS), null)
            ?: return false
        return periodStart.toString() in raw
    }

    fun dismissWorkPercentHint(context: Context, periodStart: LocalDate) {
        val key = prefKey(context, PREF_DISMISSED_WORK_PCT_HINTS)
        val current = HashSet(context.numeronPrefs().getStringSet(key, null).orEmpty())
        current.add(periodStart.toString())
        val trimmed = if (current.size > 64) current.sortedDescending().take(64).toSet() else current
        context.numeronPrefs().edit().putStringSet(key, trimmed).apply()
        invalidateSalaryCache()
    }

    private fun clearWorkPercentHintDismissed(context: Context, periodStart: LocalDate) {
        val key = prefKey(context, PREF_DISMISSED_WORK_PCT_HINTS)
        val current = context.numeronPrefs().getStringSet(key, null) ?: return
        val iso = periodStart.toString()
        if (iso in current) {
            val next = HashSet(current).apply { remove(iso) }
            context.numeronPrefs().edit().putStringSet(key, next).apply()
        }
    }

    fun resolveWorkTimePercentForPeriod(context: Context, periodStart: LocalDate): Int =
        getPeriodWorkPercentOverride(context, periodStart) ?: resolveBaseWorkTimePercentForDate(context, periodStart)

    fun resolveWorkTimePercentForDate(context: Context, date: LocalDate): Int {
        val overrides = getPeriodWorkPercentOverrides(context)
        val pStart = if (overrides.isNotEmpty()) ShiftDomainUtils.resolvePeriodRange(context, date).start else null
        if (pStart != null) {
            overrides[pStart]?.let { return it }
        }
        return resolveBaseWorkTimePercentForDate(context, date)
    }

    internal fun computeMonthAverageWorkTimeFactor(
        ym: YearMonth,
        anchorMonday: LocalDate,
        defaultPercent: Int,
        overrides: Map<LocalDate, Int>,
        history: List<WorkTimeHistoryEntry> = emptyList()
    ): Double {
        val safeDef = defaultPercent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        if (overrides.isEmpty() && history.size <= 1) {
            return resolveBasePercentFromHistory(history, safeDef, ym.atDay(1)) / 100.0
        }
        val daysInMonth = ym.lengthOfMonth()
        var pctSum = 0.0
        for (day in 1..daysInMonth) {
            val d = ym.atDay(day)
            val pStart = ShiftDomainUtils.resolvePeriodRange(d, anchorMonday).start
            val basePct = resolveBasePercentFromHistory(history, safeDef, d)
            val pct = (overrides[pStart] ?: basePct).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
            pctSum += pct.toDouble()
        }
        return (pctSum / daysInMonth.toDouble()) / 100.0
    }

    fun resolveMonthAverageWorkTimeFactor(context: Context, ym: YearMonth): Double {
        val defPct = getStoredDefaultWorkTimePercentRaw(context)
        val overrides = getPeriodWorkPercentOverrides(context)
        val history = getWorkTimeHistory(context)
        if (overrides.isEmpty() && history.size <= 1) {
            return resolveBasePercentFromHistory(history, defPct, ym.atDay(1)) / 100.0
        }
        return computeMonthAverageWorkTimeFactor(
            ym = ym,
            anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context),
            defaultPercent = defPct,
            overrides = overrides,
            history = history
        )
    }

    internal fun computeRangeWorkTimeSummary(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        anchorMonday: LocalDate,
        defaultPercent: Int,
        overrides: Map<LocalDate, Int>,
        history: List<WorkTimeHistoryEntry> = emptyList()
    ): RangeWorkTimeSummary {
        val safeDef = defaultPercent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        if (rangeEnd.isBefore(rangeStart)) {
            return RangeWorkTimeSummary(safeDef, safeDef, safeDef)
        }
        if (overrides.isEmpty() && history.size <= 1) {
            val single = resolveBasePercentFromHistory(history, safeDef, rangeStart)
            return RangeWorkTimeSummary(single, single, single)
        }
        var minPct = Int.MAX_VALUE
        var maxPct = Int.MIN_VALUE
        var pctSum = 0L
        var days = 0
        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            val pStart = ShiftDomainUtils.resolvePeriodRange(d, anchorMonday).start
            val basePct = resolveBasePercentFromHistory(history, safeDef, d)
            val pct = (overrides[pStart] ?: basePct).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
            if (pct < minPct) minPct = pct
            if (pct > maxPct) maxPct = pct
            pctSum += pct
            days++
            d = d.plusDays(1)
        }
        if (days <= 0) return RangeWorkTimeSummary(safeDef, safeDef, safeDef)
        val avg = Math.round(pctSum.toDouble() / days.toDouble()).toInt()
            .coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        return RangeWorkTimeSummary(minPct, maxPct, avg)
    }

    fun resolveWorkTimeSummaryForRange(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): RangeWorkTimeSummary {
        val defPct = getStoredDefaultWorkTimePercentRaw(context)
        val overrides = getPeriodWorkPercentOverrides(context)
        val history = getWorkTimeHistory(context)
        if (overrides.isEmpty() && history.size <= 1) {
            val single = resolveBasePercentFromHistory(history, defPct, rangeStart)
            return RangeWorkTimeSummary(single, single, single)
        }
        return computeRangeWorkTimeSummary(
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context),
            defaultPercent = defPct,
            overrides = overrides,
            history = history
        )
    }

    fun computeScaledPaidHolidayMinutes(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): Int {
        if (rangeEnd.isBefore(rangeStart) || !isSalaryEstimatesActive(context)) return 0
        val defPct = getStoredDefaultWorkTimePercentRaw(context)
        val overrides = getPeriodWorkPercentOverrides(context)
        val history = getWorkTimeHistory(context)
        val anchorMonday = if (overrides.isNotEmpty()) {
            ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        } else {
            null
        }
        var total = 0
        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            if (isWeekdayHolidayReductionDate(d)) {
                val basePct = resolveBasePercentFromHistory(history, defPct, d)
                val pct = if (anchorMonday != null) {
                    val pStart = ShiftDomainUtils.resolvePeriodRange(d, anchorMonday).start
                    (overrides[pStart] ?: basePct).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
                } else {
                    basePct
                }
                total += Math.round(ARKIPYHA_REDUCTION_MINUTES * (pct / 100.0)).toInt()
            }
            d = d.plusDays(1)
        }
        return total
    }

    /**
     * Tunnistaa julkaistulta 3 viikon jaksolta merkittävän poikkeaman asetetusta työaikaprosentista
     * (esim. 80 % asetettu, mutta jaksolla on täyden 100 % listan tunnit).
     * Ei huomauta, jos jakso on keskeneräinen, poissaolojen vajaama, jo poikkeutettu tai kuitattu.
     */
    fun detectPeriodWorkPercentMismatch(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        totalWorkedMinutes: Int,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        periodBalance: PeriodBalanceResult? = null,
        availableMonths: Set<String>? = null
    ): PeriodWorkPercentMismatch? {
        if (ChronoUnit.DAYS.between(periodStart, periodEnd) != 20L) return null
        if (totalWorkedMinutes <= 0) return null
        if (!isSalaryEstimatesActive(context) || !hasMonthlySalaryForDate(context, periodEnd)) return null
        if (getPeriodWorkPercentOverride(context, periodStart) != null) return null
        if (isWorkPercentHintDismissed(context, periodStart)) return null

        return detectPeriodWorkPercentMismatchPure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            totalWorkedMinutes = totalWorkedMinutes,
            configuredPercent = resolveBaseWorkTimePercentForDate(context, periodStart),
            dayMap = dayMap,
            periodBalance = periodBalance,
            availableMonths = availableMonths
        )
    }

    internal fun detectPeriodWorkPercentMismatchPure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        totalWorkedMinutes: Int,
        configuredPercent: Int,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        periodBalance: PeriodBalanceResult? = null,
        availableMonths: Set<String>? = null
    ): PeriodWorkPercentMismatch? {
        if (ChronoUnit.DAYS.between(periodStart, periodEnd) != 20L) return null
        if (totalWorkedMinutes <= 0) return null

        if (availableMonths != null) {
            val startYmKey = YearMonth.from(periodStart).toString()
            val endYmKey = YearMonth.from(periodEnd).toString()
            if (startYmKey !in availableMonths || endYmKey !in availableMonths) return null
        }

        val weekdayHolidays = countWeekdayHolidayReductions(periodStart, periodEnd)
        var vacationWeekdays = 0
        var hasFullDayOtherAbsence = false
        var hasAnyOtherAbsence = false
        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val day = dayMap[d]
            if (day != null && day.absences.isNotEmpty()) {
                var dayHasAnnualVac = false
                for (absItem in day.absences) {
                    val isFullDay = !ShiftDomainUtils.isPartialAbsence(absItem.title) &&
                        ShiftDomainUtils.parseAbsenceTimeRange(absItem.title) == null
                    if (isFullDay && isAnnualVacationForPayIncrement(absItem.title, absItem.kind)) {
                        dayHasAnnualVac = true
                    } else {
                        hasAnyOtherAbsence = true
                        if (isFullDay) hasFullDayOtherAbsence = true
                    }
                }
                if (dayHasAnnualVac && d.dayOfWeek.value in 1..5 && !isWeekdayHolidayReductionDate(d)) {
                    vacationWeekdays++
                }
            }
            d = d.plusDays(1)
        }

        val fullTimeNorm = (FULL_PERIOD_REGULAR_MINUTES - (weekdayHolidays + vacationWeekdays) * ARKIPYHA_REDUCTION_MINUTES)
            .coerceAtLeast(0)
        if (fullTimeNorm < 30 * 60) return null

        val plannedMins = periodBalance?.plannedMinutes ?: 0
        val usePlannedSnapshot = plannedMins > 0
        val referenceMinutes = if (usePlannedSnapshot) plannedMins else totalWorkedMinutes
        val configuredPct = configuredPercent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val expectedMinutes = Math.round(fullTimeNorm * (configuredPct / 100.0)).toInt()
        val diffMinutes = referenceMinutes - expectedMinutes

        if (diffMinutes < 0 && (hasFullDayOtherAbsence || (!usePlannedSnapshot && hasAnyOtherAbsence))) return null
        if (abs(diffMinutes) < 10 * 60) return null

        val rawPct = Math.round((referenceMinutes.toDouble() / fullTimeNorm.toDouble()) * 100.0).toInt()
            .coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        if (abs(rawPct - configuredPct) < 10) return null

        val commonPresets = listOf(100, 90, 80, 75, 60, 50)
        val closestPreset = commonPresets.minByOrNull { abs(it - rawPct) }
        val suggestedPct = if (closestPreset != null && abs(closestPreset - rawPct) <= 4) {
            closestPreset
        } else {
            (((rawPct + 2) / 5) * 5).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        }
        if (suggestedPct == configuredPct) return null

        return PeriodWorkPercentMismatch(
            periodStart = periodStart,
            configuredPercent = configuredPct,
            suggestedPercent = suggestedPct,
            rawEstimatedPercent = rawPct,
            expectedMinutes = expectedMinutes,
            actualMinutes = referenceMinutes
        )
    }

    fun getSalaryHistory(context: Context): List<SalaryHistoryEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedHistoryEntries
            if (cached != null && cachedHistoryDemo == demo) {
                return cached
            }
        }
        val prefs = context.numeronPrefs()
        val rawJson = prefs.getString(prefKey(context, PREF_SALARY_HISTORY), "").orEmpty().trim()
        val list = mutableListOf<SalaryHistoryEntry>()
        if (rawJson.isNotEmpty()) {
            try {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fromStr = obj.optString("effectiveFrom", "")
                    val fromDate = try { LocalDate.parse(fromStr) } catch (_: Exception) { continue }
                    val mode = if (obj.optString("mode", "") == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
                    val value = obj.optDouble("value", 0.0)
                    val div = obj.optInt("monthlyDivisor", DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
                    if (value > 0.0 && value.isFinite()) {
                        list.add(SalaryHistoryEntry(fromDate, mode, value, div))
                    }
                }
            } catch (_: Exception) {
            }
        }
        val sorted = applyLegacySalaryFallback(
            parsedHistory = list,
            fallbackMode = getSalaryMode(context),
            fallbackValue = getSalaryValue(context),
            fallbackDivisor = getMonthlyDivisor(context)
        )
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = demo
            cachedHistoryEntries = sorted
        }
        return sorted
    }

    internal fun applyLegacySalaryFallback(
        parsedHistory: List<SalaryHistoryEntry>,
        fallbackMode: String,
        fallbackValue: Double,
        fallbackDivisor: Int
    ): List<SalaryHistoryEntry> {
        if (parsedHistory.isNotEmpty()) return parsedHistory.sortedBy { it.effectiveFrom }
        if (fallbackValue > 0.0 && fallbackValue.isFinite()) {
            val safeMode = if (fallbackMode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
            val safeDiv = fallbackDivisor.coerceIn(100, 220)
            return listOf(SalaryHistoryEntry(EPOCH_DATE, safeMode, fallbackValue, safeDiv))
        }
        return emptyList()
    }

    private fun serializeHistory(entries: List<SalaryHistoryEntry>): String {
        val arr = JSONArray()
        for (e in entries.sortedBy { it.effectiveFrom }) {
            arr.put(
                JSONObject().apply {
                    put("effectiveFrom", e.effectiveFrom.toString())
                    put("mode", e.mode)
                    put("value", e.value)
                    put("monthlyDivisor", e.monthlyDivisor)
                }
            )
        }
        return arr.toString()
    }

    fun saveSalarySettings(
        context: Context,
        mode: String,
        value: Double,
        monthlyDivisor: Int = DEFAULT_MONTHLY_DIVISOR,
        applyToOlder: Boolean = true,
        effectiveFrom: LocalDate = LocalDate.now().withDayOfMonth(1)
    ) {
        val safeMode = if (mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
        val safeDiv = monthlyDivisor.coerceIn(100, 220)
        val editor = context.numeronPrefs().edit()
        val kMode = prefKey(context, PREF_SALARY_MODE)
        val kVal = prefKey(context, PREF_SALARY_VALUE)
        val kDiv = prefKey(context, PREF_MONTHLY_DIVISOR)
        val kHist = prefKey(context, PREF_SALARY_HISTORY)
        if (value > 0.0 && value.isFinite()) {
            val updatedHistory = if (applyToOlder) {
                listOf(SalaryHistoryEntry(EPOCH_DATE, safeMode, value, safeDiv))
            } else {
                val cutoff = effectiveFrom
                val existing = getSalaryHistory(context)
                val kept = existing.filter { it.effectiveFrom.isBefore(cutoff) }.toMutableList()
                kept.add(SalaryHistoryEntry(cutoff, safeMode, value, safeDiv))
                kept.sortedBy { it.effectiveFrom }
            }
            val activeLegacy = updatedHistory.lastOrNull { !it.effectiveFrom.isAfter(LocalDate.now()) }
                ?: updatedHistory.first()
            editor.putString(kMode, activeLegacy.mode)
            editor.putInt(kDiv, activeLegacy.monthlyDivisor)
            editor.putString(kVal, String.format(Locale.US, "%.2f", activeLegacy.value))
            editor.putString(kHist, serializeHistory(updatedHistory))
        } else {
            editor.putString(kMode, safeMode)
            editor.putInt(kDiv, safeDiv)
            editor.remove(kVal)
            editor.remove(kHist)
        }
        editor.putBoolean(prefKey(context, PREF_ESTIMATES_ENABLED), value > 0.0 && value.isFinite())
        editor.apply()
        invalidateSalaryCache()
    }

    fun upsertSalaryHistoryEntry(context: Context, entry: SalaryHistoryEntry) {
        if (entry.value <= 0.0 || !entry.value.isFinite()) return
        val safeEntry = entry.copy(
            mode = if (entry.mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY,
            monthlyDivisor = entry.monthlyDivisor.coerceIn(100, 220)
        )
        val updated = getSalaryHistory(context)
            .filter { it.effectiveFrom != safeEntry.effectiveFrom }
            .toMutableList()
        updated.add(safeEntry)
        persistSalaryHistory(context, updated)
    }

    fun deleteSalaryHistoryEntry(context: Context, effectiveFrom: LocalDate) {
        val updated = getSalaryHistory(context).filter { it.effectiveFrom != effectiveFrom }
        if (updated.isEmpty()) {
            clearSalarySettings(context)
        } else {
            persistSalaryHistory(context, updated)
        }
    }

    private fun persistSalaryHistory(context: Context, entries: List<SalaryHistoryEntry>) {
        val sorted = entries.sortedBy { it.effectiveFrom }
        val active = sorted.lastOrNull { !it.effectiveFrom.isAfter(LocalDate.now()) } ?: sorted.first()
        context.numeronPrefs().edit()
            .putString(prefKey(context, PREF_SALARY_MODE), active.mode)
            .putString(prefKey(context, PREF_SALARY_VALUE), String.format(Locale.US, "%.2f", active.value))
            .putInt(prefKey(context, PREF_MONTHLY_DIVISOR), active.monthlyDivisor)
            .putString(prefKey(context, PREF_SALARY_HISTORY), serializeHistory(sorted))
            .apply()
        invalidateSalaryCache()
    }

    fun clearSalarySettings(context: Context) {
        context.numeronPrefs()
            .edit()
            .putBoolean(prefKey(context, PREF_ESTIMATES_ENABLED), false)
            .remove(prefKey(context, PREF_SALARY_MODE))
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_MONTHLY_DIVISOR))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .remove(prefKey(context, PREF_HOLIDAY_BONUS_MODE))
            .remove(prefKey(context, PREF_HOLIDAY_BONUS_MONTH))
            .remove(prefKey(context, PREF_WORK_TIME_PERCENT))
            .remove(prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON))
            .remove(prefKey(context, PREF_WORK_PERCENT_HISTORY_JSON))
            .remove(prefKey(context, PREF_DISMISSED_WORK_PCT_HINTS))
            .remove(prefKey(context, PREF_PAYDAY_DAY))
            .remove(prefKey(context, PREF_PAYOUT_RULE))
            .remove(prefKey(context, PREF_PERIOD_PAYOUT_OVERRIDES_JSON))
            .remove(prefKey(context, PREF_TAX_PERCENT))
            .remove(prefKey(context, PREF_INCLUDE_STATUTORY))
            .remove(prefKey(context, PREF_STATUTORY_PERCENT))
            .remove(prefKey(context, PREF_UNION_FEE_PERCENT))
            .remove(prefKey(context, PREF_UNION_FEE_MODE))
            .apply()
        invalidateSalaryCache()
    }

    fun resolveSalaryForDate(context: Context, date: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        return history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
    }

    internal fun resolveSalaryBasisForRange(
        history: List<SalaryHistoryEntry>,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        today: LocalDate = LocalDate.now()
    ): SalaryBasisInfo? {
        if (history.isEmpty() || rangeEnd.isBefore(rangeStart)) return null
        val sorted = history.sortedBy { it.effectiveFrom }
        val startIdx = sorted.indexOfLast { !it.effectiveFrom.isAfter(rangeStart) }.let { if (it >= 0) it else 0 }
        val endIdx = sorted.indexOfLast { !it.effectiveFrom.isAfter(rangeEnd) }.let { if (it >= 0) it else 0 }
        val safeEndIdx = maxOf(startIdx, endIdx)

        val slices = ArrayList<SalaryBasisSlice>(safeEndIdx - startIdx + 1)
        for (idx in startIdx..safeEndIdx) {
            slices.add(
                SalaryBasisSlice(
                    entry = sorted[idx],
                    validUntilExclusive = sorted.getOrNull(idx + 1)?.effectiveFrom
                )
            )
        }
        val firstMonthStart = today.withDayOfMonth(1)
        val spanDays = ChronoUnit.DAYS.between(rangeStart, rangeEnd)
        val isHistorical = rangeEnd.isBefore(firstMonthStart) ||
            (spanDays > 60L && rangeStart.isBefore(firstMonthStart))
        val firstEntry = slices.first().entry
        val unboundedOrLater = firstEntry.effectiveFrom == EPOCH_DATE ||
            firstEntry.effectiveFrom.isAfter(rangeStart)

        return SalaryBasisInfo(
            slices = slices,
            isHistoricalRange = isHistorical,
            hasUnboundedOrLaterStart = unboundedOrLater
        )
    }

    private fun formatSalaryEntryAmount(entry: SalaryHistoryEntry, en: Boolean): String {
        val amt = formatEuros(entry.value, en)
        return if (entry.mode == SALARY_MODE_HOURLY) {
            "$amt/h"
        } else {
            "$amt/${if (en) "mo" else "kk"}"
        }
    }

    /**
     * Palauttaa vanhoihin laskelmiin (ja palkankorotuksen ylittäville aikaväleille) selkeän
     * ilmoituksen siitä, minkä aikaisella palkalla arvio on laskettu ja milloin vanha laskelma
     * ei välttämättä huomioi aiempia palkankorotuksia.
     */
    fun resolveSalaryBasisNotice(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        today: LocalDate = LocalDate.now()
    ): SalaryBasisNotice? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val info = resolveSalaryBasisForRange(getSalaryHistory(context), rangeStart, rangeEnd, today)
            ?: return null
        val en = DemoModeHelper.isEnglish(context)
        val fmt = ShiftDomainUtils.FMT_DATE_SINGLE
        val taxSuffix = if (info.isHistoricalRange && getTotalDeductionPercent(context) != null) {
            " ${DemoModeHelper.str(context, R.string.salary_basis_tax_caveat_suffix)}"
        } else {
            ""
        }

        if (info.slices.size > 1) {
            val parts = info.slices.map { slice ->
                val amt = formatSalaryEntryAmount(slice.entry, en)
                when {
                    slice.entry.effectiveFrom == EPOCH_DATE && slice.validUntilExclusive != null ->
                        DemoModeHelper.str(
                            context,
                            R.string.salary_basis_part_before,
                            amt,
                            slice.validUntilExclusive.format(fmt)
                        )
                    slice.entry.effectiveFrom == EPOCH_DATE -> amt
                    else ->
                        DemoModeHelper.str(
                            context,
                            R.string.salary_basis_part_from,
                            amt,
                            slice.entry.effectiveFrom.format(fmt)
                        )
                }
            }
            val joined = parts.joinToString(" → ")
            val warn = info.isHistoricalRange && info.hasUnboundedOrLaterStart
            val msg = if (warn) {
                DemoModeHelper.str(context, R.string.salary_basis_multi_warn, joined)
            } else {
                DemoModeHelper.str(context, R.string.salary_basis_multi_info, joined)
            }
            return SalaryBasisNotice(text = "$msg$taxSuffix", isWarning = warn)
        }

        val slice = info.slices.first()
        val entry = slice.entry
        val amt = formatSalaryEntryAmount(entry, en)
        val untilExcl = slice.validUntilExclusive

        if (!info.isHistoricalRange) {
            if (entry.effectiveFrom != EPOCH_DATE && rangeStart.isBefore(entry.effectiveFrom)) {
                return SalaryBasisNotice(
                    text = DemoModeHelper.str(
                        context,
                        R.string.salary_basis_from_warn,
                        entry.effectiveFrom.format(fmt),
                        amt
                    ),
                    isWarning = true
                )
            }
            return null
        }

        val baseNotice = when {
            entry.effectiveFrom == EPOCH_DATE && untilExcl == null -> SalaryBasisNotice(
                text = DemoModeHelper.str(context, R.string.salary_basis_current_warn, amt),
                isWarning = true
            )
            entry.effectiveFrom == EPOCH_DATE && untilExcl != null -> SalaryBasisNotice(
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_basis_before_warn,
                    untilExcl.format(fmt),
                    amt
                ),
                isWarning = true
            )
            rangeStart.isBefore(entry.effectiveFrom) -> SalaryBasisNotice(
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_basis_from_warn,
                    entry.effectiveFrom.format(fmt),
                    amt
                ),
                isWarning = true
            )
            untilExcl != null -> SalaryBasisNotice(
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_basis_window_info,
                    entry.effectiveFrom.format(fmt),
                    untilExcl.minusDays(1).format(fmt),
                    amt
                ),
                isWarning = false
            )
            else -> SalaryBasisNotice(
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_basis_from_info,
                    entry.effectiveFrom.format(fmt),
                    amt
                ),
                isWarning = false
            )
        }
        return if (taxSuffix.isNotEmpty()) {
            baseNotice.copy(text = "${baseNotice.text}$taxSuffix")
        } else {
            baseNotice
        }
    }

    private fun entryHourlyRate(entry: SalaryHistoryEntry): Double =
        if (entry.mode == SALARY_MODE_HOURLY) entry.value else entry.value / entry.monthlyDivisor.toDouble()

    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now(),
        paidHolidayMinutes: Int = 0
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = entryHourlyRate(entry)
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val safeHolidayMinutes = if (entry.mode == SALARY_MODE_MONTHLY) {
            paidHolidayMinutes.coerceAtLeast(0)
        } else {
            0
        }
        val basePay = ((summary.totalMinutes + safeHolidayMinutes) / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow,
            appliedEntry = entry,
            paidHolidayMinutes = safeHolidayMinutes
        )
    }

    /**
     * Laskee euroarvion päiväkohtaisella palkkahistorialla, jotta kesken kuukauden tai
     * 3 viikon jakson voimaan tullut palkankorotus kohdistuu tarkasti oikeille vuoroille.
     */
    fun computeRangeEuroEstimate(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        precomputedSummary: ShiftAllowanceSummary? = null,
        paidHolidayMinutes: Int = 0,
        zone: ZoneId = ZoneId.systemDefault()
    ): AllowanceEuroEstimate? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        val hasMidRangeChange = history.size > 1 && history.any {
            it.effectiveFrom.isAfter(startDate) && !it.effectiveFrom.isAfter(endDate)
        }
        val summary = precomputedSummary ?: computeRangeAllowances(startDate, endDate, dayMap, zone)
        if (!hasMidRangeChange) {
            return computeEuroEstimate(
                context = context,
                summary = summary,
                referenceDate = endDate,
                paidHolidayMinutes = paidHolidayMinutes
            )
        }

        var evEur = 0.0
        var niEur = 0.0
        var saEur = 0.0
        var suEur = 0.0
        var baseEur = 0.0
        var weightedRateSum = 0.0
        var weightedMinutes = 0

        var histIdx = 0
        var d = startDate
        while (!d.isAfter(endDate)) {
            while (histIdx + 1 < history.size && !history[histIdx + 1].effectiveFrom.isAfter(d)) {
                histIdx++
            }
            val day = dayMap[d]
            if (day != null && day.shifts.isNotEmpty()) {
                val daySummary = computeRangeAllowances(d, d, dayMap, zone)
                if (daySummary.totalMinutes > 0) {
                    val entry = history[histIdx]
                    val r = entryHourlyRate(entry)
                    evEur += (daySummary.eveningMinutes / 60.0) * r * RATE_EVENING
                    niEur += (daySummary.nightMinutes / 60.0) * r * RATE_NIGHT
                    saEur += (daySummary.saturdayMinutes / 60.0) * r * RATE_SATURDAY
                    suEur += (daySummary.sundayMinutes / 60.0) * r * RATE_SUNDAY
                    baseEur += (daySummary.totalMinutes / 60.0) * r
                    weightedRateSum += r * daySummary.totalMinutes
                    weightedMinutes += daySummary.totalMinutes
                }
            }
            d = d.plusDays(1)
        }

        val endEntry = history.lastOrNull { !it.effectiveFrom.isAfter(endDate) } ?: history.first()
        var effectiveHolidayMinutes = 0
        if (paidHolidayMinutes > 0) {
            val defPct = getStoredDefaultWorkTimePercentRaw(context)
            val overrides = getPeriodWorkPercentOverrides(context)
            val workHistory = getWorkTimeHistory(context)
            val anchor = if (overrides.isNotEmpty()) ShiftDomainUtils.resolvePeriodAnchorMonday(context) else null
            var hHistIdx = 0
            var hd = startDate
            while (!hd.isAfter(endDate)) {
                while (hHistIdx + 1 < history.size && !history[hHistIdx + 1].effectiveFrom.isAfter(hd)) {
                    hHistIdx++
                }
                if (isWeekdayHolidayReductionDate(hd)) {
                    val hEntry = history[hHistIdx]
                    if (hEntry.mode == SALARY_MODE_MONTHLY) {
                        val basePct = resolveBasePercentFromHistory(workHistory, defPct, hd)
                        val pct = if (anchor != null) {
                            val pStart = ShiftDomainUtils.resolvePeriodRange(hd, anchor).start
                            (overrides[pStart] ?: basePct).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
                        } else {
                            basePct
                        }
                        val hMins = Math.round(ARKIPYHA_REDUCTION_MINUTES * (pct / 100.0)).toInt()
                        effectiveHolidayMinutes += hMins
                        baseEur += (hMins / 60.0) * entryHourlyRate(hEntry)
                    }
                }
                hd = hd.plusDays(1)
            }
        }

        val avgHourly = if (weightedMinutes > 0) {
            weightedRateSum / weightedMinutes.toDouble()
        } else {
            entryHourlyRate(endEntry)
        }
        val totalAllow = evEur + niEur + saEur + suEur
        return AllowanceEuroEstimate(
            hourlyRate = avgHourly,
            eveningEuros = evEur,
            nightEuros = niEur,
            saturdayEuros = saEur,
            sundayEuros = suEur,
            totalAllowanceEuros = totalAllow,
            basePayEuros = baseEur,
            totalGrossEstimateEuros = baseEur + totalAllow,
            appliedEntry = endEntry,
            paidHolidayMinutes = effectiveHolidayMinutes
        )
    }

    private fun weekdayHolidayReductionsForYear(year: Int): Set<LocalDate> {
        weekdayHolidayReductionCache[year]?.let { return it }
        if (weekdayHolidayReductionCache.size >= MAX_CACHED_YEARS) {
            weekdayHolidayReductionCache.clear()
        }
        return weekdayHolidayReductionCache.getOrPut(year) {
            val out = HashSet<LocalDate>(16)
            for (h in officialHolidaysForYear(year)) {
                if (h.dayOfWeek.value in 1..5) out.add(h)
            }
            val xmasEve = LocalDate.of(year, 12, 24)
            if (xmasEve.dayOfWeek.value in 1..5) out.add(xmasEve)
            val midsummerEve = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                .minusDays(1)
            if (midsummerEve.dayOfWeek.value in 1..5) out.add(midsummerEve)
            out
        }
    }

    internal fun isWeekdayHolidayReductionDate(date: LocalDate): Boolean =
        date.dayOfWeek.value in 1..5 && date in weekdayHolidayReductionsForYear(date.year)

    internal fun countWeekdayHolidayReductions(startDate: LocalDate, endDate: LocalDate): Int {
        if (endDate.isBefore(startDate)) return 0
        var count = 0
        var d = startDate
        while (!d.isAfter(endDate)) {
            if (isWeekdayHolidayReductionDate(d)) count++
            d = d.plusDays(1)
        }
        return count
    }

    internal fun computePeriodOvertimeEstimate(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        totalWorkedMinutes: Int,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        periodBalance: PeriodBalanceResult? = null,
        hourlyRate: Double? = null,
        workTimePercent: Int = DEFAULT_WORK_TIME_PERCENT
    ): PeriodOvertimeEstimate? {
        if (ChronoUnit.DAYS.between(periodStart, periodEnd) != 20L) return null
        if (totalWorkedMinutes <= 0 && (periodBalance == null || periodBalance.diffMinutes <= 0)) return null

        val safeWorkPct = workTimePercent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val workFactor = safeWorkPct / 100.0

        val weekdayHolidays = countWeekdayHolidayReductions(periodStart, periodEnd)
        val fullTimeThreshold = (FULL_PERIOD_REGULAR_MINUTES - weekdayHolidays * ARKIPYHA_REDUCTION_MINUTES)
            .coerceAtLeast(0)

        var workedDays = 0
        var hasAnyFullDayAbsence = false
        var vacationWeekdays = 0
        var preKnownAbsenceWeekdays = 0

        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val day = dayMap[d]
            if (day != null) {
                if (day.shifts.isNotEmpty()) workedDays++
                val fullDayAbsences = day.absences.filter { abs ->
                    !ShiftDomainUtils.isPartialAbsence(abs.title) &&
                        ShiftDomainUtils.parseAbsenceTimeRange(abs.title) == null
                }
                if (fullDayAbsences.isNotEmpty()) {
                    hasAnyFullDayAbsence = true
                    val isVacDay = fullDayAbsences.any { isAnnualVacationForPayIncrement(it.title, it.kind) }
                    if (d.dayOfWeek.value in 1..5 && !isWeekdayHolidayReductionDate(d)) {
                        if (isVacDay) {
                            vacationWeekdays++
                        }
                        val plannedOnDay = periodBalance?.dayDetails?.get(d)?.plannedMinutes ?: 0
                        if (plannedOnDay == 0) {
                            preKnownAbsenceWeekdays++
                        }
                    }
                }
            }
            d = d.plusDays(1)
        }

        val isInterrupted = hasAnyFullDayAbsence || (periodBalance != null && periodBalance.creditedSickDays > 0)

        // Ennalta tiedetty vuosilomakeskeytys (SOTE-TES / HYVTES III luku 14 §) alentaa ylityörajaa
        // 7 h 39 min kultakin loma-arkipäivältä silloinkin, kun jaksolla on lisäksi sairauspäivä.
        val thresholdUsed = (fullTimeThreshold - vacationWeekdays * ARKIPYHA_REDUCTION_MINUTES).coerceAtLeast(0)
        val thresholdOvertime = (totalWorkedMinutes - thresholdUsed).coerceAtLeast(0)

        val balanceOvertime = if (periodBalance != null && periodBalance.diffMinutes > 0) {
            if (safeWorkPct >= 100) {
                val reconstructedFullTime = periodBalance.plannedMinutes + (preKnownAbsenceWeekdays * ARKIPYHA_REDUCTION_MINUTES)
                if (reconstructedFullTime >= fullTimeThreshold - 600) {
                    periodBalance.diffMinutes
                } else {
                    0
                }
            } else {
                // Osa-aikaisella vain täyden ylityörajan ylittävä osuus on ylityötä
                (periodBalance.effectiveMinutes - thresholdUsed).coerceAtLeast(0)
            }
        } else {
            0
        }

        val otMin = maxOf(thresholdOvertime, balanceOvertime)
        val partTimeRegularThreshold = Math.round(thresholdUsed * workFactor).toInt()
        val addMin = if (safeWorkPct < 100) {
            val cappedAtFull = minOf(totalWorkedMinutes, thresholdUsed)
            val fromThreshold = (cappedAtFull - partTimeRegularThreshold).coerceAtLeast(0)
            val fromBalance = if (periodBalance != null && periodBalance.diffMinutes > 0) {
                (minOf(periodBalance.effectiveMinutes, thresholdUsed) - partTimeRegularThreshold).coerceAtLeast(0)
            } else {
                0
            }
            maxOf(fromThreshold, fromBalance)
        } else {
            0
        }

        if (otMin <= 0 && addMin <= 0) return null

        val finalThreshold = if (balanceOvertime > thresholdOvertime && periodBalance != null && safeWorkPct >= 100) {
            periodBalance.plannedMinutes
        } else {
            thresholdUsed
        }

        val cap50 = if (isInterrupted) {
            minOf(FULL_PERIOD_OT50_CAP_MINUTES, workedDays.coerceAtLeast(1) * INTERRUPTED_OT50_PER_DAY_MINUTES)
        } else {
            FULL_PERIOD_OT50_CAP_MINUTES
        }
        val ot50 = minOf(otMin, cap50)
        val ot100 = (otMin - ot50).coerceAtLeast(0)

        val validRate = hourlyRate?.takeIf { it > 0.0 && it.isFinite() }
        val premEur = if (otMin > 0) {
            validRate?.let { r -> (ot50 / 60.0) * r * 0.50 + (ot100 / 60.0) * r * 1.00 }
        } else {
            null
        }
        val cashEur = if (otMin > 0) {
            validRate?.let { r -> (ot50 / 60.0) * r * 1.50 + (ot100 / 60.0) * r * 2.00 }
        } else {
            null
        }
        val addCashEur = if (addMin > 0) {
            validRate?.let { r -> (addMin / 60.0) * r }
        } else {
            null
        }

        return PeriodOvertimeEstimate(
            totalOvertimeMinutes = otMin,
            ot50Minutes = ot50,
            ot100Minutes = ot100,
            thresholdMinutes = finalThreshold,
            isInterruptedPeriod = isInterrupted,
            hourlyRate = validRate,
            premiumEuros = premEur,
            totalCashEuros = cashEur,
            additionalWorkMinutes = addMin,
            additionalWorkCashEuros = addCashEur,
            additionalWorkThresholdMinutes = partTimeRegularThreshold,
            workTimePercent = safeWorkPct
        )
    }

    internal fun isAnnualVacationForPayIncrement(rawTitle: String, kind: String = ""): Boolean {
        val trimmed = rawTitle.trim()
        val lower = trimmed.lowercase()
        if (lower.contains("lomarahavapaa") ||
            lower.contains("holiday bonus leave") ||
            lower.contains("holiday bonus day")
        ) {
            return false
        }
        if (ShiftDomainUtils.isPartialAbsence(trimmed) ||
            ShiftDomainUtils.parseAbsenceTimeRange(trimmed) != null
        ) {
            return false
        }
        return kind == "vacation" || ShiftDomainUtils.isVacationLeave(trimmed, isAllDayLeave = true)
    }

    internal fun collectAnnualVacationDatesInRange(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>
    ): List<LocalDate> {
        if (endDate.isBefore(startDate) || dayMap.isEmpty()) return emptyList()
        val out = ArrayList<LocalDate>()
        var d = startDate
        while (!d.isAfter(endDate)) {
            val day = dayMap[d]
            if (day != null && day.absences.any { isAnnualVacationForPayIncrement(it.title, it.kind) }) {
                out.add(d)
            }
            d = d.plusDays(1)
        }
        return out
    }

    internal fun computeVacationBasePayForDates(
        vacationDates: Collection<LocalDate>,
        resolveMonthlySalary: (LocalDate) -> Double?
    ): Double {
        if (vacationDates.isEmpty()) return 0.0
        val byMonth = vacationDates.groupBy { YearMonth.from(it) }
        var total = 0.0
        for ((_, dates) in byMonth) {
            // Tunnistetaan arkipäivä- (÷ 21,5) vs. kalenteripäiväjakaja (÷ kk-päivät) kuukausikohtaisesti,
            // jottei kesäloman viikonloppupäivä muuta talvilomakuukauden arkipäiväloman jakajaa.
            val monthHasWeekend = dates.any {
                it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY
            }
            var monthSum = 0.0
            var monthMaxSalary = 0.0
            for (date in dates) {
                val sal = resolveMonthlySalary(date)?.takeIf { it > 0.0 && it.isFinite() } ?: continue
                if (sal > monthMaxSalary) monthMaxSalary = sal
                monthSum += if (monthHasWeekend) {
                    sal / date.lengthOfMonth().toDouble()
                } else {
                    sal / WEEKDAY_MONTHLY_DIVISOR
                }
            }
            if (monthMaxSalary > 0.0) {
                total += monthSum.coerceAtMost(monthMaxSalary)
            }
        }
        return total
    }

    internal fun computeVacationPayEstimate(
        creditYearAllowEuros: Double,
        creditYearBasePayEuros: Double,
        creditYearMonths: Int,
        fallbackAllowEuros: Double,
        fallbackBasePayEuros: Double,
        fallbackMonths: Int,
        fallbackYear: Int?,
        vacationCalendarDays: Int,
        vacationBasePayEuros: Double,
        referenceMonthlySalary: Double,
        holidayBonusMode: String,
        bonusVacationCalendarDays: Int? = null,
        bonusVacationBasePayEuros: Double? = null
    ): VacationPayEstimate? {
        if (referenceMonthlySalary <= 0.0 || !referenceMonthlySalary.isFinite()) return null

        val isCreditYearBasis: Boolean
        val basisMonths: Int
        val basisYear: Int?
        val incrementPct: Double
        if (creditYearMonths >= 6 && creditYearBasePayEuros > 0.0) {
            isCreditYearBasis = true
            basisMonths = creditYearMonths
            basisYear = null
            incrementPct = (creditYearAllowEuros / creditYearBasePayEuros).coerceIn(0.0, MAX_VACATION_INCREMENT_PCT)
        } else if (fallbackMonths > 0 && fallbackBasePayEuros > 0.0) {
            isCreditYearBasis = false
            basisMonths = fallbackMonths
            basisYear = fallbackYear
            incrementPct = (fallbackAllowEuros / fallbackBasePayEuros).coerceIn(0.0, MAX_VACATION_INCREMENT_PCT)
        } else {
            isCreditYearBasis = false
            basisMonths = 0
            basisYear = null
            incrementPct = 0.0
        }

        val vacIncEur = if (vacationCalendarDays > 0 && vacationBasePayEuros > 0.0 && incrementPct > 0.0) {
            vacationBasePayEuros * incrementPct
        } else {
            null
        }

        val safeMode = normalizeHolidayBonusMode(holidayBonusMode)
        var bonusUsesCalDays = false
        val bonusEur = when (safeMode) {
            HOLIDAY_BONUS_KT_4 -> referenceMonthlySalary * 0.04 * 12.0
            HOLIDAY_BONUS_KT_5 -> referenceMonthlySalary * 0.05 * 12.0
            HOLIDAY_BONUS_KT_6 -> referenceMonthlySalary * 0.06 * 12.0
            HOLIDAY_BONUS_PRIV_50 -> {
                val bDays = bonusVacationCalendarDays ?: vacationCalendarDays
                val bBase = bonusVacationBasePayEuros ?: vacationBasePayEuros
                if (bDays > 0 && bBase > 0.0) {
                    bonusUsesCalDays = true
                    0.50 * (bBase * (1.0 + incrementPct))
                } else {
                    0.50 * referenceMonthlySalary * (1.0 + incrementPct)
                }
            }
            else -> null
        }

        if (incrementPct <= 0.0 && bonusEur == null) return null

        return VacationPayEstimate(
            incrementPercent = incrementPct,
            isCreditYearBasis = isCreditYearBasis,
            basisYear = basisYear,
            basisMonths = basisMonths,
            vacationCalendarDays = vacationCalendarDays.coerceAtLeast(0),
            vacationIncrementEuros = vacIncEur,
            holidayBonusMode = safeMode,
            holidayBonusEuros = bonusEur,
            holidayBonusUsesCalendarDays = bonusUsesCalDays
        )
    }

    fun formatEuros(amount: Double, en: Boolean): String {
        val safe = if (amount.isFinite()) amount else 0.0
        val sep = ShiftDomainUtils.decimalSeparator(en)
        val formatted = String.format(Locale.US, "%,.2f", safe)
            .replace(",", " ")
            .replace(".", sep)
        return "$formatted €"
    }
}
