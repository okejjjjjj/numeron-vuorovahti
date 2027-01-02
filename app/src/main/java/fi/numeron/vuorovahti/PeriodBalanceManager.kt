package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import java.time.temporal.ChronoUnit

data class PlannedDayBaseline(
    val minutes: Int,
    val startText: String,
    val endText: String
)

data class PeriodBaseline(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val plannedDays: Map<LocalDate, PlannedDayBaseline>,
    val capturedMonths: Set<String>,
    val manualOverride: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val isFrozen: Boolean = false,
    val frozenPlannedMinutes: Int = 0,
    val lastEffectiveMinutes: Int? = null,
    val lastDiffMinutes: Int? = null,
    val lastCreditedSickDays: Int = 0,
    val lastCreditedSickMinutes: Int = 0,
    val capturedDate: LocalDate? = null
) {
    fun requiredMonths(): Set<String> {
        val m1 = YearMonth.from(periodStart).toString()
        val m2 = YearMonth.from(periodEnd).toString()
        return if (m1 == m2) setOf(m1) else setOf(m1, m2)
    }

    fun isComplete(): Boolean {
        if (isFrozen) return frozenPlannedMinutes > 0 && lastEffectiveMinutes != null && lastDiffMinutes != null
        return requiredMonths().all { it in capturedMonths } &&
            plannedDays.values.any { it.minutes > 0 }
    }

    fun totalPlannedMinutes(): Int {
        return if (isFrozen && frozenPlannedMinutes > 0) {
            frozenPlannedMinutes
        } else {
            plannedDays.values.sumOf { it.minutes }
        }
    }
}

enum class DayShiftChangeKind {
    NONE,
    CHANGED,
    REMOVED,
    ADDED
}

data class DayBalanceInfo(
    val date: LocalDate,
    val plannedMinutes: Int,
    val plannedStartText: String,
    val plannedEndText: String,
    val actualMinutes: Int,
    val effectiveMinutes: Int,
    val diffMinutes: Int,
    val isCreditedSick: Boolean,
    val isCreditedOtherAbsence: Boolean,
    val changeKind: DayShiftChangeKind = DayShiftChangeKind.NONE,
    val actualStartText: String = "",
    val actualEndText: String = "",
    val relatedMoveDate: LocalDate? = null
)

data class PeriodBalanceResult(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val plannedMinutes: Int,
    val effectiveMinutes: Int,
    val diffMinutes: Int,
    val creditedSickDays: Int,
    val creditedSickMinutes: Int,
    val dayDetails: Map<LocalDate, DayBalanceInfo>,
    val isFrozenSummary: Boolean = false,
    val capturedMidPeriodDate: LocalDate? = null
)

object PeriodBalanceManager {

    const val PREF_ENABLED = PrefKeys.PERIOD_BALANCE_TRACKING_ENABLED
    private const val FILE_NAME = "vv_period_baselines.json"
    private const val DAILY_DETAIL_RETENTION_DAYS = 60L
    private const val FROZEN_SUMMARY_RETENTION_DAYS = 730L

    private val FMT_TIME_H_MM: DateTimeFormatter = ShiftDomainUtils.FMT_TIME_H_MM
    private val lock = Any()
    private var loaded: Boolean = false
    private val baselines = LinkedHashMap<LocalDate, PeriodBaseline>()
    private val removedPeriods = LinkedHashSet<LocalDate>()

    @Volatile
    var version: Long = 0L
        private set

    fun isEnabled(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        return prefs.getBoolean(PrefKeys.SHOW_SHIFT_PERIODS, true) &&
            prefs.getBoolean(PREF_ENABLED, true)
    }


