package fi.numeron.vuorovahti

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Period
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

data class TaxHistoryEntry(
    val effectiveFrom: LocalDate,
    val taxPercent: Double
)

data class YearlyTaxCoverageInfo(
    val year: Int,
    val coveredDays: Int,
    val totalDaysInYear: Int,
    val coverageRatio: Double,
    val weightedAverageTaxPercent: Double?,
    val isSufficientForNet: Boolean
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
    val holidayBonusUsesCalendarDays: Boolean = false,
    val holidayBonusCreditMonths: Int = 12
)

data class ServiceDurationInfo(
    val years: Int,
    val months: Int,
    val totalMonths: Int
)

data class ServiceMilestone(
    val targetYears: Int,
    val effectiveDate: LocalDate,
    val kind: String,
    val bonusPercent: Int? = null,
    val vacationDays: Int? = null
)

data class ResolvedHolidayBonusRule(
    val effectiveMode: String,
    val creditMonths: Int,
    val vacationDaysHint: Int? = null,
    val serviceYearsAtMarch31: Int? = null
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

data class FringeBenefitEntry(
    val id: String,
    val name: String,
    val kind: String,
    val monthlyAmount: Double,
    val startDate: LocalDate,
    val endDate: LocalDate? = null
)

data class SalarySettingsSummaryLines(
    val primaryLine: String,
    val detailLine: String?,
    val isActive: Boolean
)

data class BenefitsImpactSummary(
    val taxFreeDeductionEuros: Double = 0.0,
    val taxableOnTopEuros: Double = 0.0,
    val netDeductionEuros: Double = 0.0,
    val activeCount: Int = 0
) {
    val hasAny: Boolean
        get() = taxFreeDeductionEuros > 0.005 || taxableOnTopEuros > 0.005 || netDeductionEuros > 0.005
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
    val hourlyBoostPercent: Int = 0,
    val taxFreeBenefitDeductionEuros: Double = 0.0,
    val taxableBenefitOnTopEuros: Double = 0.0,
    val netBenefitDeductionEuros: Double = 0.0,
    val cashGrossEuros: Double = grossEuros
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
    val coveredMonths: Int,
    val oneOffHolidayBonusIncludedEuros: Double = 0.0,
    val annualHolidayBonusEstimateEuros: Double = 0.0,
    val holidayBonusPayoutMonth: Int = ShiftAllowanceHelper.DEFAULT_HOLIDAY_BONUS_MONTH,
    val taxFreeBenefitsEuros: Double = 0.0,
    val taxableBenefitsOnTopEuros: Double = 0.0,
    val netBenefitDeductionsEuros: Double = 0.0,
    val taxableAnnualIncomeEuros: Double = annualGrossEuros
)

data class TaxIncomeLimitProgress(
    val limitEuros: Double,
    val currentGrossEuros: Double,
    val usedRatio: Double,
    val remainingEuros: Double,
    val projectedFullYearGrossEuros: Double?,
    val projectedExceedMonth: Int?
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

data class AllowanceTesRules(
    val profileKey: String,
    val isCustom: Boolean,
    val rateMode: String,
    val eveningStartHour: Int,
    val eveningEndHour: Int,
    val eveningRate: Double,
    val nightStartHour: Int,
    val nightEndHour: Int,
    val nightRate: Double,
    val saturdayStartHour: Int,
    val saturdayEndHour: Int,
    val saturdayRate: Double,
    val sundayRatePercent: Double,
    val eveStartHour: Int,
    val fullDayMajorEves: Boolean,
    val fullPeriodRegularMinutes: Int,
    val holidayReductionMinutes: Int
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

    const val ARKIPYHA_REDUCTION_MINUTES = 459 // 7 h 39 min (SOTE-TES / TPTES arkipyhälyhennys)
    const val FULL_PERIOD_REGULAR_MINUTES = 6885 // 114 h 45 min (SOTE-TES / HYVTES / KVTES / TPTES 3 vko jaksotyö)
    const val SOSTES_ARKIPYHA_REDUCTION_MINUTES = 460 // 7 h 40 min (SOSTES arkipyhälyhennys)
    const val SOSTES_PERIOD_REGULAR_MINUTES = 6900 // 115 h 00 min (SOSTES 3 vko jaksotyö)
    const val TES_PROFILE_SOTE = "sote"
    const val TES_PROFILE_SOSTES = "sostes"
    const val TES_PROFILE_TPTES = "tptes"
    const val TES_PROFILE_CUSTOM = "custom"
    const val ALLOWANCE_RATE_MODE_PERCENT = "pct"
    const val ALLOWANCE_RATE_MODE_EURO = "eur"
    const val MAX_CUSTOM_ALLOWANCE_PERCENT = 300.0
    const val MAX_CUSTOM_ALLOWANCE_EURO = 100.0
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

    fun isMajorFullDayEve(date: LocalDate): Boolean {
        if (date.monthValue == 12 && date.dayOfMonth == 24) return true
        val easterSat = FinnishHolidays.easterSunday(date.year).minusDays(1)
        if (date == easterSat) return true
        val midsummerEve = LocalDate.of(date.year, 6, 20)
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            .minusDays(1)
        return date == midsummerEve
    }

    fun presetRulesForProfile(profileKey: String): AllowanceTesRules = when (profileKey) {
        TES_PROFILE_SOSTES -> AllowanceTesRules(
            profileKey = TES_PROFILE_SOSTES,
            isCustom = false,
            rateMode = ALLOWANCE_RATE_MODE_PERCENT,
            eveningStartHour = 18,
            eveningEndHour = 21,
            eveningRate = 15.0,
            nightStartHour = 21,
            nightEndHour = 6,
            nightRate = 40.0,
            saturdayStartHour = 6,
            saturdayEndHour = 20,
            saturdayRate = 25.0,
            sundayRatePercent = 100.0,
            eveStartHour = 20,
            fullDayMajorEves = true,
            fullPeriodRegularMinutes = SOSTES_PERIOD_REGULAR_MINUTES,
            holidayReductionMinutes = SOSTES_ARKIPYHA_REDUCTION_MINUTES
        )
        TES_PROFILE_TPTES -> AllowanceTesRules(
            profileKey = TES_PROFILE_TPTES,
            isCustom = false,
            rateMode = ALLOWANCE_RATE_MODE_PERCENT,
            eveningStartHour = 18,
            eveningEndHour = 22,
            eveningRate = 15.0,
            nightStartHour = 22,
            nightEndHour = 7,
            nightRate = 45.0,
            saturdayStartHour = 7,
            saturdayEndHour = 18,
            saturdayRate = 20.0,
            sundayRatePercent = 100.0,
            eveStartHour = 18,
            fullDayMajorEves = true,
            fullPeriodRegularMinutes = FULL_PERIOD_REGULAR_MINUTES,
            holidayReductionMinutes = ARKIPYHA_REDUCTION_MINUTES
        )
        else -> AllowanceTesRules(
            profileKey = TES_PROFILE_SOTE,
            isCustom = false,
            rateMode = ALLOWANCE_RATE_MODE_PERCENT,
            eveningStartHour = 18,
            eveningEndHour = 22,
            eveningRate = 15.0,
            nightStartHour = 22,
            nightEndHour = 7,
            nightRate = 40.0,
            saturdayStartHour = 6,
            saturdayEndHour = 18,
            saturdayRate = 20.0,
            sundayRatePercent = 100.0,
            eveStartHour = 18,
            fullDayMajorEves = true,
            fullPeriodRegularMinutes = FULL_PERIOD_REGULAR_MINUTES,
            holidayReductionMinutes = ARKIPYHA_REDUCTION_MINUTES
        )
    }

    internal fun sanitizeCustomRules(raw: AllowanceTesRules): AllowanceTesRules {
        val safeMode = if (raw.rateMode == ALLOWANCE_RATE_MODE_EURO) ALLOWANCE_RATE_MODE_EURO else ALLOWANCE_RATE_MODE_PERCENT
        val maxRate = if (safeMode == ALLOWANCE_RATE_MODE_EURO) MAX_CUSTOM_ALLOWANCE_EURO else MAX_CUSTOM_ALLOWANCE_PERCENT
        val safeEve = when (raw.eveStartHour) {
            18, 20, 24 -> raw.eveStartHour
            in 0..23 -> raw.eveStartHour
            else -> 24
        }
        return AllowanceTesRules(
            profileKey = TES_PROFILE_CUSTOM,
            isCustom = true,
            rateMode = safeMode,
            eveningStartHour = raw.eveningStartHour.coerceIn(0, 23),
            eveningEndHour = raw.eveningEndHour.coerceIn(0, 24),
            eveningRate = raw.eveningRate.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(maxRate) ?: 0.0,
            nightStartHour = raw.nightStartHour.coerceIn(0, 23),
            nightEndHour = raw.nightEndHour.coerceIn(0, 24),
            nightRate = raw.nightRate.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(maxRate) ?: 0.0,
            saturdayStartHour = raw.saturdayStartHour.coerceIn(0, 23),
            saturdayEndHour = raw.saturdayEndHour.coerceIn(0, 24),
            saturdayRate = raw.saturdayRate.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(maxRate) ?: 0.0,
            sundayRatePercent = raw.sundayRatePercent.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(MAX_CUSTOM_ALLOWANCE_PERCENT) ?: 100.0,
            eveStartHour = safeEve,
            fullDayMajorEves = raw.fullDayMajorEves,
            fullPeriodRegularMinutes = raw.fullPeriodRegularMinutes.coerceIn(60 * 60, 140 * 60),
            holidayReductionMinutes = raw.holidayReductionMinutes.coerceIn(0, 12 * 60)
        )
    }

    internal fun serializeCustomRulesPure(rules: AllowanceTesRules): String {
        val safe = sanitizeCustomRules(rules)
        return JSONObject().apply {
            put("rateMode", safe.rateMode)
            put("evS", safe.eveningStartHour)
            put("evE", safe.eveningEndHour)
            put("evR", safe.eveningRate)
            put("niS", safe.nightStartHour)
            put("niE", safe.nightEndHour)
            put("niR", safe.nightRate)
            put("saS", safe.saturdayStartHour)
            put("saE", safe.saturdayEndHour)
            put("saR", safe.saturdayRate)
            put("suR", safe.sundayRatePercent)
            put("eveS", safe.eveStartHour)
            put("majorEves", safe.fullDayMajorEves)
            put("periodMin", safe.fullPeriodRegularMinutes)
            put("holMin", safe.holidayReductionMinutes)
        }.toString()
    }

    internal fun parseCustomRulesPure(raw: String?): AllowanceTesRules? {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.isEmpty()) return null
        return try {
            val obj = JSONObject(trimmed)
            val base = presetRulesForProfile(TES_PROFILE_SOTE)
            sanitizeCustomRules(
                AllowanceTesRules(
                    profileKey = TES_PROFILE_CUSTOM,
                    isCustom = true,
                    rateMode = obj.optString("rateMode", ALLOWANCE_RATE_MODE_PERCENT),
                    eveningStartHour = obj.optInt("evS", base.eveningStartHour),
                    eveningEndHour = obj.optInt("evE", base.eveningEndHour),
                    eveningRate = obj.optDouble("evR", base.eveningRate),
                    nightStartHour = obj.optInt("niS", base.nightStartHour),
                    nightEndHour = obj.optInt("niE", base.nightEndHour),
                    nightRate = obj.optDouble("niR", base.nightRate),
                    saturdayStartHour = obj.optInt("saS", base.saturdayStartHour),
                    saturdayEndHour = obj.optInt("saE", base.saturdayEndHour),
                    saturdayRate = obj.optDouble("saR", base.saturdayRate),
                    sundayRatePercent = obj.optDouble("suR", base.sundayRatePercent),
                    eveStartHour = obj.optInt("eveS", base.eveStartHour),
                    fullDayMajorEves = obj.optBoolean("majorEves", base.fullDayMajorEves),
                    fullPeriodRegularMinutes = obj.optInt("periodMin", base.fullPeriodRegularMinutes),
                    holidayReductionMinutes = obj.optInt("holMin", base.holidayReductionMinutes)
                )
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getTesProfile(context: Context): String {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_TES_PROFILE), TES_PROFILE_SOTE)
            .orEmpty()
        return when (raw) {
            TES_PROFILE_SOSTES, TES_PROFILE_TPTES, TES_PROFILE_CUSTOM -> raw
            else -> TES_PROFILE_SOTE
        }
    }

    fun getStoredCustomRules(context: Context): AllowanceTesRules? {
        val raw = context.numeronPrefs().getString(prefKey(context, PREF_CUSTOM_RULES_JSON), "")
        return parseCustomRulesPure(raw)
    }

    fun getAllowanceTesRules(context: Context): AllowanceTesRules {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedTesRules
            if (cached != null && cachedTesRulesDemo == demo) {
                return cached
            }
        }
        val profile = getTesProfile(context)
        val resolved = if (profile == TES_PROFILE_CUSTOM) {
            getStoredCustomRules(context) ?: presetRulesForProfile(TES_PROFILE_SOTE).copy(
                profileKey = TES_PROFILE_CUSTOM,
                isCustom = true
            )
        } else {
            presetRulesForProfile(profile)
        }
        synchronized(salaryCacheLock) {
            cachedTesRulesDemo = demo
            cachedTesRules = resolved
        }
        return resolved
    }

    fun saveTesSettings(
        context: Context,
        profileKey: String,
        customRules: AllowanceTesRules? = null
    ) {
        val safeProfile = when (profileKey) {
            TES_PROFILE_SOSTES, TES_PROFILE_TPTES, TES_PROFILE_CUSTOM -> profileKey
            else -> TES_PROFILE_SOTE
        }
        val editor = context.numeronPrefs().edit()
        editor.putString(prefKey(context, PREF_TES_PROFILE), safeProfile)
        if (customRules != null) {
            editor.putString(prefKey(context, PREF_CUSTOM_RULES_JSON), serializeCustomRulesPure(customRules))
        }
        editor.apply()
        invalidateSalaryCache()
    }

    private fun fmtHour2(h: Int): String = String.format(Locale.US, "%02d", h.coerceIn(0, 24))

    private fun formatRuleRateTag(context: Context, rate: Double, isEuro: Boolean): String {
        val en = DemoModeHelper.isEnglish(context)
        return if (isEuro) {
            "${ShiftDomainUtils.formatDecimal(rate, en, 2)} €/h"
        } else {
            val rounded = Math.round(rate)
            val numStr = if (abs(rate - rounded.toDouble()) < 0.05) {
                rounded.toString()
            } else {
                ShiftDomainUtils.formatDecimal(rate, en, 1)
            }
            "$numStr %"
        }
    }

    fun formatTesProfileName(context: Context, profileKey: String, short: Boolean = false): String = when (profileKey) {
        TES_PROFILE_SOSTES -> DemoModeHelper.str(context, R.string.tes_profile_sostes_name)
        TES_PROFILE_TPTES -> DemoModeHelper.str(context, R.string.tes_profile_tptes_name)
        TES_PROFILE_CUSTOM -> DemoModeHelper.str(context, if (short) R.string.tes_profile_custom_short else R.string.tes_profile_custom_name)
        else -> DemoModeHelper.str(context, if (short) R.string.tes_profile_sote_short else R.string.tes_profile_sote_name)
    }

    fun formatAllowanceCardHeader(context: Context): String =
        DemoModeHelper.str(context, R.string.allowance_card_header_fmt)

    fun formatMonthAllowanceCardHeader(
        context: Context,
        monthValue: Int
    ): String {
        val months = DemoModeHelper.strArray(context, R.array.months_full)
        val monthName = months.getOrNull(monthValue - 1)?.takeIf { it.isNotBlank() }
            ?: return formatAllowanceCardHeader(context)
        return DemoModeHelper.str(context, R.string.allowance_card_header_month_fmt, monthName)
    }

    fun formatPeriodAllowanceCardHeader(
        context: Context,
        periodTag: String
    ): String {
        val cleanTag = periodTag.trim()
        if (cleanTag.isEmpty()) return formatAllowanceCardHeader(context)
        return DemoModeHelper.str(context, R.string.allowance_card_header_period_fmt, cleanTag)
    }

    fun formatEveningAllowanceLabel(context: Context, rules: AllowanceTesRules = getAllowanceTesRules(context)): String {
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        return DemoModeHelper.str(
            context,
            R.string.allowance_row_evening_fmt,
            fmtHour2(rules.eveningStartHour),
            fmtHour2(rules.eveningEndHour),
            formatRuleRateTag(context, rules.eveningRate, isEuro)
        )
    }

    fun formatNightAllowanceLabel(context: Context, rules: AllowanceTesRules = getAllowanceTesRules(context)): String {
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        return DemoModeHelper.str(
            context,
            R.string.allowance_row_night_fmt,
            fmtHour2(rules.nightStartHour),
            fmtHour2(rules.nightEndHour),
            formatRuleRateTag(context, rules.nightRate, isEuro)
        )
    }

    fun formatSaturdayAllowanceLabel(context: Context, rules: AllowanceTesRules = getAllowanceTesRules(context)): String {
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        return DemoModeHelper.str(
            context,
            R.string.allowance_row_saturday_fmt,
            fmtHour2(rules.saturdayStartHour),
            fmtHour2(rules.saturdayEndHour),
            formatRuleRateTag(context, rules.saturdayRate, isEuro)
        )
    }

    fun formatSundayAllowanceLabel(context: Context, rules: AllowanceTesRules = getAllowanceTesRules(context)): String {
        val rateTag = formatRuleRateTag(context, rules.sundayRatePercent, isEuro = false)
        return if (rules.eveStartHour in 0..23) {
            DemoModeHelper.str(context, R.string.allowance_row_sunday_eve_fmt, fmtHour2(rules.eveStartHour), rateTag)
        } else {
            DemoModeHelper.str(context, R.string.allowance_row_sunday_only_fmt, rateTag)
        }
    }

    fun formatTesRulesSummary(context: Context, rules: AllowanceTesRules): String {
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        val parts = ArrayList<String>(5)
        if (rules.eveningRate > 0.0 && rules.eveningStartHour != rules.eveningEndHour) {
            parts.add(
                DemoModeHelper.str(
                    context,
                    R.string.tes_summary_part_ev,
                    fmtHour2(rules.eveningStartHour),
                    fmtHour2(rules.eveningEndHour),
                    formatRuleRateTag(context, rules.eveningRate, isEuro)
                )
            )
        }
        if (rules.nightRate > 0.0 && rules.nightStartHour != rules.nightEndHour) {
            parts.add(
                DemoModeHelper.str(
                    context,
                    R.string.tes_summary_part_ni,
                    fmtHour2(rules.nightStartHour),
                    fmtHour2(rules.nightEndHour),
                    formatRuleRateTag(context, rules.nightRate, isEuro)
                )
            )
        }
        if (rules.saturdayRate > 0.0 && rules.saturdayStartHour != rules.saturdayEndHour) {
            parts.add(
                DemoModeHelper.str(
                    context,
                    R.string.tes_summary_part_sa,
                    fmtHour2(rules.saturdayStartHour),
                    fmtHour2(rules.saturdayEndHour),
                    formatRuleRateTag(context, rules.saturdayRate, isEuro)
                )
            )
        }
        if (rules.sundayRatePercent > 0.0) {
            parts.add(
                DemoModeHelper.str(
                    context,
                    R.string.tes_summary_part_su,
                    formatRuleRateTag(context, rules.sundayRatePercent, isEuro = false)
                )
            )
        }
        if (!rules.isCustom) {
            parts.add(
                DemoModeHelper.str(
                    context,
                    R.string.tes_summary_part_period,
                    formatMinutesAsHoursAndMins(context, rules.fullPeriodRegularMinutes)
                )
            )
        }
        return parts.joinToString(" • ")
    }

    fun computeRangeAllowances(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        zone: ZoneId = ZoneId.systemDefault()
    ): ShiftAllowanceSummary = computeRangeAllowances(
        startDate = startDate,
        endDate = endDate,
        dayMap = dayMap,
        zone = zone,
        rules = getAllowanceTesRules(context)
    )

    fun computeRangeAllowances(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        zone: ZoneId = ZoneId.systemDefault(),
        rules: AllowanceTesRules = presetRulesForProfile(TES_PROFILE_SOTE)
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

                        // Iltatyö (aktiivinen TES / omat lisät)
                        if (rules.eveningRate > 0.0) {
                            eveningMin += overlapClockRange(segStart, segEnd, rules.eveningStartHour, rules.eveningEndHour)
                        }

                        // Yötyö (tukee myös yön ylittäviä välejä, esim. 22–07 tai 21–06)
                        if (rules.nightRate > 0.0) {
                            nightMin += overlapClockRange(segStart, segEnd, rules.nightStartHour, rules.nightEndHour)
                        }

                        // Sunnuntai / virallinen pyhä / suuret aatot vs. lauantai & aattoilta
                        val isFullDaySunday = isSundayOrOfficialHoliday(curDate) ||
                            (rules.fullDayMajorEves && isMajorFullDayEve(curDate))
                        if (isFullDaySunday) {
                            if (rules.sundayRatePercent > 0.0) {
                                sundayMin += minsInSeg
                            }
                        } else {
                            val hasEveTonight = rules.sundayRatePercent > 0.0 &&
                                rules.eveStartHour in 0..23 &&
                                isEveOfSundayOrHoliday(curDate)
                            if (hasEveTonight) {
                                sundayMin += overlap(segStart, segEnd, rules.eveStartHour * 60, 24 * 60)
                            }
                            if (curDate.dayOfWeek == DayOfWeek.SATURDAY && rules.saturdayRate > 0.0) {
                                val satEnd = if (hasEveTonight && rules.saturdayEndHour > rules.eveStartHour) {
                                    rules.eveStartHour
                                } else {
                                    rules.saturdayEndHour
                                }
                                if (rules.saturdayStartHour < satEnd) {
                                    saturdayMin += overlap(segStart, segEnd, rules.saturdayStartHour * 60, satEnd * 60)
                                }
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

    private fun overlapClockRange(segStart: Int, segEnd: Int, startHour: Int, endHour: Int): Int {
        val sH = startHour.coerceIn(0, 23)
        val eH = endHour.coerceIn(0, 24)
        if (sH == eH) return 0
        return if (sH < eH) {
            overlap(segStart, segEnd, sH * 60, eH * 60)
        } else {
            overlap(segStart, segEnd, sH * 60, 24 * 60) + overlap(segStart, segEnd, 0, eH * 60)
        }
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
    const val HOLIDAY_BONUS_AUTO = "auto"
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
    const val MAX_TAX_INCOME_LIMIT_EUROS = 500_000.0
    const val BENEFIT_KIND_TAX_FREE_DEDUCTION = "tax_free_ded"
    const val BENEFIT_KIND_TAXABLE_ON_TOP = "taxable_top"
    const val BENEFIT_KIND_NET_DEDUCTION = "net_ded"
    const val MAX_BENEFIT_MONTHLY_EUROS = 2500.0
    private const val MAX_BENEFITS_COUNT = 24
    private const val WEEKDAY_MONTHLY_DIVISOR = 21.5

    private const val PREF_ESTIMATES_ENABLED = PrefKeys.ALLOWANCE_ESTIMATES_ENABLED
    private const val PREF_SALARY_MODE = PrefKeys.ALLOWANCE_SALARY_MODE
    private const val PREF_SALARY_VALUE = PrefKeys.ALLOWANCE_SALARY_VALUE
    private const val PREF_MONTHLY_DIVISOR = PrefKeys.ALLOWANCE_MONTHLY_DIVISOR
    private const val PREF_SALARY_HISTORY = PrefKeys.ALLOWANCE_SALARY_HISTORY_JSON
    private const val PREF_HOLIDAY_BONUS_MODE = PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MODE
    private const val PREF_HOLIDAY_BONUS_MONTH = PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MONTH
    private const val PREF_SERVICE_START_DATE = PrefKeys.ALLOWANCE_SERVICE_START_DATE
    private const val PREF_AUTO_EXPERIENCE_BONUS = PrefKeys.ALLOWANCE_AUTO_EXPERIENCE_BONUS
    private const val PREF_WORK_TIME_PERCENT = PrefKeys.ALLOWANCE_WORK_TIME_PERCENT
    private const val PREF_PERIOD_WORK_PERCENT_JSON = PrefKeys.ALLOWANCE_PERIOD_WORK_PERCENT_JSON
    private const val PREF_WORK_PERCENT_HISTORY_JSON = PrefKeys.ALLOWANCE_WORK_PERCENT_HISTORY_JSON
    private const val PREF_DISMISSED_WORK_PCT_HINTS = PrefKeys.DISMISSED_WORK_PCT_HINT_PERIODS
    private const val PREF_PAYDAY_DAY = PrefKeys.ALLOWANCE_PAYDAY_DAY
    private const val PREF_PAYOUT_RULE = PrefKeys.ALLOWANCE_PAYOUT_RULE
    private const val PREF_PERIOD_PAYOUT_OVERRIDES_JSON = PrefKeys.ALLOWANCE_PERIOD_PAYOUT_OVERRIDES_JSON
    const val MIN_PAST_YEAR_TAX_COVERAGE_RATIO = 0.45
    private const val PREF_TAX_PERCENT = PrefKeys.ALLOWANCE_TAX_PERCENT
    private const val PREF_TAX_HISTORY_JSON = PrefKeys.ALLOWANCE_TAX_HISTORY_JSON
    private const val PREF_INCLUDE_STATUTORY = PrefKeys.ALLOWANCE_INCLUDE_STATUTORY_DEDUCTIONS
    private const val PREF_STATUTORY_PERCENT = PrefKeys.ALLOWANCE_STATUTORY_DEDUCTIONS_PERCENT
    private const val PREF_UNION_FEE_PERCENT = PrefKeys.ALLOWANCE_UNION_FEE_PERCENT
    private const val PREF_UNION_FEE_MODE = PrefKeys.ALLOWANCE_UNION_FEE_MODE
    private const val PREF_TAX_INCOME_LIMIT_EUROS = PrefKeys.ALLOWANCE_TAX_INCOME_LIMIT_EUROS
    private const val PREF_TES_PROFILE = PrefKeys.ALLOWANCE_TES_PROFILE
    private const val PREF_CUSTOM_RULES_JSON = PrefKeys.ALLOWANCE_CUSTOM_RULES_JSON
    private const val PREF_TAX_INCOME_LIMITS_JSON = PrefKeys.ALLOWANCE_TAX_INCOME_LIMITS_JSON
    private const val PREF_BENEFITS_JSON = PrefKeys.ALLOWANCE_BENEFITS_JSON


    internal val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)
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
    private var cachedTaxHistoryDemo: Boolean? = null
    private var cachedTaxHistoryEntries: List<TaxHistoryEntry>? = null
    private var cachedTesRulesDemo: Boolean? = null
    private var cachedTesRules: AllowanceTesRules? = null
    private var cachedBenefitsDemo: Boolean? = null
    private var cachedBenefitsList: List<FringeBenefitEntry>? = null
    private var cachedServiceStartDemo: Boolean? = null
    private var cachedServiceStartLoaded: Boolean = false
    private var cachedServiceStartDate: LocalDate? = null
    private var cachedAutoExpDemo: Boolean? = null
    private var cachedAutoExpEnabled: Boolean? = null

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
            cachedTaxHistoryDemo = null
            cachedTaxHistoryEntries = null
            cachedTesRulesDemo = null
            cachedTesRules = null
            cachedBenefitsDemo = null
            cachedBenefitsList = null
            cachedServiceStartDemo = null
            cachedServiceStartLoaded = false
            cachedServiceStartDate = null
            cachedAutoExpDemo = null
            cachedAutoExpEnabled = null
            version++
        }
    }

    private fun prefKey(context: Context, baseKey: String): String =
        ShiftDomainUtils.demoScopedPrefKey(context, baseKey)

    internal val PERIOD_WORK_PERCENT_OVERRIDE_PREF_KEYS: List<String> = listOf(
        PREF_PERIOD_WORK_PERCENT_JSON,
        PREF_DISMISSED_WORK_PCT_HINTS
    )

    internal val SALARY_SETTINGS_CLEAR_PREF_KEYS: List<String> = listOf(
        PREF_SALARY_MODE,
        PREF_SALARY_VALUE,
        PREF_MONTHLY_DIVISOR,
        PREF_SALARY_HISTORY,
        PREF_HOLIDAY_BONUS_MODE,
        PREF_HOLIDAY_BONUS_MONTH,
        PREF_SERVICE_START_DATE,
        PREF_AUTO_EXPERIENCE_BONUS,
        PREF_WORK_TIME_PERCENT,
        PREF_PERIOD_WORK_PERCENT_JSON,
        PREF_WORK_PERCENT_HISTORY_JSON,
        PREF_DISMISSED_WORK_PCT_HINTS,
        PREF_PAYDAY_DAY,
        PREF_PAYOUT_RULE,
        PREF_PERIOD_PAYOUT_OVERRIDES_JSON,
        PREF_TAX_PERCENT,
        PREF_TAX_HISTORY_JSON,
        PREF_INCLUDE_STATUTORY,
        PREF_STATUTORY_PERCENT,
        PREF_UNION_FEE_PERCENT,
        PREF_UNION_FEE_MODE,
        PREF_TAX_INCOME_LIMIT_EUROS,
        PREF_TAX_INCOME_LIMITS_JSON,
        PREF_TES_PROFILE,
        PREF_CUSTOM_RULES_JSON,
        PREF_BENEFITS_JSON
    )

    fun clearDemoSalarySettings(context: Context) {
        val editor = context.numeronPrefs().edit()
            .remove("demo_$PREF_ESTIMATES_ENABLED")
        for (k in SALARY_SETTINGS_CLEAR_PREF_KEYS) {
            editor.remove("demo_$k")
        }
        editor.apply()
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
        HOLIDAY_BONUS_AUTO,
        HOLIDAY_BONUS_KT_4,
        HOLIDAY_BONUS_KT_5,
        HOLIDAY_BONUS_KT_6,
        HOLIDAY_BONUS_PRIV_50 -> raw
        else -> HOLIDAY_BONUS_NONE
    }

    internal fun computeServiceDurationPure(serviceStart: LocalDate, refDate: LocalDate): ServiceDurationInfo {
        if (refDate.isBefore(serviceStart)) return ServiceDurationInfo(0, 0, 0)
        val p = Period.between(serviceStart, refDate)
        val yrs = p.years.coerceAtLeast(0)
        val mos = p.months.coerceAtLeast(0)
        return ServiceDurationInfo(years = yrs, months = mos, totalMonths = yrs * 12 + mos)
    }

    internal fun computeServiceStartFromDurationPure(refDate: LocalDate, years: Int, months: Int): LocalDate {
        val safeY = years.coerceIn(0, 60)
        val safeM = months.coerceIn(0, 11)
        return refDate.minusYears(safeY.toLong()).minusMonths(safeM.toLong())
    }

    internal fun resolveExperienceBonusEffectiveDatePure(serviceStart: LocalDate, requiredYears: Int): LocalDate {
        val completedDay = serviceStart.plusYears(requiredYears.coerceAtLeast(1).toLong()).minusDays(1)
        return completedDay.withDayOfMonth(1).plusMonths(1)
    }

    internal fun resolveExperienceBonusPercentPure(
        serviceStart: LocalDate?,
        date: LocalDate,
        tesProfile: String,
        enabled: Boolean
    ): Double {
        if (!enabled || serviceStart == null || date.isBefore(serviceStart)) return 0.0
        return when (tesProfile) {
            TES_PROFILE_SOTE -> {
                val d10 = resolveExperienceBonusEffectiveDatePure(serviceStart, 10)
                val d5 = resolveExperienceBonusEffectiveDatePure(serviceStart, 5)
                when {
                    !date.isBefore(d10) -> 8.0
                    !date.isBefore(d5) -> 3.0
                    else -> 0.0
                }
            }
            TES_PROFILE_TPTES -> {
                val d7 = resolveExperienceBonusEffectiveDatePure(serviceStart, 7)
                val d4 = resolveExperienceBonusEffectiveDatePure(serviceStart, 4)
                when {
                    !date.isBefore(d7) -> 11.0
                    !date.isBefore(d4) -> 6.0
                    else -> 0.0
                }
            }
            else -> 0.0
        }
    }

    internal fun resolveNextServiceMilestonePure(
        serviceStart: LocalDate,
        today: LocalDate,
        tesProfile: String
    ): ServiceMilestone? {
        val candidates = ArrayList<ServiceMilestone>(4)
        when (tesProfile) {
            TES_PROFILE_SOTE -> {
                val completed1 = serviceStart.plusYears(1).minusDays(1)
                val mar31Year1 = if (completed1.monthValue > 3) completed1.year + 1 else completed1.year
                val d1Holiday = LocalDate.of(mar31Year1, 3, 31)
                if (!d1Holiday.isBefore(today)) {
                    candidates.add(ServiceMilestone(1, d1Holiday, "HOLIDAY_TIER", bonusPercent = 5, vacationDays = 28))
                }
                val d5 = resolveExperienceBonusEffectiveDatePure(serviceStart, 5)
                if (!d5.isBefore(today)) {
                    candidates.add(ServiceMilestone(5, d5, "EXP_BONUS", bonusPercent = 3))
                }
                val d10 = resolveExperienceBonusEffectiveDatePure(serviceStart, 10)
                if (!d10.isBefore(today)) {
                    candidates.add(ServiceMilestone(10, d10, "EXP_BONUS", bonusPercent = 8))
                }
                val completed15 = serviceStart.plusYears(15).minusDays(1)
                val mar31Year = if (completed15.monthValue > 3) {
                    completed15.year + 1
                } else {
                    completed15.year
                }
                val d15Holiday = LocalDate.of(mar31Year, 3, 31)
                if (!d15Holiday.isBefore(today)) {
                    candidates.add(ServiceMilestone(15, d15Holiday, "HOLIDAY_TIER", bonusPercent = 6, vacationDays = 38))
                }
            }
            TES_PROFILE_TPTES -> {
                val d4 = resolveExperienceBonusEffectiveDatePure(serviceStart, 4)
                if (!d4.isBefore(today)) {
                    candidates.add(ServiceMilestone(4, d4, "EXP_BONUS", bonusPercent = 6))
                }
                val d7 = resolveExperienceBonusEffectiveDatePure(serviceStart, 7)
                if (!d7.isBefore(today)) {
                    candidates.add(ServiceMilestone(7, d7, "EXP_BONUS", bonusPercent = 11))
                }
            }
            TES_PROFILE_SOSTES -> {
                for (yrs in listOf(5, 8, 11)) {
                    val dt = resolveExperienceBonusEffectiveDatePure(serviceStart, yrs)
                    if (!dt.isBefore(today)) {
                        candidates.add(ServiceMilestone(yrs, dt, "SOSTES_STEP"))
                    }
                }
            }
        }
        return candidates.minByOrNull { it.effectiveDate }
    }

    fun formatServiceMilestone(context: Context, milestone: ServiceMilestone): String {
        val dateStr = milestone.effectiveDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
        return when (milestone.kind) {
            "EXP_BONUS" -> DemoModeHelper.str(
                context,
                R.string.service_milestone_exp,
                milestone.targetYears,
                milestone.bonusPercent ?: 0,
                dateStr
            )
            "HOLIDAY_TIER" -> DemoModeHelper.str(
                context,
                R.string.service_milestone_holiday,
                milestone.targetYears,
                milestone.bonusPercent ?: 6,
                milestone.vacationDays ?: 38,
                dateStr
            )
            else -> DemoModeHelper.str(
                context,
                R.string.service_milestone_sostes,
                milestone.targetYears,
                dateStr
            )
        }
    }

    internal fun resolveHolidayBonusRuleForYearPure(
        configuredMode: String,
        serviceStart: LocalDate?,
        year: Int,
        tesProfile: String
    ): ResolvedHolidayBonusRule {
        val safeMode = normalizeHolidayBonusMode(configuredMode)
        if (safeMode != HOLIDAY_BONUS_AUTO) {
            return ResolvedHolidayBonusRule(effectiveMode = safeMode, creditMonths = 12)
        }
        if (serviceStart == null) {
            return ResolvedHolidayBonusRule(effectiveMode = HOLIDAY_BONUS_NONE, creditMonths = 0)
        }
        val creditStart = LocalDate.of(year - 1, 4, 1)
        val march31 = LocalDate.of(year, 3, 31)
        if (serviceStart.isAfter(march31)) {
            return ResolvedHolidayBonusRule(effectiveMode = HOLIDAY_BONUS_NONE, creditMonths = 0, serviceYearsAtMarch31 = 0)
        }
        val creditMonths = if (!serviceStart.isAfter(creditStart)) {
            12
        } else {
            val firstQualifyingYm = if (serviceStart.dayOfMonth <= 16) {
                YearMonth.from(serviceStart)
            } else {
                YearMonth.from(serviceStart).plusMonths(1)
            }
            val endYm = YearMonth.of(year, 3)
            if (firstQualifyingYm.isAfter(endYm)) {
                0
            } else {
                (ChronoUnit.MONTHS.between(firstQualifyingYm, endYm).toInt() + 1).coerceIn(0, 12)
            }
        }
        if (creditMonths <= 0) {
            return ResolvedHolidayBonusRule(effectiveMode = HOLIDAY_BONUS_NONE, creditMonths = 0, serviceYearsAtMarch31 = 0)
        }
        val yearsAtMarch31 = computeServiceDurationPure(serviceStart, march31.plusDays(1)).years
        if (tesProfile == TES_PROFILE_SOSTES || tesProfile == TES_PROFILE_TPTES) {
            val vacDays = if (yearsAtMarch31 >= 1) {
                Math.round(creditMonths * 2.5).toInt()
            } else {
                creditMonths * 2
            }
            return ResolvedHolidayBonusRule(
                effectiveMode = HOLIDAY_BONUS_PRIV_50,
                creditMonths = creditMonths,
                vacationDaysHint = vacDays,
                serviceYearsAtMarch31 = yearsAtMarch31
            )
        }
        return when {
            yearsAtMarch31 >= 15 -> ResolvedHolidayBonusRule(
                effectiveMode = HOLIDAY_BONUS_KT_6,
                creditMonths = creditMonths,
                vacationDaysHint = if (creditMonths == 12) 38 else Math.round(38.0 * creditMonths / 12.0).toInt(),
                serviceYearsAtMarch31 = yearsAtMarch31
            )
            yearsAtMarch31 >= 10 -> ResolvedHolidayBonusRule(
                effectiveMode = HOLIDAY_BONUS_KT_5,
                creditMonths = creditMonths,
                vacationDaysHint = if (creditMonths == 12) 30 else Math.round(30.0 * creditMonths / 12.0).toInt(),
                serviceYearsAtMarch31 = yearsAtMarch31
            )
            yearsAtMarch31 >= 1 -> ResolvedHolidayBonusRule(
                effectiveMode = HOLIDAY_BONUS_KT_5,
                creditMonths = creditMonths,
                vacationDaysHint = if (creditMonths == 12) 28 else Math.round(28.0 * creditMonths / 12.0).toInt(),
                serviceYearsAtMarch31 = yearsAtMarch31
            )
            else -> ResolvedHolidayBonusRule(
                effectiveMode = HOLIDAY_BONUS_KT_4,
                creditMonths = creditMonths,
                vacationDaysHint = if (creditMonths == 12) 23 else Math.round(23.0 * creditMonths / 12.0).toInt(),
                serviceYearsAtMarch31 = yearsAtMarch31
            )
        }
    }

    fun getServiceStartDate(context: Context): LocalDate? {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            if (cachedServiceStartLoaded && cachedServiceStartDemo == demo) {
                return cachedServiceStartDate
            }
        }
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_SERVICE_START_DATE), "")
            .orEmpty()
            .trim()
        val parsed = if (raw.isNotEmpty()) {
            try { LocalDate.parse(raw) } catch (_: Exception) { null }
        } else {
            null
        }
        synchronized(salaryCacheLock) {
            cachedServiceStartDemo = demo
            cachedServiceStartLoaded = true
            cachedServiceStartDate = parsed
        }
        return parsed
    }

    fun isAutoExperienceBonusEnabled(context: Context): Boolean {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedAutoExpEnabled
            if (cached != null && cachedAutoExpDemo == demo) {
                return cached
            }
        }
        val value = context.numeronPrefs()
            .getBoolean(prefKey(context, PREF_AUTO_EXPERIENCE_BONUS), false)
        synchronized(salaryCacheLock) {
            cachedAutoExpDemo = demo
            cachedAutoExpEnabled = value
        }
        return value
    }

    fun saveServiceSettings(
        context: Context,
        serviceStartDate: LocalDate?,
        autoExperienceBonus: Boolean
    ) {
        val editor = context.numeronPrefs().edit()
        if (serviceStartDate != null) {
            editor.putString(prefKey(context, PREF_SERVICE_START_DATE), serviceStartDate.toString())
            editor.putBoolean(prefKey(context, PREF_AUTO_EXPERIENCE_BONUS), autoExperienceBonus)
        } else {
            editor.remove(prefKey(context, PREF_SERVICE_START_DATE))
            editor.putBoolean(prefKey(context, PREF_AUTO_EXPERIENCE_BONUS), false)
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun resolveHolidayBonusRuleForYear(context: Context, year: Int): ResolvedHolidayBonusRule {
        return resolveHolidayBonusRuleForYearPure(
            configuredMode = getHolidayBonusMode(context),
            serviceStart = getServiceStartDate(context),
            year = year,
            tesProfile = getTesProfile(context)
        )
    }

    fun resolveExperienceBonusPercentForDate(context: Context, date: LocalDate = LocalDate.now()): Double {
        return resolveExperienceBonusPercentPure(
            serviceStart = getServiceStartDate(context),
            date = date,
            tesProfile = getTesProfile(context),
            enabled = isAutoExperienceBonusEnabled(context)
        )
    }

    internal fun applyExperienceBonusToEntry(
        context: Context,
        entry: SalaryHistoryEntry,
        date: LocalDate
    ): SalaryHistoryEntry {
        if (entry.mode != SALARY_MODE_MONTHLY) return entry
        val pct = resolveExperienceBonusPercentForDate(context, date)
        if (pct <= 0.0) return entry
        return entry.copy(value = entry.value * (1.0 + pct / 100.0))
    }

    private fun hasExperienceBonusStepInRange(context: Context, startDate: LocalDate, endDate: LocalDate): Boolean {
        if (!isAutoExperienceBonusEnabled(context)) return false
        val start = getServiceStartDate(context) ?: return false
        val thresholds = when (getTesProfile(context)) {
            TES_PROFILE_SOTE -> listOf(5, 10)
            TES_PROFILE_TPTES -> listOf(4, 7)
            else -> return false
        }
        return thresholds.any { yrs ->
            val eff = resolveExperienceBonusEffectiveDatePure(start, yrs)
            eff.isAfter(startDate) && !eff.isAfter(endDate)
        }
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
        val rule = resolveHolidayBonusRuleForYear(context, ym.year)
        if (rule.effectiveMode == HOLIDAY_BONUS_NONE || rule.creditMonths <= 0) return false
        if (ym.monthValue != getHolidayBonusMonth(context)) return false
        return hasMonthlySalaryForDate(context, ym.atEndOfMonth())
    }

    fun formatSettingsSummaryLines(context: Context): SalarySettingsSummaryLines {
        val en = DemoModeHelper.isEnglish(context)
        val tesKey = getTesProfile(context)
        val nonDefaultTes = if (tesKey != TES_PROFILE_SOTE) {
            formatTesProfileName(context, tesKey, short = true)
        } else {
            null
        }
        if (!isSalaryEstimatesEnabled(context)) {
            return SalarySettingsSummaryLines(
                primaryLine = DemoModeHelper.str(context, R.string.salary_settings_status_off),
                detailLine = nonDefaultTes,
                isActive = false
            )
        }
        val entry = getCurrentEffectiveSalary(context)
            ?: return SalarySettingsSummaryLines(
                primaryLine = DemoModeHelper.str(context, R.string.salary_settings_status_empty),
                detailLine = nonDefaultTes,
                isActive = false
            )

        val primaryParts = ArrayList<String>(3)
        val detailParts = ArrayList<String>(6)
        if (entry.mode == SALARY_MODE_HOURLY) {
            primaryParts.add("${formatEuros(entry.value, en)}/h")
        } else {
            val expPctNow = resolveExperienceBonusPercentForDate(context, LocalDate.now())
            val effectiveMonthly = if (expPctNow > 0.0) {
                entry.value * (1.0 + expPctNow / 100.0)
            } else {
                entry.value
            }
            primaryParts.add("${formatEuros(effectiveMonthly, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}")
            val workPct = getDefaultWorkTimePercent(context)
            if (workPct < 100) {
                primaryParts.add(if (en) "$workPct%" else "$workPct %")
            }
            if (expPctNow > 0.0) {
                detailParts.add(DemoModeHelper.str(context, R.string.salary_exp_summary_tag, Math.round(expPctNow).toInt()))
            }
        }
        val taxPct = getTaxPercent(context)
        if (taxPct != null) {
            val pctStr = ShiftDomainUtils.formatDecimal(taxPct, en, 1)
            detailParts.add(DemoModeHelper.str(context, R.string.salary_tax_summary_tag, pctStr))
            val unionPct = getUnionFeePercent(context)
            val unionFixed = getUnionFeeFixedMonthlyEuros(context)
            if (unionPct > 0.0) {
                val uStr = ShiftDomainUtils.formatDecimal(unionPct, en, 1)
                detailParts.add(DemoModeHelper.str(context, R.string.salary_union_summary_tag, uStr))
            } else if (unionFixed > 0.0) {
                val uStr = "${formatEuros(unionFixed, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                detailParts.add(DemoModeHelper.str(context, R.string.salary_union_summary_fixed_tag, uStr))
            }
        }
        if (entry.mode != SALARY_MODE_HOURLY) {
            val effBonusMode = resolveHolidayBonusRuleForYear(context, LocalDate.now().year).effectiveMode
            if (effBonusMode != HOLIDAY_BONUS_NONE) {
                val monthIdx = (getHolidayBonusMonth(context) - 1).coerceIn(0, 11)
                val monthShort = DemoModeHelper.strArray(context, R.array.months_short)
                    .getOrElse(monthIdx) { (monthIdx + 1).toString() }
                val bonusTag = when (effBonusMode) {
                    HOLIDAY_BONUS_KT_4 -> if (en) "4%" else "4 %"
                    HOLIDAY_BONUS_KT_5 -> if (en) "5%" else "5 %"
                    HOLIDAY_BONUS_KT_6 -> if (en) "6%" else "6 %"
                    HOLIDAY_BONUS_PRIV_50 -> if (en) "50%" else "50 %"
                    else -> ""
                }
                if (bonusTag.isNotEmpty()) {
                    detailParts.add("${DemoModeHelper.str(context, R.string.month_bonus_badge_short)} $bonusTag ($monthShort)")
                }
            }
        }
        val activeBenNow = computeMonthlyBenefitsImpactPure(getFringeBenefits(context), YearMonth.now())
        if (activeBenNow.activeCount > 0) {
            val benLbl = if (activeBenNow.activeCount == 1) {
                DemoModeHelper.str(context, R.string.benefits_summary_chip_one)
            } else {
                DemoModeHelper.str(context, R.string.benefits_summary_chip_many, activeBenNow.activeCount)
            }
            detailParts.add(benLbl)
        }
        val paydayDay = getPaydayDay(context)
        if (paydayDay > PAYDAY_OFF) {
            detailParts.add(formatPaydayDayLabel(context, paydayDay))
        }
        if (nonDefaultTes != null) {
            detailParts.add(nonDefaultTes)
        }
        return SalarySettingsSummaryLines(
            primaryLine = primaryParts.joinToString(" • "),
            detailLine = detailParts.takeIf { it.isNotEmpty() }?.joinToString(" • "),
            isActive = true
        )
    }

    fun formatSettingsSummary(context: Context, compact: Boolean = false): String {
        val lines = formatSettingsSummaryLines(context)
        val detail = lines.detailLine
        if (!lines.isActive || detail.isNullOrBlank()) {
            return listOfNotNull(lines.primaryLine, detail).joinToString(" • ")
        }
        if (!compact) {
            return "${lines.primaryLine} • $detail"
        }
        val compactExtras = ArrayList<String>(2)
        val taxPct = getTaxPercent(context)
        if (taxPct != null) {
            val pctStr = ShiftDomainUtils.formatDecimal(taxPct, DemoModeHelper.isEnglish(context), 1)
            compactExtras.add(DemoModeHelper.str(context, R.string.salary_tax_summary_tag, pctStr))
        }
        val paydayDay = getPaydayDay(context)
        if (paydayDay > PAYDAY_OFF) {
            compactExtras.add(formatPaydayDayLabel(context, paydayDay))
        }
        if (compactExtras.isEmpty()) {
            compactExtras.addAll(detail.split(" • ").take(2))
        }
        return "${lines.primaryLine} • ${compactExtras.joinToString(" • ")}"
    }

    private fun getStoredLegacyTaxPercent(context: Context): Double? {
        val raw = context.numeronPrefs()
            .getString(prefKey(context, PREF_TAX_PERCENT), "")
            .orEmpty()
            .trim()
            .replace(",", ".")
        val v = raw.toDoubleOrNull() ?: return null
        return if (v.isFinite() && v > 0.0) v.coerceIn(0.1, MAX_TAX_PERCENT) else null
    }

    internal fun applyLegacyTaxFallback(
        parsedHistory: List<TaxHistoryEntry>,
        fallbackTaxPercent: Double?,
        today: LocalDate = LocalDate.now()
    ): List<TaxHistoryEntry> {
        if (parsedHistory.isNotEmpty()) return parsedHistory.sortedBy { it.effectiveFrom }
        val safe = fallbackTaxPercent?.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.1, MAX_TAX_PERCENT)
            ?: return emptyList()
        return listOf(TaxHistoryEntry(LocalDate.of(today.year, 1, 1), safe))
    }

    fun getTaxHistory(context: Context): List<TaxHistoryEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedTaxHistoryEntries
            if (cached != null && cachedTaxHistoryDemo == demo) {
                return cached
            }
        }
        val rawJson = context.numeronPrefs()
            .getString(prefKey(context, PREF_TAX_HISTORY_JSON), "")
            .orEmpty()
            .trim()
        val list = mutableListOf<TaxHistoryEntry>()
        if (rawJson.isNotEmpty()) {
            try {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fromStr = obj.optString("effectiveFrom", "")
                    val fromDate = try { LocalDate.parse(fromStr) } catch (_: Exception) { continue }
                    val pct = obj.optDouble("taxPercent", 0.0)
                    if (pct.isFinite() && pct > 0.0) {
                        list.add(TaxHistoryEntry(fromDate, pct.coerceIn(0.1, MAX_TAX_PERCENT)))
                    }
                }
            } catch (_: Exception) {
            }
        }
        val sorted = applyLegacyTaxFallback(
            parsedHistory = list,
            fallbackTaxPercent = getStoredLegacyTaxPercent(context)
        )
        synchronized(salaryCacheLock) {
            cachedTaxHistoryDemo = demo
            cachedTaxHistoryEntries = sorted
        }
        return sorted
    }

    private fun serializeTaxHistory(entries: List<TaxHistoryEntry>): String {
        val arr = JSONArray()
        for (e in entries.sortedBy { it.effectiveFrom }) {
            arr.put(
                JSONObject().apply {
                    put("effectiveFrom", e.effectiveFrom.toString())
                    put("taxPercent", e.taxPercent)
                }
            )
        }
        return arr.toString()
    }

    private fun persistTaxHistory(context: Context, entries: List<TaxHistoryEntry>) {
        val sorted = entries
            .filter { it.taxPercent.isFinite() && it.taxPercent > 0.0 }
            .map { TaxHistoryEntry(it.effectiveFrom, it.taxPercent.coerceIn(0.1, MAX_TAX_PERCENT)) }
            .sortedBy { it.effectiveFrom }
        val editor = context.numeronPrefs().edit()
        val kTax = prefKey(context, PREF_TAX_PERCENT)
        val kHist = prefKey(context, PREF_TAX_HISTORY_JSON)
        if (sorted.isEmpty()) {
            editor.remove(kTax)
            editor.remove(kHist)
        } else {
            val activeToday = resolveTaxPercentForDatePure(sorted, LocalDate.now())
            if (activeToday != null) {
                editor.putString(kTax, String.format(Locale.US, "%.2f", activeToday))
            } else {
                editor.remove(kTax)
            }
            editor.putString(kHist, serializeTaxHistory(sorted))
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun upsertTaxHistoryEntry(context: Context, entry: TaxHistoryEntry) {
        if (!entry.taxPercent.isFinite() || entry.taxPercent <= 0.0) return
        val safe = TaxHistoryEntry(entry.effectiveFrom, entry.taxPercent.coerceIn(0.1, MAX_TAX_PERCENT))
        val updated = getTaxHistory(context)
            .filter { it.effectiveFrom != safe.effectiveFrom }
            .toMutableList()
        updated.add(safe)
        persistTaxHistory(context, updated)
    }

    fun replaceTaxHistoryEntry(context: Context, oldEffectiveFrom: LocalDate, newEntry: TaxHistoryEntry) {
        if (!newEntry.taxPercent.isFinite() || newEntry.taxPercent <= 0.0) return
        val safe = TaxHistoryEntry(newEntry.effectiveFrom, newEntry.taxPercent.coerceIn(0.1, MAX_TAX_PERCENT))
        val updated = getTaxHistory(context)
            .filter { it.effectiveFrom != oldEffectiveFrom && it.effectiveFrom != safe.effectiveFrom }
            .toMutableList()
        updated.add(safe)
        persistTaxHistory(context, updated)
    }

    fun deleteTaxHistoryEntry(context: Context, effectiveFrom: LocalDate) {
        val updated = getTaxHistory(context).filter { it.effectiveFrom != effectiveFrom }
        persistTaxHistory(context, updated)
    }

    /**
     * Laskee tietyn kalenterivuoden veroprosenttikattavuuden ja päiväpainotetun keskiveroprosentin.
     * Veroprosentti on voimassa vain omalla kalenterivuodellaan (effectiveFrom..31.12.YYYY).
     * Menneelle vuodelle (year < today.year) nettoarviot sallitaan vain, kun kattavuus > 45 %.
     */
    internal fun computeYearlyTaxCoveragePure(
        entries: List<TaxHistoryEntry>,
        year: Int,
        today: LocalDate = LocalDate.now()
    ): YearlyTaxCoverageInfo {
        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31)
        val totalDaysInYear = if (yearStart.isLeapYear) 366 else 365
        val yearEntries = entries
            .filter { it.effectiveFrom.year == year && it.taxPercent.isFinite() && it.taxPercent > 0.0 }
            .sortedBy { it.effectiveFrom }
        if (yearEntries.isEmpty()) {
            return YearlyTaxCoverageInfo(
                year = year,
                coveredDays = 0,
                totalDaysInYear = totalDaysInYear,
                coverageRatio = 0.0,
                weightedAverageTaxPercent = null,
                isSufficientForNet = false
            )
        }
        var coveredDays = 0
        var fullWeightedSum = 0.0
        var ytdDays = 0
        var ytdWeightedSum = 0.0
        val ytdEnd = if (year == today.year) today else yearEnd

        for (i in yearEntries.indices) {
            val e = yearEntries[i]
            val pct = e.taxPercent.coerceIn(0.1, MAX_TAX_PERCENT)
            val sliceStart = e.effectiveFrom
            val sliceEnd = if (i + 1 < yearEntries.size) {
                yearEntries[i + 1].effectiveFrom.minusDays(1)
            } else {
                yearEnd
            }
            if (sliceEnd.isBefore(sliceStart)) continue
            val days = (ChronoUnit.DAYS.between(sliceStart, sliceEnd) + 1L).toInt().coerceAtLeast(0)
            coveredDays += days
            fullWeightedSum += pct * days.toDouble()

            if (!sliceStart.isAfter(ytdEnd)) {
                val effEnd = if (sliceEnd.isAfter(ytdEnd)) ytdEnd else sliceEnd
                val effDays = (ChronoUnit.DAYS.between(sliceStart, effEnd) + 1L).toInt().coerceAtLeast(0)
                ytdDays += effDays
                ytdWeightedSum += pct * effDays.toDouble()
            }
        }
        val ratio = coveredDays.toDouble() / totalDaysInYear.toDouble()
        val avgTax = when {
            year == today.year && ytdDays > 0 -> ytdWeightedSum / ytdDays.toDouble()
            coveredDays > 0 -> fullWeightedSum / coveredDays.toDouble()
            else -> null
        }
        val sufficient = when {
            avgTax == null -> false
            year >= today.year -> true
            else -> ratio > MIN_PAST_YEAR_TAX_COVERAGE_RATIO
        }
        return YearlyTaxCoverageInfo(
            year = year,
            coveredDays = coveredDays,
            totalDaysInYear = totalDaysInYear,
            coverageRatio = ratio,
            weightedAverageTaxPercent = avgTax,
            isSufficientForNet = sufficient
        )
    }

    fun resolveYearlyTaxCoverage(
        context: Context,
        year: Int,
        today: LocalDate = LocalDate.now()
    ): YearlyTaxCoverageInfo = computeYearlyTaxCoveragePure(getTaxHistory(context), year, today)

    internal fun resolveTaxPercentForDatePure(
        entries: List<TaxHistoryEntry>,
        date: LocalDate,
        today: LocalDate = LocalDate.now()
    ): Double? {
        if (date.year < today.year && !computeYearlyTaxCoveragePure(entries, date.year, today).isSufficientForNet) {
            return null
        }
        return entries
            .asSequence()
            .filter {
                it.effectiveFrom.year == date.year &&
                    !it.effectiveFrom.isAfter(date) &&
                    it.taxPercent.isFinite() &&
                    it.taxPercent > 0.0
            }
            .maxByOrNull { it.effectiveFrom }
            ?.taxPercent
            ?.coerceIn(0.1, MAX_TAX_PERCENT)
    }

    fun getTaxPercent(context: Context, date: LocalDate = LocalDate.now()): Double? =
        resolveTaxPercentForDatePure(getTaxHistory(context), date)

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

    fun canEnterNextYearTaxCard(today: LocalDate = LocalDate.now()): Boolean =
        today.monthValue >= 11

    fun maxAllowedTaxCardYear(today: LocalDate = LocalDate.now()): Int =
        if (canEnterNextYearTaxCard(today)) today.year + 1 else today.year

    internal fun parseTaxIncomeLimitsMapPure(raw: String?): Map<Int, Double> {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.isEmpty()) return emptyMap()
        return try {
            val obj = JSONObject(trimmed)
            val out = LinkedHashMap<Int, Double>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val yr = k.toIntOrNull() ?: continue
                if (yr !in 2000..2100) continue
                val v = obj.optDouble(k, 0.0)
                if (v.isFinite() && v > 0.0 && v <= MAX_TAX_INCOME_LIMIT_EUROS) {
                    out[yr] = v
                }
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    internal fun serializeTaxIncomeLimitsMapPure(map: Map<Int, Double>): String {
        val obj = JSONObject()
        for ((yr, v) in map.toSortedMap()) {
            if (yr in 2000..2100 && v.isFinite() && v > 0.0) {
                obj.put(yr.toString(), Math.round(v.coerceAtMost(MAX_TAX_INCOME_LIMIT_EUROS)).toDouble())
            }
        }
        return obj.toString()
    }

    fun getTaxIncomeLimitEuros(context: Context, year: Int = LocalDate.now().year): Double? {
        val prefs = context.numeronPrefs()
        val map = parseTaxIncomeLimitsMapPure(prefs.getString(prefKey(context, PREF_TAX_INCOME_LIMITS_JSON), ""))
        map[year]?.let { return it }
        if (year != LocalDate.now().year) return null
        val raw = prefs.getString(prefKey(context, PREF_TAX_INCOME_LIMIT_EUROS), "").orEmpty().trim()
        return ShiftDomainUtils.parsePositiveDecimal(raw)
            ?.takeIf { it <= MAX_TAX_INCOME_LIMIT_EUROS }
    }

    fun saveTaxIncomeLimitEuros(context: Context, limitEuros: Double?, year: Int = LocalDate.now().year) {
        val prefs = context.numeronPrefs()
        val mapKey = prefKey(context, PREF_TAX_INCOME_LIMITS_JSON)
        val legacyKey = prefKey(context, PREF_TAX_INCOME_LIMIT_EUROS)
        val updated = LinkedHashMap(parseTaxIncomeLimitsMapPure(prefs.getString(mapKey, "")))
        val todayYear = LocalDate.now().year
        if (year != todayYear && todayYear !in updated) {
            val legacyCur = ShiftDomainUtils.parsePositiveDecimal(prefs.getString(legacyKey, ""))
                ?.takeIf { it <= MAX_TAX_INCOME_LIMIT_EUROS }
            if (legacyCur != null) {
                updated[todayYear] = legacyCur
            }
        }
        val safe = limitEuros?.takeIf { it.isFinite() && it > 0.0 }?.coerceAtMost(MAX_TAX_INCOME_LIMIT_EUROS)
        if (safe != null) {
            updated[year] = Math.round(safe).toDouble()
        } else {
            updated.remove(year)
        }
        val editor = prefs.edit()
        if (updated.isEmpty()) {
            editor.remove(mapKey)
        } else {
            editor.putString(mapKey, serializeTaxIncomeLimitsMapPure(updated))
        }
        if (year == todayYear) {
            if (safe != null) {
                editor.putString(legacyKey, String.format(Locale.US, "%.0f", safe))
            } else {
                editor.remove(legacyKey)
            }
        }
        editor.apply()
        invalidateSalaryCache()
    }

    internal fun computeTaxIncomeLimitProgressPure(
        annualGrossEuros: Double,
        limitEuros: Double,
        coveredMonths: Int,
        isCurrentYear: Boolean,
        oneOffHolidayBonusIncludedEuros: Double = 0.0,
        annualHolidayBonusEstimateEuros: Double = 0.0,
        holidayBonusPayoutMonth: Int = DEFAULT_HOLIDAY_BONUS_MONTH
    ): TaxIncomeLimitProgress? {
        if (!limitEuros.isFinite() || limitEuros <= 0.0 || !annualGrossEuros.isFinite() || annualGrossEuros < 0.0) {
            return null
        }
        val usedRatio = (annualGrossEuros / limitEuros).coerceAtLeast(0.0)
        val remaining = limitEuros - annualGrossEuros
        val elapsedMonths = coveredMonths.coerceIn(0, 12)
        val safeIncludedBonus = oneOffHolidayBonusIncludedEuros
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceAtMost(annualGrossEuros)
            ?: 0.0
        val safeAnnualBonus = maxOf(
            safeIncludedBonus,
            annualHolidayBonusEstimateEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        )
        val recurringGross = (annualGrossEuros - safeIncludedBonus).coerceAtLeast(0.0)
        val monthlyRecurringPace = if (elapsedMonths in 1..11) recurringGross / elapsedMonths.toDouble() else 0.0
        val projectedFullYear = if (isCurrentYear && elapsedMonths in 1..11 && annualGrossEuros > 0.0) {
            (monthlyRecurringPace * 12.0) + safeAnnualBonus
        } else {
            null
        }
        val projectedExceedMonth = if (
            projectedFullYear != null &&
            remaining > 0.0 &&
            projectedFullYear > limitEuros
        ) {
            val bonusMonth = holidayBonusPayoutMonth.coerceIn(1, 12)
            val futureBonus = (safeAnnualBonus - safeIncludedBonus).coerceAtLeast(0.0)
            var acc = annualGrossEuros
            var hitMonth: Int? = null
            for (m in (elapsedMonths + 1)..12) {
                acc += monthlyRecurringPace
                if (futureBonus > 0.0 && m == bonusMonth) {
                    acc += futureBonus
                }
                if (acc >= limitEuros) {
                    hitMonth = m
                    break
                }
            }
            hitMonth ?: 12
        } else {
            null
        }
        return TaxIncomeLimitProgress(
            limitEuros = limitEuros,
            currentGrossEuros = annualGrossEuros,
            usedRatio = usedRatio,
            remainingEuros = remaining,
            projectedFullYearGrossEuros = projectedFullYear,
            projectedExceedMonth = projectedExceedMonth
        )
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
        unionFeeMode: String = UNION_FEE_MODE_PERCENT,
        effectiveFrom: LocalDate = LocalDate.of(LocalDate.now().year, 1, 1),
        replaceYear: Boolean = true
    ) {
        val editor = context.numeronPrefs().edit()
        val kTax = prefKey(context, PREF_TAX_PERCENT)
        val kTaxHist = prefKey(context, PREF_TAX_HISTORY_JSON)
        val kInc = prefKey(context, PREF_INCLUDE_STATUTORY)
        val kStat = prefKey(context, PREF_STATUTORY_PERCENT)
        val kUnion = prefKey(context, PREF_UNION_FEE_PERCENT)
        val kUnionMode = prefKey(context, PREF_UNION_FEE_MODE)
        val safeMode = if (unionFeeMode == UNION_FEE_MODE_FIXED) UNION_FEE_MODE_FIXED else UNION_FEE_MODE_PERCENT
        val existingHistory = getTaxHistory(context)
        val targetYear = effectiveFrom.year

        if (taxPercent != null && taxPercent.isFinite() && taxPercent > 0.0) {
            val safeTax = taxPercent.coerceIn(0.1, MAX_TAX_PERCENT)
            val safeStat = statutoryPercent.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceIn(0.0, MAX_STATUTORY_DEDUCTIONS_PERCENT)
                ?: DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
            val maxUnion = if (safeMode == UNION_FEE_MODE_FIXED) MAX_UNION_FEE_FIXED_EUROS else MAX_UNION_FEE_PERCENT
            val safeUnion = unionFeePercent.takeIf { it.isFinite() && it > 0.0 }
                ?.coerceIn(0.0, maxUnion)
                ?: 0.0
            val updatedHistory = existingHistory
                .filter { e ->
                    if (e.effectiveFrom.year != targetYear) {
                        true
                    } else if (replaceYear) {
                        false
                    } else {
                        e.effectiveFrom != effectiveFrom
                    }
                }
                .toMutableList()
            updatedHistory.add(TaxHistoryEntry(effectiveFrom, safeTax))
            val sortedHistory = updatedHistory.sortedBy { it.effectiveFrom }
            val activeToday = resolveTaxPercentForDatePure(sortedHistory, LocalDate.now())
            if (activeToday != null) {
                editor.putString(kTax, String.format(Locale.US, "%.2f", activeToday))
            } else {
                editor.remove(kTax)
            }
            editor.putString(kTaxHist, serializeTaxHistory(sortedHistory))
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
            val keptOtherYears = existingHistory.filter { it.effectiveFrom.year != targetYear }
            editor.remove(kTax)
            if (keptOtherYears.isEmpty()) {
                editor.remove(kTaxHist)
                editor.remove(kInc)
                editor.remove(kStat)
                editor.remove(kUnion)
                editor.remove(kUnionMode)
            } else {
                editor.putString(kTaxHist, serializeTaxHistory(keptOtherYears))
            }
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun getTotalDeductionPercent(context: Context, date: LocalDate = LocalDate.now()): Double? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val taxPct = getTaxPercent(context, date) ?: return null
        val extra = if (isIncludeStatutoryDeductions(context)) getStatutoryDeductionsPercent(context) else 0.0
        val unionPct = getUnionFeePercent(context)
        return (taxPct + extra + unionPct).coerceIn(0.1, MAX_TOTAL_DEDUCTION_PERCENT)
    }

    fun resolveYearlyEffectiveDeductionPercent(
        context: Context,
        year: Int,
        today: LocalDate = LocalDate.now()
    ): Double? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val cov = resolveYearlyTaxCoverage(context, year, today)
        val taxPct = if (cov.isSufficientForNet) cov.weightedAverageTaxPercent else null
        if (taxPct == null) return null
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

    fun estimateNetEuros(context: Context, grossEuros: Double, date: LocalDate = LocalDate.now()): Double? {
        val totalDed = getTotalDeductionPercent(context, date) ?: return null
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

    fun estimateMonthlyNetEuros(context: Context, grossEuros: Double, date: LocalDate = LocalDate.now()): Double? {
        val totalDed = getTotalDeductionPercent(context, date) ?: return null
        val fixedUnion = getUnionFeeFixedMonthlyEuros(context)
        return computeMonthlyNetEuros(grossEuros, totalDed, fixedUnion)
    }

    fun normalizeBenefitKind(raw: String?): String = when (raw) {
        BENEFIT_KIND_TAX_FREE_DEDUCTION,
        BENEFIT_KIND_TAXABLE_ON_TOP,
        BENEFIT_KIND_NET_DEDUCTION -> raw
        else -> BENEFIT_KIND_TAXABLE_ON_TOP
    }

    internal fun serializeBenefitsPure(entries: List<FringeBenefitEntry>): String {
        val arr = JSONArray()
        for (e in entries.take(MAX_BENEFITS_COUNT)) {
            val amt = e.monthlyAmount.takeIf { it.isFinite() && it > 0.0 }?.coerceAtMost(MAX_BENEFIT_MONTHLY_EUROS) ?: continue
            val cleanName = e.name.trim().take(48)
            if (cleanName.isEmpty()) continue
            arr.put(
                JSONObject().apply {
                    put("id", e.id.ifBlank { "${e.startDate}_${cleanName.hashCode()}" })
                    put("name", cleanName)
                    put("kind", normalizeBenefitKind(e.kind))
                    put("amount", amt)
                    put("start", e.startDate.toString())
                    if (e.endDate != null && !e.endDate.isBefore(e.startDate)) {
                        put("end", e.endDate.toString())
                    }
                }
            )
        }
        return arr.toString()
    }

    internal fun parseBenefitsPure(raw: String?): List<FringeBenefitEntry> {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.isEmpty()) return emptyList()
        val out = ArrayList<FringeBenefitEntry>()
        try {
            val arr = JSONArray(trimmed)
            for (i in 0 until minOf(arr.length(), MAX_BENEFITS_COUNT)) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim().take(48)
                val amt = obj.optDouble("amount", 0.0)
                val startStr = obj.optString("start", "")
                val startDate = try { LocalDate.parse(startStr) } catch (_: Exception) { continue }
                val endStr = obj.optString("end", "").trim()
                val endDate = if (endStr.isNotEmpty()) {
                    try { LocalDate.parse(endStr).takeUnless { it.isBefore(startDate) } } catch (_: Exception) { null }
                } else {
                    null
                }
                if (name.isEmpty() || !amt.isFinite() || amt <= 0.0) continue
                val id = obj.optString("id", "").trim().ifEmpty { "ben_${i}_${startDate}" }
                out.add(
                    FringeBenefitEntry(
                        id = id,
                        name = name,
                        kind = normalizeBenefitKind(obj.optString("kind", "")),
                        monthlyAmount = amt.coerceAtMost(MAX_BENEFIT_MONTHLY_EUROS),
                        startDate = startDate,
                        endDate = endDate
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out.sortedByDescending { it.startDate }
    }

    fun getFringeBenefits(context: Context): List<FringeBenefitEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedBenefitsList
            if (cached != null && cachedBenefitsDemo == demo) return cached
        }
        val raw = context.numeronPrefs().getString(prefKey(context, PREF_BENEFITS_JSON), "")
        val parsed = parseBenefitsPure(raw)
        synchronized(salaryCacheLock) {
            cachedBenefitsDemo = demo
            cachedBenefitsList = parsed
        }
        return parsed
    }

    fun saveFringeBenefits(context: Context, entries: List<FringeBenefitEntry>) {
        val editor = context.numeronPrefs().edit()
        val key = prefKey(context, PREF_BENEFITS_JSON)
        if (entries.isEmpty()) {
            editor.remove(key)
        } else {
            editor.putString(key, serializeBenefitsPure(entries))
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun upsertFringeBenefit(context: Context, entry: FringeBenefitEntry) {
        val updated = getFringeBenefits(context).filter { it.id != entry.id }.toMutableList()
        updated.add(entry)
        saveFringeBenefits(context, updated.sortedByDescending { it.startDate })
    }

    fun deleteFringeBenefit(context: Context, id: String) {
        val updated = getFringeBenefits(context).filter { it.id != id }
        saveFringeBenefits(context, updated)
    }

    internal fun isBenefitActiveInMonthPure(entry: FringeBenefitEntry, ym: YearMonth): Boolean {
        val mStart = ym.atDay(1)
        val mEnd = ym.atEndOfMonth()
        if (entry.startDate.isAfter(mEnd)) return false
        val end = entry.endDate
        return end == null || !end.isBefore(mStart)
    }

    internal fun computeMonthlyBenefitsImpactPure(
        benefits: List<FringeBenefitEntry>,
        ym: YearMonth
    ): BenefitsImpactSummary {
        if (benefits.isEmpty()) return BenefitsImpactSummary()
        var taxFree = 0.0
        var taxableTop = 0.0
        var netDed = 0.0
        var cnt = 0
        for (b in benefits) {
            if (!isBenefitActiveInMonthPure(b, ym)) continue
            val amt = b.monthlyAmount.takeIf { it.isFinite() && it > 0.0 } ?: continue
            cnt++
            when (normalizeBenefitKind(b.kind)) {
                BENEFIT_KIND_TAX_FREE_DEDUCTION -> taxFree += amt
                BENEFIT_KIND_TAXABLE_ON_TOP -> taxableTop += amt
                BENEFIT_KIND_NET_DEDUCTION -> netDed += amt
            }
        }
        return BenefitsImpactSummary(
            taxFreeDeductionEuros = taxFree,
            taxableOnTopEuros = taxableTop,
            netDeductionEuros = netDed,
            activeCount = cnt
        )
    }

    internal fun computeYearlyBenefitsImpactPure(
        benefits: List<FringeBenefitEntry>,
        year: Int,
        activeMonthFlags: BooleanArray,
        maxMonthInclusive: Int = 12
    ): BenefitsImpactSummary {
        if (benefits.isEmpty()) return BenefitsImpactSummary()
        var taxFree = 0.0
        var taxableTop = 0.0
        var netDed = 0.0
        val activeIds = HashSet<String>()
        val capM = maxMonthInclusive.coerceIn(1, 12)
        for (m in 1..capM) {
            if (m - 1 >= activeMonthFlags.size || !activeMonthFlags[m - 1]) continue
            val ym = YearMonth.of(year, m)
            for (b in benefits) {
                if (!isBenefitActiveInMonthPure(b, ym)) continue
                val amt = b.monthlyAmount.takeIf { it.isFinite() && it > 0.0 } ?: continue
                activeIds.add(b.id)
                when (normalizeBenefitKind(b.kind)) {
                    BENEFIT_KIND_TAX_FREE_DEDUCTION -> taxFree += amt
                    BENEFIT_KIND_TAXABLE_ON_TOP -> taxableTop += amt
                    BENEFIT_KIND_NET_DEDUCTION -> netDed += amt
                }
            }
        }
        return BenefitsImpactSummary(
            taxFreeDeductionEuros = taxFree,
            taxableOnTopEuros = taxableTop,
            netDeductionEuros = netDed,
            activeCount = activeIds.size
        )
    }

    internal fun computeMonthlyNetWithBenefitsPure(
        grossEuros: Double,
        taxPercent: Double,
        includeStatutory: Boolean,
        statutoryPercent: Double,
        unionMode: String,
        unionRateOrFixed: Double,
        benefits: BenefitsImpactSummary
    ): Double {
        if (!grossEuros.isFinite() || grossEuros <= 0.0) return 0.0
        val safeTax = taxPercent.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.1, MAX_TAX_PERCENT) ?: 0.0
        val safeStat = if (includeStatutory) {
            statutoryPercent.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceIn(0.0, MAX_STATUTORY_DEDUCTIONS_PERCENT)
                ?: DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
        } else {
            0.0
        }
        val safeMode = if (unionMode == UNION_FEE_MODE_FIXED) UNION_FEE_MODE_FIXED else UNION_FEE_MODE_PERCENT
        val safeUnion = if (unionRateOrFixed.isFinite() && unionRateOrFixed > 0.0) {
            val maxU = if (safeMode == UNION_FEE_MODE_FIXED) MAX_UNION_FEE_FIXED_EUROS else MAX_UNION_FEE_PERCENT
            unionRateOrFixed.coerceIn(0.0, maxU)
        } else {
            0.0
        }
        val taxFree = benefits.taxFreeDeductionEuros.coerceIn(0.0, grossEuros)
        val taxableTop = benefits.taxableOnTopEuros.coerceAtLeast(0.0)
        val netDed = benefits.netDeductionEuros.coerceAtLeast(0.0)

        val cashGross = (grossEuros - taxFree).coerceAtLeast(0.0)
        val taxableBase = (cashGross + taxableTop).coerceAtLeast(0.0)
        val statBase = (grossEuros + taxableTop).coerceAtLeast(0.0)

        val taxEur = taxableBase * (safeTax / 100.0)
        val statEur = statBase * (safeStat / 100.0)
        val unionEur = if (safeMode == UNION_FEE_MODE_FIXED) safeUnion else cashGross * (safeUnion / 100.0)
        return (cashGross - taxEur - statEur - unionEur - netDed).coerceAtLeast(0.0)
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
        coveredMonths: Int,
        oneOffHolidayBonusIncludedEuros: Double = 0.0,
        annualHolidayBonusEstimateEuros: Double = 0.0,
        holidayBonusPayoutMonth: Int = DEFAULT_HOLIDAY_BONUS_MONTH,
        taxFreeBenefitsEuros: Double = 0.0,
        taxableBenefitsOnTopEuros: Double = 0.0,
        netBenefitDeductionsEuros: Double = 0.0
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
        val safeTaxFree = taxFreeBenefitsEuros.takeIf { it.isFinite() && it > 0.0 }?.coerceAtMost(gross) ?: 0.0
        val safeTaxableTop = taxableBenefitsOnTopEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val safeNetDed = netBenefitDeductionsEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0

        val cashGross = (gross - safeTaxFree).coerceAtLeast(0.0)
        val taxableIncome = (cashGross + safeTaxableTop).coerceAtLeast(0.0)
        val statBase = (gross + safeTaxableTop).coerceAtLeast(0.0)

        val taxEur = taxableIncome * (safeTaxPct / 100.0)
        val statEur = statBase * (safeStatPct / 100.0)
        val unionEur = if (safeMode == UNION_FEE_MODE_FIXED) {
            safeUnionVal * safeMonths.toDouble()
        } else {
            cashGross * (safeUnionVal / 100.0)
        }
        val rawTotal = taxEur + statEur + unionEur + safeNetDed
        val clampedTotal = rawTotal.coerceIn(0.0, cashGross)
        val netEur = (cashGross - clampedTotal).coerceAtLeast(0.0)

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
            coveredMonths = coveredMonths.coerceIn(0, 12),
            oneOffHolidayBonusIncludedEuros = oneOffHolidayBonusIncludedEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            annualHolidayBonusEstimateEuros = annualHolidayBonusEstimateEuros.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            holidayBonusPayoutMonth = holidayBonusPayoutMonth.coerceIn(1, 12),
            taxFreeBenefitsEuros = safeTaxFree,
            taxableBenefitsOnTopEuros = safeTaxableTop,
            netBenefitDeductionsEuros = safeNetDed,
            taxableAnnualIncomeEuros = taxableIncome
        )
    }

    fun formatDeductionPercentCompact(context: Context, date: LocalDate = LocalDate.now()): String? {
        val totalDed = getTotalDeductionPercent(context, date) ?: return null
        val en = DemoModeHelper.isEnglish(context)
        return ShiftDomainUtils.formatDecimal(totalDed, en, 1)
    }

    fun formatTaxDeductionPreview(
        context: Context,
        taxPercent: Double,
        includeStatutory: Boolean,
        statutoryPercent: Double,
        unionFeeRaw: Double,
        unionFeeMode: String
    ): String {
        val en = DemoModeHelper.isEnglish(context)
        val isFixedUnion = unionFeeMode == UNION_FEE_MODE_FIXED
        val unionPctEff = if (!isFixedUnion) unionFeeRaw else 0.0
        val unionFixedEff = if (isFixedUnion) unionFeeRaw else 0.0
        val statEff = if (includeStatutory) statutoryPercent else 0.0
        val totalDed = (taxPercent + statEff + unionPctEff)
            .coerceIn(0.1, MAX_TOTAL_DEDUCTION_PERCENT)
        val keepPct = (100.0 - totalDed).coerceAtLeast(0.0)
        val totalStr = ShiftDomainUtils.formatDecimal(totalDed, en, 1)
        val taxStr = ShiftDomainUtils.formatDecimal(taxPercent, en, 1)
        val keepStr = ShiftDomainUtils.formatDecimal(keepPct, en, 1)

        return when {
            unionFixedEff > 0.0 -> {
                val bParts = ArrayList<String>(2)
                bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_tax, taxStr))
                if (statEff > 0.0) {
                    val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                    bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_statutory, statStr))
                }
                val fixedStr = "${formatEuros(unionFixedEff, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                DemoModeHelper.str(
                    context,
                    R.string.salary_tax_preview_fixed_union,
                    totalStr,
                    bParts.joinToString(" + "),
                    fixedStr,
                    keepStr
                )
            }
            unionPctEff > 0.0 -> {
                val bParts = ArrayList<String>(3)
                bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_tax, taxStr))
                if (statEff > 0.0) {
                    val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                    bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_statutory, statStr))
                }
                val unionStr = ShiftDomainUtils.formatDecimal(unionPctEff, en, 1)
                bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_union, unionStr))
                DemoModeHelper.str(
                    context,
                    R.string.salary_tax_preview_breakdown,
                    totalStr,
                    bParts.joinToString(" + "),
                    keepStr
                )
            }
            statEff > 0.0 -> {
                val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                DemoModeHelper.str(
                    context,
                    R.string.salary_tax_preview_with_statutory,
                    totalStr,
                    taxStr,
                    statStr,
                    keepStr
                )
            }
            else -> DemoModeHelper.str(
                context,
                R.string.salary_tax_preview_tax_only,
                totalStr,
                keepStr
            )
        }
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

    internal fun resolvePaydayDatesForRangePure(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        anchorMonday: LocalDate,
        paydayDay: Int,
        payoutRule: String,
        overrides: Map<LocalDate, LocalDate> = emptyMap(),
        includeMainPaydayForMonth: (YearMonth) -> Boolean = { true }
    ): Set<LocalDate> {
        if (paydayDay <= PAYDAY_OFF || rangeEnd.isBefore(rangeStart)) return emptySet()
        val out = LinkedHashSet<LocalDate>()
        var ym = YearMonth.from(rangeStart)
        val endYm = YearMonth.from(rangeEnd)
        while (!ym.isAfter(endYm)) {
            if (includeMainPaydayForMonth(ym)) {
                val mainDay = resolvePaydayForMonth(ym, paydayDay)
                if (mainDay != null && !mainDay.isBefore(rangeStart) && !mainDay.isAfter(rangeEnd)) {
                    out.add(mainDay)
                }
            }
            val periods = findPeriodsPaidInMonthPure(ym, anchorMonday, paydayDay, payoutRule, overrides)
            for ((ps, pe) in periods) {
                val pd = resolvePeriodPayoutDatePure(ps, pe, paydayDay, payoutRule, overrides)
                if (pd != null && !pd.isBefore(rangeStart) && !pd.isAfter(rangeEnd)) {
                    out.add(pd)
                }
            }
            ym = ym.plusMonths(1)
        }
        return out
    }

    fun resolvePaydayDatesForRange(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): Set<LocalDate> {
        if (!isSalaryEstimatesActive(context)) return emptySet()
        val paydayDay = getPaydayDay(context)
        if (paydayDay <= PAYDAY_OFF) return emptySet()
        return resolvePaydayDatesForRangePure(
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context),
            paydayDay = paydayDay,
            payoutRule = getPayoutRule(context),
            overrides = getPeriodPayoutOverrides(context),
            includeMainPaydayForMonth = { ym -> hasMonthlySalaryForDate(context, ym.atEndOfMonth()) }
        )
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
        zone: ZoneId = ZoneId.systemDefault(),
        rules: AllowanceTesRules = presetRulesForProfile(TES_PROFILE_SOTE)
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
                val subSummary = computeRangeAllowances(subStart, subEnd, dayMap, zone, rules)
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
            extraCompDates = compDates,
            rules = getAllowanceTesRules(context)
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
        val monthlySalaryValue = resolveProratedMonthlySalaryValue(context, targetYm)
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
            val tesRules = getAllowanceTesRules(context)
            val pSummary = computeRangeAllowances(pStart, pEnd, mergedDays, rules = tesRules)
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
                    workTimePercent = pWorkPct,
                    fullPeriodRegularMinutes = tesRules.fullPeriodRegularMinutes,
                    holidayReductionMinutes = tesRules.holidayReductionMinutes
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
            val isMonthlyPrimary = isMain || (mainPayday !in byDate && groups.isEmpty())
            val fixedUnion = if (isMonthlyPrimary) getUnionFeeFixedMonthlyEuros(context) else 0.0
            val mainBenefits = if (isMonthlyPrimary) {
                computeMonthlyBenefitsImpactPure(getFringeBenefits(context), targetYm)
            } else {
                BenefitsImpactSummary()
            }
            val appliedTaxFreeBenefit = mainBenefits.taxFreeDeductionEuros.coerceIn(0.0, grpGross.coerceAtLeast(0.0))
            val grpCashGross = (grpGross - appliedTaxFreeBenefit).coerceAtLeast(0.0)
            val grpNet = if (grpGross > 0.0) {
                if (isMonthlyPrimary && mainBenefits.hasAny) {
                    val taxPctP = getTaxPercent(context, pDate)
                    if (taxPctP != null) {
                        computeMonthlyNetWithBenefitsPure(
                            grossEuros = grpGross,
                            taxPercent = taxPctP,
                            includeStatutory = isIncludeStatutoryDeductions(context),
                            statutoryPercent = getStatutoryDeductionsPercent(context),
                            unionMode = getUnionFeeMode(context),
                            unionRateOrFixed = getUnionFeeRawValue(context),
                            benefits = mainBenefits
                        )
                    } else {
                        null
                    }
                } else if (isMonthlyPrimary) {
                    estimateMonthlyNetEuros(context, grpGross, pDate)
                } else {
                    estimateNetEuros(context, grpGross, pDate)
                }
            } else {
                null
            }
            val dedLabel = if (grpNet != null) formatDeductionPercentCompact(context, pDate) else null
            val periodsWorkedMins = pItems.sumOf { it.totalMinutes }
            var grpBaseHourly: Double? = null
            var grpEffHourly: Double? = null
            var grpBoostPct = 0
            if (isMain && grpBase > 0.0 && monthSalary != null) {
                val monthlyDivisorForMonth = if (monthSalary.mode == SALARY_MODE_MONTHLY) {
                    monthSalary.monthlyDivisor
                } else {
                    resolveSalaryForDate(context, targetYm.atDay(1))
                        ?.takeIf { it.mode == SALARY_MODE_MONTHLY }
                        ?.monthlyDivisor
                        ?: getMonthlyDivisor(context)
                }
                val baseH = if (monthlySalaryValue != null) {
                    monthlySalaryValue / monthlyDivisorForMonth.coerceAtLeast(1).toDouble()
                } else {
                    entryHourlyRate(monthSalary)
                }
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
                    hourlyBoostPercent = grpBoostPct,
                    taxFreeBenefitDeductionEuros = appliedTaxFreeBenefit,
                    taxableBenefitOnTopEuros = mainBenefits.taxableOnTopEuros,
                    netBenefitDeductionEuros = mainBenefits.netDeductionEuros,
                    cashGrossEuros = grpCashGross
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
        val editor = context.numeronPrefs().edit()
        for (k in PERIOD_WORK_PERCENT_OVERRIDE_PREF_KEYS) {
            editor.remove(prefKey(context, k))
        }
        editor.apply()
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
                val holRedMin = getAllowanceTesRules(context).holidayReductionMinutes
                total += Math.round(holRedMin * (pct / 100.0)).toInt()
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

        val tesRules = getAllowanceTesRules(context)
        return detectPeriodWorkPercentMismatchPure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            totalWorkedMinutes = totalWorkedMinutes,
            configuredPercent = resolveBaseWorkTimePercentForDate(context, periodStart),
            dayMap = dayMap,
            periodBalance = periodBalance,
            availableMonths = availableMonths,
            fullPeriodRegularMinutes = tesRules.fullPeriodRegularMinutes,
            holidayReductionMinutes = tesRules.holidayReductionMinutes
        )
    }

    internal fun detectPeriodWorkPercentMismatchPure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        totalWorkedMinutes: Int,
        configuredPercent: Int,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        periodBalance: PeriodBalanceResult? = null,
        availableMonths: Set<String>? = null,
        fullPeriodRegularMinutes: Int = FULL_PERIOD_REGULAR_MINUTES,
        holidayReductionMinutes: Int = ARKIPYHA_REDUCTION_MINUTES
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

        val fullTimeNorm = (fullPeriodRegularMinutes - (weekdayHolidays + vacationWeekdays) * holidayReductionMinutes)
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

    fun replaceSalaryHistoryEntry(context: Context, oldEffectiveFrom: LocalDate, newEntry: SalaryHistoryEntry) {
        if (newEntry.value <= 0.0 || !newEntry.value.isFinite()) return
        val safeEntry = newEntry.copy(
            mode = if (newEntry.mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY,
            monthlyDivisor = newEntry.monthlyDivisor.coerceIn(100, 220)
        )
        val updated = getSalaryHistory(context)
            .filter { it.effectiveFrom != oldEffectiveFrom && it.effectiveFrom != safeEntry.effectiveFrom }
            .toMutableList()
        updated.add(safeEntry)
        persistSalaryHistory(context, updated)
    }

    fun addPastSalaryEntryWithCurrentStart(
        context: Context,
        pastEntry: SalaryHistoryEntry,
        newCurrentEffectiveFrom: LocalDate?
    ) {
        if (pastEntry.value <= 0.0 || !pastEntry.value.isFinite()) return
        val safePast = pastEntry.copy(
            mode = if (pastEntry.mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY,
            monthlyDivisor = pastEntry.monthlyDivisor.coerceIn(100, 220)
        )
        val existing = getSalaryHistory(context)
        val updated = if (existing.size == 1 && existing[0].effectiveFrom == EPOCH_DATE && newCurrentEffectiveFrom != null) {
            val movedCurrent = existing[0].copy(effectiveFrom = newCurrentEffectiveFrom)
            mutableListOf(movedCurrent).apply {
                if (safePast.effectiveFrom != movedCurrent.effectiveFrom) {
                    add(safePast)
                } else {
                    set(0, safePast)
                }
            }
        } else {
            existing.filter { it.effectiveFrom != safePast.effectiveFrom }.toMutableList().apply {
                add(safePast)
            }
        }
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
        val editor = context.numeronPrefs().edit()
            .putBoolean(prefKey(context, PREF_ESTIMATES_ENABLED), false)
        for (k in SALARY_SETTINGS_CLEAR_PREF_KEYS) {
            editor.remove(prefKey(context, k))
        }
        editor.apply()
        invalidateSalaryCache()
    }

    fun resolveSalaryForDate(context: Context, date: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        val raw = history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
        return applyExperienceBonusToEntry(context, raw, date)
    }

    /**
     * Laskee kalenterikuukauden päiväsuhteutetun täyden kuukausipalkan (100 % työajalla),
     * jotta kesken kuukauden voimaan tullut palkankorotus tai palkkamuodon vaihdos jakautuu
     * tarkasti oikeassa suhteessa vanhan ja uuden palkan kesken.
     */
    internal fun computeProratedMonthlySalaryValuePure(
        history: List<SalaryHistoryEntry>,
        ym: YearMonth
    ): Double? {
        if (history.isEmpty()) return null
        val sorted = history.sortedBy { it.effectiveFrom }
        val mStart = ym.atDay(1)
        val mEnd = ym.atEndOfMonth()
        val hasMidMonthChange = sorted.size > 1 && sorted.any {
            it.effectiveFrom.isAfter(mStart) && !it.effectiveFrom.isAfter(mEnd)
        }
        if (!hasMidMonthChange) {
            val single = sorted.lastOrNull { !it.effectiveFrom.isAfter(mEnd) } ?: sorted.first()
            return single.takeIf { it.mode == SALARY_MODE_MONTHLY && it.value > 0.0 }?.value
        }
        val totalDays = ym.lengthOfMonth()
        if (totalDays <= 0) return null
        var monthlySum = 0.0
        var monthlyDays = 0
        var histIdx = 0
        var d = mStart
        while (!d.isAfter(mEnd)) {
            while (histIdx + 1 < sorted.size && !sorted[histIdx + 1].effectiveFrom.isAfter(d)) {
                histIdx++
            }
            val entry = sorted[histIdx]
            if (entry.mode == SALARY_MODE_MONTHLY && entry.value > 0.0) {
                monthlySum += entry.value
                monthlyDays++
            }
            d = d.plusDays(1)
        }
        if (monthlyDays <= 0) return null
        return monthlySum / totalDays.toDouble()
    }

    fun resolveProratedMonthlySalaryValue(context: Context, ym: YearMonth): Double? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val rawVal = computeProratedMonthlySalaryValuePure(getSalaryHistory(context), ym) ?: return null
        val expPct = resolveExperienceBonusPercentForDate(context, ym.atDay(1))
        return if (expPct > 0.0) rawVal * (1.0 + expPct / 100.0) else rawVal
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

    private fun formatSalaryEntryAmount(context: Context, entry: SalaryHistoryEntry, en: Boolean): String {
        val amt = formatEuros(entry.value, en)
        return if (entry.mode == SALARY_MODE_HOURLY) {
            "$amt/h"
        } else {
            "$amt/${DemoModeHelper.str(context, R.string.unit_month_short)}"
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
        val hasRangeNet = if (rangeStart.year == rangeEnd.year && rangeEnd.year < today.year) {
            resolveYearlyEffectiveDeductionPercent(context, rangeEnd.year, today) != null
        } else {
            getTotalDeductionPercent(context, rangeEnd) != null
        }
        val curYearTaxEntries = if (rangeEnd.year == today.year) {
            getTaxHistory(context).filter { it.effectiveFrom.year == today.year }
        } else {
            emptyList()
        }
        val rangeTax = if (rangeEnd.year == today.year) getTaxPercent(context, rangeEnd) else null
        val todayTax = if (rangeEnd.year == today.year) getTaxPercent(context, today) else null
        val hasDedicatedRangeTax = (rangeTax != null && todayTax != null && abs(rangeTax - todayTax) >= 0.005) ||
            (curYearTaxEntries.size > 1 && curYearTaxEntries.any { !it.effectiveFrom.isAfter(rangeEnd) })
        val taxSuffix = if (info.isHistoricalRange && rangeEnd.year == today.year && hasRangeNet && !hasDedicatedRangeTax) {
            " ${DemoModeHelper.str(context, R.string.salary_basis_tax_caveat_suffix)}"
        } else {
            ""
        }
        val expSuffix = if (info.slices.any { it.entry.mode == SALARY_MODE_MONTHLY }) {
            val expStart = Math.round(resolveExperienceBonusPercentForDate(context, rangeStart)).toInt()
            val expEnd = Math.round(resolveExperienceBonusPercentForDate(context, rangeEnd)).toInt()
            when {
                expStart <= 0 && expEnd <= 0 -> ""
                expStart == expEnd -> " ${DemoModeHelper.str(context, R.string.salary_basis_exp_bonus_suffix, expEnd)}"
                expStart > 0 && expEnd > 0 -> " ${DemoModeHelper.str(context, R.string.salary_basis_exp_bonus_step_suffix, expStart, expEnd)}"
                else -> " ${DemoModeHelper.str(context, R.string.salary_basis_exp_bonus_up_to_suffix, maxOf(expStart, expEnd))}"
            }
        } else {
            ""
        }
        val extraSuffix = "$expSuffix$taxSuffix"

        if (info.slices.size > 1) {
            val parts = info.slices.map { slice ->
                val amt = formatSalaryEntryAmount(context, slice.entry, en)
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
            return SalaryBasisNotice(text = "$msg$extraSuffix", isWarning = warn)
        }

        val slice = info.slices.first()
        val entry = slice.entry
        val amt = formatSalaryEntryAmount(context, entry, en)
        val untilExcl = slice.validUntilExclusive

        if (!info.isHistoricalRange) {
            if (entry.effectiveFrom != EPOCH_DATE && rangeStart.isBefore(entry.effectiveFrom)) {
                val warnBase = DemoModeHelper.str(
                    context,
                    R.string.salary_basis_from_warn,
                    entry.effectiveFrom.format(fmt),
                    amt
                )
                return SalaryBasisNotice(
                    text = "$warnBase$expSuffix",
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
        return if (extraSuffix.isNotEmpty()) {
            baseNotice.copy(text = "${baseNotice.text}$extraSuffix")
        } else {
            baseNotice
        }
    }

    private fun entryHourlyRate(entry: SalaryHistoryEntry): Double =
        if (entry.mode == SALARY_MODE_HOURLY) entry.value else entry.value / entry.monthlyDivisor.toDouble()

    internal fun computeRuleAllowanceEurosPure(
        minutes: Int,
        hourlyRate: Double,
        rate: Double,
        isEuroMode: Boolean
    ): Double {
        if (minutes <= 0 || !rate.isFinite() || rate <= 0.0) return 0.0
        return if (isEuroMode) {
            (minutes / 60.0) * rate
        } else {
            (minutes / 60.0) * hourlyRate * (rate / 100.0)
        }
    }

    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now(),
        paidHolidayMinutes: Int = 0
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = entryHourlyRate(entry)
        val rules = getAllowanceTesRules(context)
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        val evening = computeRuleAllowanceEurosPure(summary.eveningMinutes, hourly, rules.eveningRate, isEuro)
        val night = computeRuleAllowanceEurosPure(summary.nightMinutes, hourly, rules.nightRate, isEuro)
        val saturday = computeRuleAllowanceEurosPure(summary.saturdayMinutes, hourly, rules.saturdayRate, isEuro)
        val sunday = computeRuleAllowanceEurosPure(summary.sundayMinutes, hourly, rules.sundayRatePercent, isEuroMode = false)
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
        val hasMidRangeChange = (history.size > 1 && history.any {
            it.effectiveFrom.isAfter(startDate) && !it.effectiveFrom.isAfter(endDate)
        }) || hasExperienceBonusStepInRange(context, startDate, endDate)
        val rules = getAllowanceTesRules(context)
        val isEuro = rules.rateMode == ALLOWANCE_RATE_MODE_EURO
        val summary = precomputedSummary ?: computeRangeAllowances(startDate, endDate, dayMap, zone, rules)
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
                val daySummary = computeRangeAllowances(d, d, dayMap, zone, rules)
                if (daySummary.totalMinutes > 0) {
                    val entry = applyExperienceBonusToEntry(context, history[histIdx], d)
                    val r = entryHourlyRate(entry)
                    evEur += computeRuleAllowanceEurosPure(daySummary.eveningMinutes, r, rules.eveningRate, isEuro)
                    niEur += computeRuleAllowanceEurosPure(daySummary.nightMinutes, r, rules.nightRate, isEuro)
                    saEur += computeRuleAllowanceEurosPure(daySummary.saturdayMinutes, r, rules.saturdayRate, isEuro)
                    suEur += computeRuleAllowanceEurosPure(daySummary.sundayMinutes, r, rules.sundayRatePercent, isEuroMode = false)
                    baseEur += (daySummary.totalMinutes / 60.0) * r
                    weightedRateSum += r * daySummary.totalMinutes
                    weightedMinutes += daySummary.totalMinutes
                }
            }
            d = d.plusDays(1)
        }

        val endEntryRaw = history.lastOrNull { !it.effectiveFrom.isAfter(endDate) } ?: history.first()
        val endEntry = applyExperienceBonusToEntry(context, endEntryRaw, endDate)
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
                    val hEntry = applyExperienceBonusToEntry(context, history[hHistIdx], hd)
                    if (hEntry.mode == SALARY_MODE_MONTHLY) {
                        val basePct = resolveBasePercentFromHistory(workHistory, defPct, hd)
                        val pct = if (anchor != null) {
                            val pStart = ShiftDomainUtils.resolvePeriodRange(hd, anchor).start
                            (overrides[pStart] ?: basePct).coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
                        } else {
                            basePct
                        }
                        val hMins = Math.round(rules.holidayReductionMinutes * (pct / 100.0)).toInt()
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
        workTimePercent: Int = DEFAULT_WORK_TIME_PERCENT,
        fullPeriodRegularMinutes: Int = FULL_PERIOD_REGULAR_MINUTES,
        holidayReductionMinutes: Int = ARKIPYHA_REDUCTION_MINUTES
    ): PeriodOvertimeEstimate? {
        if (ChronoUnit.DAYS.between(periodStart, periodEnd) != 20L) return null
        if (totalWorkedMinutes <= 0 && (periodBalance == null || periodBalance.diffMinutes <= 0)) return null

        val safeWorkPct = workTimePercent.coerceIn(MIN_WORK_TIME_PERCENT, MAX_WORK_TIME_PERCENT)
        val workFactor = safeWorkPct / 100.0

        val weekdayHolidays = countWeekdayHolidayReductions(periodStart, periodEnd)
        val fullTimeThreshold = (fullPeriodRegularMinutes - weekdayHolidays * holidayReductionMinutes)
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
        val thresholdUsed = (fullTimeThreshold - vacationWeekdays * holidayReductionMinutes).coerceAtLeast(0)
        val thresholdOvertime = (totalWorkedMinutes - thresholdUsed).coerceAtLeast(0)

        val balanceOvertime = if (periodBalance != null && periodBalance.diffMinutes > 0) {
            if (safeWorkPct >= 100) {
                val reconstructedFullTime = periodBalance.plannedMinutes + (preKnownAbsenceWeekdays * holidayReductionMinutes)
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
        bonusVacationBasePayEuros: Double? = null,
        holidayBonusCreditMonths: Int = 12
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
        val safeCreditMonths = holidayBonusCreditMonths.coerceIn(0, 12)
        var bonusUsesCalDays = false
        val bonusEur = when (safeMode) {
            HOLIDAY_BONUS_KT_4 -> if (safeCreditMonths > 0) referenceMonthlySalary * 0.04 * safeCreditMonths.toDouble() else null
            HOLIDAY_BONUS_KT_5 -> if (safeCreditMonths > 0) referenceMonthlySalary * 0.05 * safeCreditMonths.toDouble() else null
            HOLIDAY_BONUS_KT_6 -> if (safeCreditMonths > 0) referenceMonthlySalary * 0.06 * safeCreditMonths.toDouble() else null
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
            holidayBonusUsesCalendarDays = bonusUsesCalDays,
            holidayBonusCreditMonths = safeCreditMonths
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
