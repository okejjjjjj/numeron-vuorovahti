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

    fun invalidateSalaryCache() {
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = null
            cachedHistoryEntries = null
            cachedPeriodWorkPctDemo = null
            cachedPeriodWorkPctMap = null
            cachedWorkPctHistoryDemo = null
            cachedWorkPctHistoryEntries = null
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

    fun isKtHolidayBonusMode(mode: String): Boolean =
        mode == HOLIDAY_BONUS_KT_4 || mode == HOLIDAY_BONUS_KT_5 || mode == HOLIDAY_BONUS_KT_6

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
        return if (entry.mode == SALARY_MODE_HOURLY) {
            "${formatEuros(entry.value, en)}/h"
        } else {
            val parts = ArrayList<String>(3)
            parts.add("${formatEuros(entry.value, en)}/kk")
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
            parts.joinToString(" • ")
        }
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

        val usePlannedSnapshot = periodBalance != null && periodBalance.plannedMinutes > 0
        val referenceMinutes = if (usePlannedSnapshot) periodBalance!!.plannedMinutes else totalWorkedMinutes
        val configuredPct = resolveBaseWorkTimePercentForDate(context, periodStart)
        val expectedMinutes = Math.round(fullTimeNorm * (configuredPct / 100.0)).toInt()
        val diffMinutes = referenceMinutes - expectedMinutes

        // Jos jaksolla on kokopäiväinen muu poissaolo (esim. lomaraha-, hoito-, opinto- tai sairausloma)
        // tai poissaolo ilman alkuperäistä julkaisusuunnitelmaa ja tunnit jäävät alle normin,
        // syynä on todennäköisesti poissaolo eikä työaikaprosentin muutos.
        if (diffMinutes < 0 && (hasFullDayOtherAbsence || (!usePlannedSnapshot && hasAnyOtherAbsence))) return null

        // Vaaditaan vähintään 10 h ero ja vähintään 10 %-yksikön poikkeama (välttää yhden lisävuoron hälyt)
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
        editor.putString(kMode, safeMode)
        editor.putInt(kDiv, safeDiv)
        if (value > 0.0 && value.isFinite()) {
            editor.putString(kVal, String.format(Locale.US, "%.2f", value))
            val updatedHistory = if (applyToOlder) {
                listOf(SalaryHistoryEntry(EPOCH_DATE, safeMode, value, safeDiv))
            } else {
                val cutoff = effectiveFrom
                val existing = getSalaryHistory(context)
                val kept = existing.filter { it.effectiveFrom.isBefore(cutoff) }.toMutableList()
                kept.add(SalaryHistoryEntry(cutoff, safeMode, value, safeDiv))
                kept.sortedBy { it.effectiveFrom }
            }
            editor.putString(kHist, serializeHistory(updatedHistory))
        } else {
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
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .remove(prefKey(context, PREF_HOLIDAY_BONUS_MODE))
            .remove(prefKey(context, PREF_HOLIDAY_BONUS_MONTH))
            .remove(prefKey(context, PREF_WORK_TIME_PERCENT))
            .remove(prefKey(context, PREF_PERIOD_WORK_PERCENT_JSON))
            .apply()
        invalidateSalaryCache()
    }

    fun resolveSalaryForDate(context: Context, date: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        if (!isSalaryEstimatesEnabled(context)) return null
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        return history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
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

        var d = startDate
        while (!d.isAfter(endDate)) {
            val day = dayMap[d]
            if (day != null && day.shifts.isNotEmpty()) {
                val daySummary = computeRangeAllowances(d, d, dayMap, zone)
                if (daySummary.totalMinutes > 0) {
                    val entry = history.lastOrNull { !it.effectiveFrom.isAfter(d) } ?: history.first()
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
            var hd = startDate
            while (!hd.isAfter(endDate)) {
                if (isWeekdayHolidayReductionDate(hd)) {
                    val hEntry = history.lastOrNull { !it.effectiveFrom.isAfter(hd) } ?: history.first()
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