    fun clearAllBaselines(context: Context) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (baselines.isNotEmpty() || removedPeriods.isNotEmpty()) {
                baselines.clear()
                removedPeriods.clear()
                version++
                persistLocked(context)
            }
        }
    }

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        synchronized(lock) {
            ensureLoadedLocked(context)
        }
    }

    fun runMaintenance(context: Context) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (applyRetentionPoliciesLocked()) {
                version++
                persistLocked(context)
            }
        }
    }

    fun getPeriodBoundsForDate(context: Context, date: LocalDate): Pair<LocalDate, LocalDate> {
        val range = ShiftDomainUtils.resolvePeriodRange(context, date)
        return range.start to range.end
    }

    private fun storageFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    private fun parseBaselineObject(obj: JSONObject, defaultUpdatedAtMs: Long): PeriodBaseline? {
        val start = try {
            LocalDate.parse(obj.optString("periodStart", ""))
        } catch (_: Exception) {
            return null
        }
        val end = try {
            LocalDate.parse(obj.optString("periodEnd", ""))
        } catch (_: Exception) {
            start.plusDays(ShiftDomainUtils.PERIOD_DAYS - 1L)
        }
        val months = mutableSetOf<String>()
        val mArr = obj.optJSONArray("capturedMonths")
        if (mArr != null) {
            for (j in 0 until mArr.length()) {
                val m = mArr.optString(j, "").trim()
                if (m.isNotEmpty()) months.add(m)
            }
        }
        val daysMap = LinkedHashMap<LocalDate, PlannedDayBaseline>()
        val dArr = obj.optJSONArray("plannedDays")
        if (dArr != null) {
            for (j in 0 until dArr.length()) {
                val dObj = dArr.optJSONObject(j) ?: continue
                val dDate = try {
                    LocalDate.parse(dObj.optString("date", ""))
                } catch (_: Exception) {
                    continue
                }
                val mins = dObj.optInt("minutes", 0)
                if (mins > 0) {
                    daysMap[dDate] = PlannedDayBaseline(
                        minutes = mins,
                        startText = dObj.optString("startText", ""),
                        endText = dObj.optString("endText", "")
                    )
                }
            }
        }
        val isFrozen = obj.optBoolean("isFrozen", false)
        val frozenPlan = obj.optInt("frozenPlannedMinutes", 0)
        val lastEff = if (obj.has("lastEffectiveMinutes") && !obj.isNull("lastEffectiveMinutes")) obj.optInt("lastEffectiveMinutes") else null
        val lastDiff = if (obj.has("lastDiffMinutes") && !obj.isNull("lastDiffMinutes")) obj.optInt("lastDiffMinutes") else null
        val capturedDate = obj.optString("capturedDate", "").trim().takeIf { it.isNotEmpty() }?.let { raw ->
            try { LocalDate.parse(raw) } catch (_: Exception) { null }
        }
        return PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = daysMap,
            capturedMonths = months,
            manualOverride = obj.optBoolean("manualOverride", false),
            updatedAtMs = obj.optLong("updatedAtMs", defaultUpdatedAtMs),
            isFrozen = isFrozen,
            frozenPlannedMinutes = frozenPlan,
            lastEffectiveMinutes = lastEff,
            lastDiffMinutes = lastDiff,
            lastCreditedSickDays = obj.optInt("lastCreditedSickDays", 0),
            lastCreditedSickMinutes = obj.optInt("lastCreditedSickMinutes", 0),
            capturedDate = capturedDate
        )
    }

    private fun serializeBaselinesLocked(): JSONArray {
        val arr = JSONArray()
        for (b in baselines.values.sortedBy { it.periodStart }) {
            val obj = JSONObject().apply {
                put("periodStart", b.periodStart.toString())
                put("periodEnd", b.periodEnd.toString())
                put("manualOverride", b.manualOverride)
                put("updatedAtMs", b.updatedAtMs)
                put("isFrozen", b.isFrozen)
                if (b.frozenPlannedMinutes > 0) put("frozenPlannedMinutes", b.frozenPlannedMinutes)
                if (b.lastEffectiveMinutes != null) put("lastEffectiveMinutes", b.lastEffectiveMinutes)
                if (b.lastDiffMinutes != null) put("lastDiffMinutes", b.lastDiffMinutes)
                if (b.lastCreditedSickDays > 0) put("lastCreditedSickDays", b.lastCreditedSickDays)
                if (b.lastCreditedSickMinutes > 0) put("lastCreditedSickMinutes", b.lastCreditedSickMinutes)
                if (b.capturedDate != null) put("capturedDate", b.capturedDate.toString())
            }
            val mArr = JSONArray()
            for (m in b.capturedMonths.sorted()) mArr.put(m)
            obj.put("capturedMonths", mArr)

            val dArr = JSONArray()
            for ((date, entry) in b.plannedDays.entries.sortedBy { it.key }) {
                dArr.put(
                    JSONObject().apply {
                        put("date", date.toString())
                        put("minutes", entry.minutes)
                        put("startText", entry.startText)
                        put("endText", entry.endText)
                    }
                )
            }
            obj.put("plannedDays", dArr)
            arr.put(obj)
        }
        return arr
    }

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val root = JsonFileStore.readJsonObject(storageFile(context)) ?: return
            baselines.clear()
            removedPeriods.clear()
            val arr = root.optJSONArray("periods")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val parsed = parseBaselineObject(obj, defaultUpdatedAtMs = 0L) ?: continue
                    baselines[parsed.periodStart] = parsed
                }
            }
            val remArr = root.optJSONArray("removedPeriods")
            if (remArr != null) {
                for (i in 0 until remArr.length()) {
                    val raw = remArr.optString(i, "").trim()
                    if (raw.isNotEmpty()) {
                        try { removedPeriods.add(LocalDate.parse(raw)) } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyRetentionPoliciesLocked(): Boolean {
        val today = LocalDate.now()
        val detailCutoff = today.minusDays(DAILY_DETAIL_RETENTION_DAYS)
        val summaryCutoff = today.minusDays(FROZEN_SUMMARY_RETENTION_DAYS)
        var changed = false

        // 1. Poista yli 24 kk (730 pv) sitten päättyneet jaksot kokonaan
        val expiredKeys = baselines.values.filter { it.periodEnd.isBefore(summaryCutoff) }.map { it.periodStart }
        for (k in expiredKeys) {
            baselines.remove(k)
            changed = true
        }

        // 2. Jäädytä yli 60 pv sitten päättyneet jaksot ja tyhjennä päiväkohtaiset kestot
        val toFreeze = baselines.values.filter { !it.isFrozen && it.periodEnd.isBefore(detailCutoff) }
        for (b in toFreeze) {
            val plannedTotal = b.totalPlannedMinutes()
            if (plannedTotal > 0 && b.lastEffectiveMinutes != null && b.lastDiffMinutes != null) {
                baselines[b.periodStart] = b.copy(
                    plannedDays = emptyMap(),
                    isFrozen = true,
                    frozenPlannedMinutes = plannedTotal
                )
                changed = true
            } else {
                // Ei koskaan laskettua lopputulosta yli 60 pv jälkeen -> siivotaan pois
                baselines.remove(b.periodStart)
                changed = true
            }
        }

        // 3. Siivoa jo päättyneet manuaalisesti poistetut jaksot
        val expiredRemoved = removedPeriods.filter { pStart ->
            pStart.plusDays(ShiftDomainUtils.PERIOD_DAYS - 1L).isBefore(today)
        }
        for (pStart in expiredRemoved) {
            removedPeriods.remove(pStart)
            changed = true
        }
        return changed
    }

    private fun persistLocked(context: Context) {
        applyRetentionPoliciesLocked()
        val root = JSONObject().put("periods", serializeBaselinesLocked())
        if (removedPeriods.isNotEmpty()) {
            val remArr = JSONArray()
            for (d in removedPeriods.sorted()) remArr.put(d.toString())
            root.put("removedPeriods", remArr)
        }
        JsonFileStore.writeAtomically(storageFile(context), root.toString())
    }

    fun getBaseline(context: Context, periodStart: LocalDate): PeriodBaseline? {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            baselines[periodStart]
        }
    }

    fun getPlannedDayBaseline(context: Context, periodStart: LocalDate, date: LocalDate): PlannedDayBaseline? {
        return getBaseline(context, periodStart)?.plannedDays?.get(date)
    }

    fun exportBaselinesJson(context: Context): JSONArray {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            serializeBaselinesLocked()
        }
    }

    fun importBaselinesJson(context: Context, arr: JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        var imported = 0
        val nowMs = System.currentTimeMillis()
        synchronized(lock) {
            ensureLoadedLocked(context)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val parsed = parseBaselineObject(obj, defaultUpdatedAtMs = nowMs) ?: continue
                removedPeriods.remove(parsed.periodStart)
                baselines[parsed.periodStart] = parsed
                imported++
            }
            if (imported > 0) {
                version++
                persistLocked(context)
            }
        }
        return imported
    }

    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int =
        ShiftDomainUtils.shiftDurationMinutes(date, shift)

    private fun summarizeDayShifts(date: LocalDate, shifts: List<CalendarDisplayShift>): PlannedDayBaseline? {
        if (shifts.isEmpty()) return null
        val total = shifts.sumOf { shiftDurationMinutes(date, it) }
        if (total <= 0) return null
        val first = shifts.minByOrNull { it.startMinutes } ?: shifts.first()
        val last = shifts.maxByOrNull { s ->
            if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
        } ?: shifts.last()
        return PlannedDayBaseline(
            minutes = total,
            startText = first.startText,
            endText = last.endText
        )
    }

    private fun buildFrozenSummaryResult(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        baseline: PeriodBaseline
    ): PeriodBalanceResult? {
        val eff = baseline.lastEffectiveMinutes ?: return null
        val diff = baseline.lastDiffMinutes ?: return null
        return PeriodBalanceResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            plannedMinutes = baseline.totalPlannedMinutes(),
            effectiveMinutes = eff,
            diffMinutes = diff,
            creditedSickDays = baseline.lastCreditedSickDays,
            creditedSickMinutes = baseline.lastCreditedSickMinutes,
            dayDetails = emptyMap(),
            isFrozenSummary = true,
            capturedMidPeriodDate = baseline.capturedDate?.takeIf { it.isAfter(periodStart) }
        )
    }

    /**
     * Päättelee, tallennetaanko jaksolle automaattinen vertailupohja annetulta kuukaudelta:
     * - Tuleva jakso (`periodStart > today`): päivittyy automaattisesti jakson alkuun asti.
     * - Meneillään oleva jakso (`periodStart <= today <= periodEnd`): tallennetaan kertaluonteisesti
     *   ensilatauksen aloitustiedoilla (ja täydennetään puuttuva rajakuukausi); lukittuu kun `isComplete()`.
     * - Mennyt jakso (`periodEnd < today`) tai käyttäjän poistama jakso: ei tallenneta automaattisesti.
     */
    internal fun shouldCapturePeriodBaselinePure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        today: LocalDate,
        existing: PeriodBaseline?,
        monthKey: String,
        isRemovedByUser: Boolean
    ): Boolean {
        if (isRemovedByUser) return false
        if (existing != null && (existing.manualOverride || existing.isFrozen)) return false
        if (periodEnd.isBefore(today)) return false
        if (periodStart.isAfter(today)) return true
        // Meneillään oleva jakso: tallennetaan vain puuttuvat kuukaudet kunnes jakso on kokonaan kasassa
        if (existing == null) return true
        if (existing.isComplete()) return false
        return monthKey !in existing.capturedMonths
    }

    internal fun shouldKeepMonthSnapshotForPeriodPure(
        monthPlannedEmpty: Boolean,
        existing: PeriodBaseline?,
        monthKey: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        today: LocalDate,
        monthHasAnyScheduledShifts: Boolean
    ): Boolean {
        if (!monthPlannedEmpty) return true
        val otherMonthAlreadyCaptured = existing != null &&
            existing.plannedDays.isNotEmpty() &&
            existing.capturedMonths.any { it != monthKey }
        if (otherMonthAlreadyCaptured) return true
        val crossesMonthBoundary = YearMonth.from(periodStart) != YearMonth.from(periodEnd)
        return periodStart.isAfter(today) && crossesMonthBoundary && monthHasAnyScheduledShifts
    }

    /**
     * Tallentaa automaattisesti pohjasuunnitelman tuleville 3 viikon jaksoille (jakson alkuun asti)
     * sekä kertaluonteisesti parhaillaan meneillään olevalle jaksolle ensilatauksen aloitustiedoilla.
     */
    fun recordMonthSnapshot(context: Context, monthData: MonthDisplayData) {
        if (DemoModeHelper.isDemoEnabled(context)) return

        val ym = try {
            YearMonth.of(monthData.year, monthData.month)
        } catch (_: Exception) {
            return
        }
        val monthKey = ym.toString()
        val firstOfMonth = ym.atDay(1)
        val lastOfMonth = ym.atEndOfMonth()
        val today = LocalDate.now()

        val overlappingPeriods = LinkedHashSet<Pair<LocalDate, LocalDate>>()
        var cursor = firstOfMonth
        while (!cursor.isAfter(lastOfMonth)) {
            overlappingPeriods.add(getPeriodBoundsForDate(context, cursor))
            cursor = cursor.plusDays(7)
        }
        overlappingPeriods.add(getPeriodBoundsForDate(context, lastOfMonth))

        val monthHasAnyScheduledShifts = monthData.days.values.any { it.shifts.isNotEmpty() }

        synchronized(lock) {
            ensureLoadedLocked(context)
            var changed = false

            for ((pStart, pEnd) in overlappingPeriods) {
                val existing = baselines[pStart]
                if (!shouldCapturePeriodBaselinePure(pStart, pEnd, today, existing, monthKey, pStart in removedPeriods)) {
                    continue
                }

                val rangeStart = if (pStart.isAfter(firstOfMonth)) pStart else firstOfMonth
                val rangeEnd = if (pEnd.isBefore(lastOfMonth)) pEnd else lastOfMonth

                val monthPlanned = LinkedHashMap<LocalDate, PlannedDayBaseline>()
                var d = rangeStart
                while (!d.isAfter(rangeEnd)) {
                    val day = monthData.days[d]
                    if (day != null && day.shifts.isNotEmpty()) {
                        summarizeDayShifts(d, day.shifts)?.let { monthPlanned[d] = it }
                    }
                    d = d.plusDays(1)
                }

                if (!shouldKeepMonthSnapshotForPeriodPure(
                        monthPlannedEmpty = monthPlanned.isEmpty(),
                        existing = existing,
                        monthKey = monthKey,
                        periodStart = pStart,
                        periodEnd = pEnd,
                        today = today,
                        monthHasAnyScheduledShifts = monthHasAnyScheduledShifts
                    )
                ) {
                    continue
                }

                val mergedDays = LinkedHashMap<LocalDate, PlannedDayBaseline>()
                existing?.plannedDays?.forEach { (date, entry) ->
                    if (YearMonth.from(date) != ym) {
                        mergedDays[date] = entry
                    }
                }
                mergedDays.putAll(monthPlanned)

                val mergedMonths = LinkedHashSet<String>()
                existing?.capturedMonths?.let { mergedMonths.addAll(it) }
                mergedMonths.add(monthKey)

                val isOngoingCapture = !pStart.isAfter(today)
                val targetCapturedDate = if (isOngoingCapture) {
                    existing?.capturedDate ?: today
                } else {
                    null
                }

                if (existing == null ||
                    existing.plannedDays != mergedDays ||
                    existing.capturedMonths != mergedMonths ||
                    existing.capturedDate != targetCapturedDate
                ) {
                    baselines[pStart] = PeriodBaseline(
                        periodStart = pStart,
                        periodEnd = pEnd,
                        plannedDays = mergedDays,
                        capturedMonths = mergedMonths,
                        manualOverride = false,
                        updatedAtMs = System.currentTimeMillis(),
                        capturedDate = targetCapturedDate
                    )
                    changed = true
                }
            }

            if (changed) {
                version++
                persistLocked(context)
            }
        }
    }

    fun saveManualBaseline(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        combinedDayMap: Map<LocalDate, CalendarDisplayDay>
    ): Boolean {
        val planned = LinkedHashMap<LocalDate, PlannedDayBaseline>()
        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val day = combinedDayMap[d]
            if (day != null && day.shifts.isNotEmpty()) {
                summarizeDayShifts(d, day.shifts)?.let { planned[d] = it }
            }
            d = d.plusDays(1)
        }
        if (planned.isEmpty()) return false

        val reqMonths = LinkedHashSet<String>().apply {
            add(YearMonth.from(periodStart).toString())
            add(YearMonth.from(periodEnd).toString())
        }
        val today = LocalDate.now()
        synchronized(lock) {
            ensureLoadedLocked(context)
            removedPeriods.remove(periodStart)
            baselines[periodStart] = PeriodBaseline(
                periodStart = periodStart,
                periodEnd = periodEnd,
                plannedDays = planned,
                capturedMonths = reqMonths,
                manualOverride = true,
                updatedAtMs = System.currentTimeMillis(),
                isFrozen = false,
                frozenPlannedMinutes = 0,
                capturedDate = if (today.isAfter(periodStart)) today else null
            )
            version++
            schedulePersistLocked(context)
        }
        return true
    }

    fun removeBaseline(context: Context, periodStart: LocalDate) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            val removedExisting = baselines.remove(periodStart) != null
            val markedRemoved = removedPeriods.add(periodStart)
            if (removedExisting || markedRemoved) {
                version++
                schedulePersistLocked(context)
            }
        }
    }

    private fun schedulePersistLocked(context: Context) {
        val appCtx = context.applicationContext
        JsonFileStore.persistAsyncOrSync(lock) {
            persistLocked(appCtx)
        }
    }

    private fun updateCachedOutcomeIfChanged(
        context: Context,
        periodStart: LocalDate,
        plannedMinutes: Int,
        effectiveMinutes: Int,
        diffMinutes: Int,
        creditedSickDays: Int,
        creditedSickMinutes: Int
    ) {
        val today = LocalDate.now()
        synchronized(lock) {
            ensureLoadedLocked(context)
            val existing = baselines[periodStart] ?: return
            if (existing.isFrozen) return
            val shouldFreezeNow = existing.periodEnd.isBefore(today.minusDays(DAILY_DETAIL_RETENTION_DAYS))
            val sameStats = existing.lastEffectiveMinutes == effectiveMinutes &&
                existing.lastDiffMinutes == diffMinutes &&
                existing.lastCreditedSickDays == creditedSickDays &&
                existing.lastCreditedSickMinutes == creditedSickMinutes
            if (!sameStats || shouldFreezeNow) {
                baselines[periodStart] = existing.copy(
                    plannedDays = if (shouldFreezeNow) emptyMap() else existing.plannedDays,
                    isFrozen = shouldFreezeNow,
                    frozenPlannedMinutes = if (shouldFreezeNow) plannedMinutes else existing.frozenPlannedMinutes,
                    lastEffectiveMinutes = effectiveMinutes,
                    lastDiffMinutes = diffMinutes,
                    lastCreditedSickDays = creditedSickDays,
                    lastCreditedSickMinutes = creditedSickMinutes
                )
                if (shouldFreezeNow) version++
                schedulePersistLocked(context)
            }
        }
    }

    fun computePeriodBalance(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        combinedDayMap: Map<LocalDate, CalendarDisplayDay>,
        availableMonths: Set<String>,
        requireBalanceEnabled: Boolean = true
    ): PeriodBalanceResult? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        if (requireBalanceEnabled && !isEnabled(context)) return null
        val baseline = getBaseline(context, periodStart) ?: return null
        if (!baseline.isComplete()) return null
        if (baseline.plannedDays.isEmpty() && !baseline.isFrozen) return null

        // 1. Jäädytetty loppusaldo toimii ilman kuukausivälimuistia
        if (baseline.isFrozen) {
            return buildFrozenSummaryResult(periodStart, periodEnd, baseline)
        }

        val reqMonths = baseline.requiredMonths()
        if (!reqMonths.all { it in availableMonths }) {
            // Jos cacheDir on tyhjentynyt mutta meillä on viimeksi laskettu loppusaldo päättyneelle jaksolle, näytetään se
            return buildFrozenSummaryResult(periodStart, periodEnd, baseline)
        }

        val today = LocalDate.now()
        val now = LocalDateTime.now()
        val result = evaluatePeriodBalancePure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            baseline = baseline,
            combinedDayMap = combinedDayMap,
            today = today,
            now = now
        )
        if (periodEnd.isBefore(today)) {
            updateCachedOutcomeIfChanged(
                context = context,
                periodStart = periodStart,
                plannedMinutes = result.plannedMinutes,
                effectiveMinutes = result.effectiveMinutes,
                diffMinutes = result.diffMinutes,
                creditedSickDays = result.creditedSickDays,
                creditedSickMinutes = result.creditedSickMinutes
            )
        }
        return result
    }

    internal fun evaluatePeriodBalancePure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        baseline: PeriodBaseline,
        combinedDayMap: Map<LocalDate, CalendarDisplayDay>,
        today: LocalDate = LocalDate.now(),
        now: LocalDateTime = LocalDateTime.now()
    ): PeriodBalanceResult {
        var totalPlanned = 0
        var totalEffective = 0
        var creditedSickDays = 0
        var creditedSickMinutes = 0
        val dayDetails = LinkedHashMap<LocalDate, DayBalanceInfo>()

        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val plannedEntry = baseline.plannedDays[d]
            val plannedMin = plannedEntry?.minutes ?: 0
            val currentDay = combinedDayMap[d]
            val shifts = currentDay?.shifts.orEmpty()
            val actualMin = shifts.sumOf { shiftDurationMinutes(d, it) }
            val hasSick = currentDay?.absences?.any { it.kind == "sick" } == true
            val hasOtherAbsence = currentDay?.absences?.any { it.kind != "sick" } == true

            val effectiveMin: Int
            var isCreditedSick = false
            var isCreditedOther = false

            if (hasSick && plannedMin > 0) {
                effectiveMin = maxOf(actualMin, plannedMin)
                if (actualMin < plannedMin) {
                    isCreditedSick = true
                    creditedSickDays++
                    creditedSickMinutes += (plannedMin - actualMin)
                }
            } else if (hasOtherAbsence && plannedMin > 0 && actualMin < plannedMin) {
                effectiveMin = plannedMin
                isCreditedOther = true
            } else if (d == today && plannedMin > 0 && actualMin in 1 until plannedMin) {
                val plannedEnd = parsePlannedEndDateTime(d, plannedEntry)
                effectiveMin = if (plannedEnd == null || now.isBefore(plannedEnd)) plannedMin else actualMin
            } else {
                effectiveMin = actualMin
            }

            val diff = effectiveMin - plannedMin
            totalPlanned += plannedMin
            totalEffective += effectiveMin

            val firstActual = shifts.minByOrNull { it.startMinutes }
            val lastActual = shifts.maxByOrNull { s ->
                if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
            }
            val actualStartText = firstActual?.startText.orEmpty()
            val actualEndText = lastActual?.endText.orEmpty()
            val hasAnyAbsence = hasSick || hasOtherAbsence
            val changeKind = when {
                isCreditedSick || isCreditedOther -> DayShiftChangeKind.NONE
                plannedMin > 0 && actualMin == 0 && !hasAnyAbsence -> DayShiftChangeKind.REMOVED
                plannedMin == 0 && actualMin > 0 -> DayShiftChangeKind.ADDED
                plannedMin > 0 && actualMin > 0 && plannedEntry != null &&
                    isSignificantShiftChange(plannedEntry, shifts, actualMin) -> DayShiftChangeKind.CHANGED
                else -> DayShiftChangeKind.NONE
            }

            if (plannedMin > 0 || actualMin > 0 || isCreditedSick || isCreditedOther) {
                dayDetails[d] = DayBalanceInfo(
                    date = d,
                    plannedMinutes = plannedMin,
                    plannedStartText = plannedEntry?.startText.orEmpty(),
                    plannedEndText = plannedEntry?.endText.orEmpty(),
                    actualMinutes = actualMin,
                    effectiveMinutes = effectiveMin,
                    diffMinutes = diff,
                    isCreditedSick = isCreditedSick,
                    isCreditedOtherAbsence = isCreditedOther,
                    changeKind = changeKind,
                    actualStartText = actualStartText,
                    actualEndText = actualEndText
                )
            }
            d = d.plusDays(1)
        }

        pairPossibleMovedShifts(dayDetails)

        val totalDiff = totalEffective - totalPlanned
        return PeriodBalanceResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            plannedMinutes = totalPlanned,
            effectiveMinutes = totalEffective,
            diffMinutes = totalDiff,
            creditedSickDays = creditedSickDays,
            creditedSickMinutes = creditedSickMinutes,
            dayDetails = dayDetails,
            isFrozenSummary = false,
            capturedMidPeriodDate = baseline.capturedDate?.takeIf { it.isAfter(periodStart) }
        )
    }

    /**
     * Laskee parhaillaan meneillään olevan 3 viikon jakson saldon välimuistista (kutsu IO-säikeessä).
     */
    fun computeCurrentPeriodBalance(context: Context): PeriodBalanceResult? {
        if (!isEnabled(context) || DemoModeHelper.isDemoEnabled(context)) return null
        val today = LocalDate.now()
        val (pStart, pEnd) = getPeriodBoundsForDate(context, today)
        val baseline = getBaseline(context, pStart) ?: return null
        if (!baseline.isComplete()) return null

        val yms = linkedSetOf(YearMonth.from(pStart), YearMonth.from(pEnd))
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        val availableMonths = LinkedHashSet<String>()

        for (ym in yms) {
            val cached = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue)
            if (cached != null) {
                availableMonths.add(ym.toString())
                combined.putAll(cached.days)
            }
        }
        return computePeriodBalance(context, pStart, pEnd, combined, availableMonths)
    }

    private fun parseTimeMinutes(raw: String): Int? {
        val clean = raw.trim().replace('.', ':')
        if (clean.isEmpty()) return null
        return try {
            val t = LocalTime.parse(clean, FMT_TIME_H_MM)
            t.hour * 60 + t.minute
        } catch (_: Exception) {
            null
        }
    }

    private fun circularMinuteDiff(a: Int, b: Int): Int {
        val raw = abs(a - b)
        return minOf(raw, 24 * 60 - raw)
    }

    private fun isSignificantShiftChange(
        plannedEntry: PlannedDayBaseline,
        shifts: List<CalendarDisplayShift>,
        actualMin: Int
    ): Boolean {
        if (shifts.isEmpty()) return false
        if (abs(actualMin - plannedEntry.minutes) >= 30) return true
        val pStart = parseTimeMinutes(plannedEntry.startText) ?: return false
        val pEnd = parseTimeMinutes(plannedEntry.endText) ?: return false
        val firstActual = shifts.minByOrNull { it.startMinutes } ?: shifts.first()
        val lastActual = shifts.maxByOrNull { s ->
            if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
        } ?: shifts.last()
        val aStart = firstActual.startMinutes
        val aEnd = lastActual.endMinutes
        val pCat = ShiftDomainUtils.classifyShift(pStart, pEnd)
        val aCat = ShiftDomainUtils.classifyShift(aStart, aEnd)
        if (pCat != aCat) return true
        return circularMinuteDiff(pStart, aStart) >= 30 || circularMinuteDiff(pEnd, aEnd) >= 30
    }

    private fun pairPossibleMovedShifts(dayDetails: MutableMap<LocalDate, DayBalanceInfo>) {
        val removed = dayDetails.values.filter { it.changeKind == DayShiftChangeKind.REMOVED }
        val added = dayDetails.values.filter { it.changeKind == DayShiftChangeKind.ADDED }
        if (removed.isEmpty() || added.isEmpty()) return

        data class MoveCandidate(
            val removedDate: LocalDate,
            val addedDate: LocalDate,
            val priority: Int,
            val dayDistance: Int
        )

        val candidates = mutableListOf<MoveCandidate>()
        for (r in removed) {
            for (a in added) {
                val dist = abs(ChronoUnit.DAYS.between(r.date, a.date)).toInt()
                val exactTimes = r.plannedStartText.isNotEmpty() &&
                    r.plannedStartText == a.actualStartText &&
                    r.plannedEndText == a.actualEndText
                val sameDuration = abs(r.plannedMinutes - a.actualMinutes) <= 15
                val priority = when {
                    exactTimes -> 0
                    sameDuration && dist <= 7 -> 1
                    removed.size == 1 && added.size == 1 -> 2
                    else -> continue
                }
                candidates.add(MoveCandidate(r.date, a.date, priority, dist))
            }
        }
        if (candidates.isEmpty()) return

        candidates.sortWith(compareBy<MoveCandidate> { it.priority }.thenBy { it.dayDistance })
        val usedRemoved = HashSet<LocalDate>()
        val usedAdded = HashSet<LocalDate>()
        for (cand in candidates) {
            if (cand.removedDate in usedRemoved || cand.addedDate in usedAdded) continue
            val rInfo = dayDetails[cand.removedDate] ?: continue
            val aInfo = dayDetails[cand.addedDate] ?: continue
            dayDetails[cand.removedDate] = rInfo.copy(relatedMoveDate = cand.addedDate)
            dayDetails[cand.addedDate] = aInfo.copy(relatedMoveDate = cand.removedDate)
            usedRemoved.add(cand.removedDate)
            usedAdded.add(cand.addedDate)
        }
    }

    private fun parsePlannedEndDateTime(date: LocalDate, entry: PlannedDayBaseline?): LocalDateTime? {
        if (entry == null || entry.endText.isBlank()) return null
        return try {
            val sTime = if (entry.startText.isNotBlank()) LocalTime.parse(entry.startText.trim(), FMT_TIME_H_MM) else null
            val eTime = LocalTime.parse(entry.endText.trim(), FMT_TIME_H_MM)
            val endDate = if (sTime != null && eTime.isBefore(sTime)) date.plusDays(1) else date
            LocalDateTime.of(endDate, eTime)
        } catch (_: Exception) {
            null
        }
    }

    fun formatSignedHours(context: Context, diffMinutes: Int): String {
        val en = DemoModeHelper.isEnglish(context)
        val absMin = abs(diffMinutes)
        if (absMin in 1 until 60 && absMin % 6 != 0) {
            val sign = if (diffMinutes > 0) "+" else "−"
            return DemoModeHelper.str(context, R.string.dur_signed_m, sign, absMin)
        }
        return ShiftDomainUtils.formatSignedHoursDecimal(diffMinutes, en)
    }

    fun formatSignedExact(context: Context, diffMinutes: Int): String {
        if (diffMinutes == 0) return DemoModeHelper.str(context, R.string.dur_signed_zero)
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        val h = absMin / 60
        val m = absMin % 60
        return when {
            h > 0 && m > 0 -> DemoModeHelper.str(context, R.string.dur_signed_hm, sign, h, m)
            h > 0 -> DemoModeHelper.str(context, R.string.dur_signed_h, sign, h)
            else -> DemoModeHelper.str(context, R.string.dur_signed_m, sign, m)
        }
    }

}
