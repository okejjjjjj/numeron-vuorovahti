package fi.numeron.vuorovahti

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap
import java.time.Duration
import java.time.ZoneId
import android.content.Context
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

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
    val appliedEntry: SalaryHistoryEntry? = null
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

/**
 * Laskee arvioidut SOTE-TES:n mukaiset haittatyölisätunnit (II luku 11–13 §):
 * - Iltatyö (15 %): klo 18:00–22:00
 * - Yötyö (40 %): klo 22:00–07:00
 * - Lauantaityö (20 %): lauantai klo 06:00–18:00 (paitsi jos päivä on virallinen pyhä)
 * - Sunnuntai- ja arkipyhätyö (100 %): sunnuntait ja viralliset arkipyhät klo 00:00–24:00
 *   sekä lauantai ja arkipyhien aattopäivät (ml. joulu- ja juhannusaatto) klo 18:00–24:00
 */
object ShiftAllowanceHelper {

    private const val MAX_CACHED_YEARS = 32
    private val officialHolidayCache = ConcurrentHashMap<Int, Set<LocalDate>>()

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
            for (shift in shifts) {
                val wallDur = ShiftDomainUtils.shiftDurationMinutes(shift.startMinutes, shift.endMinutes)
                val (startZdt, endZdt) = ShiftDomainUtils.resolveShiftZonedBounds(
                    d,
                    shift.startMinutes,
                    shift.endMinutes,
                    zone
                )
                val dur = Duration.between(startZdt, endZdt).toMinutes().toInt()
                if (dur <= 0) continue
                shiftCount++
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

    private const val PREF_SALARY_MODE = "allowance_salary_mode"
    private const val PREF_SALARY_VALUE = "allowance_salary_value"
    private const val PREF_MONTHLY_DIVISOR = "allowance_monthly_divisor"
    private const val PREF_SALARY_HISTORY = "allowance_salary_history_json"

    private const val RATE_EVENING = 0.15
    private const val RATE_NIGHT = 0.40
    private const val RATE_SATURDAY = 0.20
    private const val RATE_SUNDAY = 1.00

    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)
    private val salaryCacheLock = Any()
    private var cachedHistoryDemo: Boolean? = null
    private var cachedHistoryEntries: List<SalaryHistoryEntry>? = null

    fun invalidateSalaryCache() {
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = null
            cachedHistoryEntries = null
        }
    }

    private fun prefKey(context: Context, baseKey: String): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$baseKey" else baseKey

    fun clearDemoSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("demo_$PREF_SALARY_MODE")
            .remove("demo_$PREF_SALARY_VALUE")
            .remove("demo_$PREF_MONTHLY_DIVISOR")
            .remove("demo_$PREF_SALARY_HISTORY")
            .apply()
        invalidateSalaryCache()
    }

    fun getSalaryMode(context: Context): String {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey(context, PREF_SALARY_MODE), SALARY_MODE_MONTHLY)
        return if (raw == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
    }

    fun getSalaryValue(context: Context): Double {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey(context, PREF_SALARY_VALUE), "").orEmpty().trim().replace(",", ".")
        return raw.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: 0.0
    }

    fun getMonthlyDivisor(context: Context): Int {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(prefKey(context, PREF_MONTHLY_DIVISOR), DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
    }

    fun getSalaryHistory(context: Context): List<SalaryHistoryEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedHistoryEntries
            if (cached != null && cachedHistoryDemo == demo) {
                return cached
            }
        }
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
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
        if (list.isEmpty()) {
            val legacyVal = getSalaryValue(context)
            if (legacyVal > 0.0) {
                list.add(
                    SalaryHistoryEntry(
                        effectiveFrom = EPOCH_DATE,
                        mode = getSalaryMode(context),
                        value = legacyVal,
                        monthlyDivisor = getMonthlyDivisor(context)
                    )
                )
            }
        }
        val sorted = list.sortedBy { it.effectiveFrom }
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = demo
            cachedHistoryEntries = sorted
        }
        return sorted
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
        val editor = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE).edit()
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
        editor.apply()
        invalidateSalaryCache()
    }

    fun clearSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .apply()
        invalidateSalaryCache()
    }

    fun resolveSalaryForDate(context: Context, date: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        return history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
    }

    fun resolveHourlyRate(context: Context, date: LocalDate = LocalDate.now()): Double? {
        val entry = resolveSalaryForDate(context, date) ?: return null
        return if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
    }

    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now()
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val basePay = (summary.totalMinutes / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow,
            appliedEntry = entry
        )
    }

    fun formatEuros(amount: Double, en: Boolean): String {
        val safe = if (amount.isFinite()) amount else 0.0
        val sep = if (en) "." else ","
        val formatted = String.format(Locale.US, "%,.2f", safe)
            .replace(",", " ")
            .replace(".", sep)
        return "$formatted €"
    }
}
