package fi.numeron.vuorovahti

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.YearMonth
import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.widget.ProgressBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.text.InputType
import android.widget.EditText
import org.json.JSONObject
import java.util.Locale
import android.view.animation.DecelerateInterpolator

/**
 * Vuosi- ja työmatkakooste (PDF).
 * Kerää valitun vuoden välimuistissa olevat työpäivät, vuorojakauman (aamu/ilta/yö),
 * yksikkökohtaisen erittelyn (matkakuluvähennyksiä ja kilometrikorvauksia varten),
 * sairauspoissaolot sekä omat muistiinpanot.
 */
object YearlyReportHelper {

    data class UnitStats(
        val unitName: String,
        val workedDays: Int,
        val shiftCount: Int,
        val totalMinutes: Int,
        val commuteDays: Int = workedDays
    )

    data class ShiftLogRow(
        val date: LocalDate,
        val startText: String,
        val endText: String,
        val durationMinutes: Int,
        val shiftType: String,
        val unitName: String,
        val note: String
    )

    data class YearlyReportData(
        val year: Int,
        val coveredMonths: Int,
        val workedDays: Int,
        val totalShifts: Int,
        val totalMinutes: Int,
        val morningCount: Int,
        val eveningCount: Int,
        val nightCount: Int,
        val sickDays: Int,
        val otherAbsenceDays: Int,
        val noteCount: Int,
        val units: List<UnitStats>,
        val rows: List<ShiftLogRow>,
        val missingMonths: List<Int> = emptyList(),
        val funStats: YearlyFunStatsHelper.YearlyFunStats? = null,
        val extras: YearlyReportExtrasHelper.YearlyExtrasData? = null,
        val holidayMedals: List<HolidayMedalHelper.HolidayMedal> = emptyList(),
        val insights: YearlyInsightsHelper.YearlyInsightsData? = null,
        val hourlyMinutes: IntArray? = null
    )

    private fun shiftKindLabel(context: Context, kind: ShiftDomainUtils.ShiftCategory): String {
        return when (kind) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> DemoModeHelper.str(context, R.string.yearly_type_night)
            ShiftDomainUtils.ShiftCategory.EVENING -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            ShiftDomainUtils.ShiftCategory.MORNING -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }

    fun computeReport(
        context: Context,
        year: Int,
        includeComparison: Boolean = true,
        includeHourlyClock: Boolean = false
    ): YearlyReportData {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoShifts by lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackShifts by lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val yearNotes = DayNotesManager.getNotesForYear(context, year)
        val homeUnitFallback = DemoModeHelper.resolveHomeUnitName(context).ifBlank {
            DemoModeHelper.str(context, R.string.yearly_unknown_unit)
        }
        val unitMergeMap = getUnitMergeMap(context)

        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var coveredMonths = 0
        val nowYm = YearMonth.now()
        val maxFetchableMonth = when {
            year < nowYm.year -> 12
            year == nowYm.year -> nowYm.monthValue
            else -> 0
        }
        val missingMonths = ArrayList<Int>()

        val demoLazy = lazy { demoShifts }
        val fallbackLazy = lazy { fallbackShifts }
        for (month in 1..12) {
            val loadRes = YearDataLoader.loadMonthDetailed(context, year, month, isDemo, demoLazy, fallbackLazy)
            val md = loadRes.data
            if (!isDemo && month <= maxFetchableMonth && !loadRes.hasPrimarySource) {
                missingMonths.add(month)
            }
            if (md != null && md.days.isNotEmpty()) {
                coveredMonths++
                for ((d, day) in md.days) {
                    if (d.year == year) {
                        allDays[d] = day
                    }
                }
            }
        }

        // Ratkaistaan paras varayksikkö vuoroille, joiden toimipiste puuttuu (esim. offline-tilassa
        // ennen /Calendar/List-rikastusta): yhdistetään vuoden todelliseen kotiyksikköön.
        val realUnitFreq = LinkedHashMap<String, Int>()
        var realUnitTotal = 0
        for (day in allDays.values) {
            for (sh in day.shifts) {
                val locTrim = sh.location.trim()
                if (locTrim.isEmpty()) continue
                val mergedU = resolveMergedUnit(locTrim, unitMergeMap)
                val wasMerged = !mergedU.equals(locTrim, ignoreCase = true)
                if (mergedU.isNotEmpty() && (wasMerged || !ShiftDomainUtils.isGenericShiftPlaceholder(mergedU))) {
                    realUnitFreq[mergedU] = (realUnitFreq[mergedU] ?: 0) + 1
                    realUnitTotal++
                }
            }
        }
        val homeUnitPref = DemoModeHelper.resolveHomeUnitName(context).trim()
        val resolvedFallbackUnit = when {
            homeUnitPref.isNotEmpty() -> {
                realUnitFreq.entries
                    .filter { (u, _) -> !ShiftDomainUtils.isOtherLocation(homeUnitPref, unitMergeMap, u) }
                    .maxByOrNull { it.value }
                    ?.key
                    ?: homeUnitFallback
            }
            realUnitTotal > 0 -> {
                val top = realUnitFreq.maxByOrNull { it.value }
                if (top != null && top.value * 100 >= realUnitTotal * 70) top.key else homeUnitFallback
            }
            else -> homeUnitFallback
        }

        val workedDates = LinkedHashSet<LocalDate>()
        val sickDates = LinkedHashSet<LocalDate>()
        val otherAbsDates = LinkedHashSet<LocalDate>()

        val unitDates = LinkedHashMap<String, MutableSet<LocalDate>>()
        val unitShiftCounts = LinkedHashMap<String, Int>()
        val unitMinutes = LinkedHashMap<String, Int>()
        val dayUnitMinutes = LinkedHashMap<LocalDate, LinkedHashMap<String, Int>>()
        val rows = ArrayList<ShiftLogRow>()

        var totalShifts = 0
        var totalMinutes = 0
        var morningCount = 0
        var eveningCount = 0
        var nightCount = 0

        for (date in allDays.keys.sorted()) {
            val day = allDays[date] ?: continue
            val note = yearNotes[date].orEmpty()

            if (day.shifts.isNotEmpty()) {
                workedDates.add(date)
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                    val primary = bundled.primary
                    val kind = ShiftDomainUtils.classifyShift(primary)
                    when (kind) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                    totalShifts++

                    var bundledMins = 0
                    val bundledUnits = LinkedHashSet<String>()
                    for (part in bundled.parts) {
                        val partMins = ShiftDomainUtils.shiftDurationMinutes(date, part)
                        bundledMins += partMins
                        totalMinutes += partMins

                        val rawPartLoc = part.location.trim()
                        val mergedPartLoc = if (rawPartLoc.isNotEmpty()) resolveMergedUnit(rawPartLoc, unitMergeMap) else ""
                        val wasPartMerged = rawPartLoc.isNotEmpty() && !mergedPartLoc.equals(rawPartLoc, ignoreCase = true)
                        val cleanPartLoc = mergedPartLoc.takeUnless {
                            it.isEmpty() || (!wasPartMerged && ShiftDomainUtils.isGenericShiftPlaceholder(it))
                        }
                        val unitRaw = cleanPartLoc ?: resolveMergedUnit(resolvedFallbackUnit, unitMergeMap)
                        unitDates.getOrPut(unitRaw) { LinkedHashSet() }.add(date)
                        unitMinutes[unitRaw] = (unitMinutes[unitRaw] ?: 0) + partMins
                        val dMap = dayUnitMinutes.getOrPut(date) { LinkedHashMap() }
                        dMap[unitRaw] = (dMap[unitRaw] ?: 0) + partMins
                        bundledUnits.add(unitRaw)
                    }
                    for (uRaw in bundledUnits) {
                        unitShiftCounts[uRaw] = (unitShiftCounts[uRaw] ?: 0) + 1
                    }

                    rows.add(
                        ShiftLogRow(
                            date = date,
                            startText = primary.startText,
                            endText = primary.endText,
                            durationMinutes = bundledMins,
                            shiftType = shiftKindLabel(context, kind),
                            unitName = bundledUnits.joinToString(" • "),
                            note = note
                        )
                    )
                }
            }

            for (abs in day.absences) {
                val lower = abs.title.lowercase()
                val isSick = abs.kind == "sick" || lower.contains("sair") || lower.contains("sick")
                if (isSick) {
                    sickDates.add(date)
                } else {
                    otherAbsDates.add(date)
                }
            }
        }

        val commuteKmMapForDays = getUnitCommuteKmMap(context)
        val unitCommuteDays = LinkedHashMap<String, Int>()
        for ((_, perUnitMins) in dayUnitMinutes) {
            if (perUnitMins.isEmpty()) continue
            val chosenUnit = if (perUnitMins.size == 1) {
                perUnitMins.keys.first()
            } else {
                val withKm = perUnitMins.entries.filter { (u, _) -> (commuteKmMapForDays[u] ?: 0.0) > 0.0 }
                val pool = if (withKm.isNotEmpty()) withKm else perUnitMins.entries.toList()
                pool.maxWithOrNull(
                    compareBy<Map.Entry<String, Int>> { it.value }
                        .thenBy { commuteKmMapForDays[it.key] ?: 0.0 }
                )?.key ?: perUnitMins.keys.first()
            }
            unitCommuteDays[chosenUnit] = (unitCommuteDays[chosenUnit] ?: 0) + 1
        }

        val units = unitDates.keys.map { u ->
            UnitStats(
                unitName = u,
                workedDays = unitDates[u]?.size ?: 0,
                shiftCount = unitShiftCounts[u] ?: 0,
                totalMinutes = unitMinutes[u] ?: 0,
                commuteDays = unitCommuteDays[u] ?: 0
            )
        }.sortedWith(compareByDescending<UnitStats> { it.workedDays }.thenByDescending { it.totalMinutes })

        val prevReport = if (includeComparison && workedDates.isNotEmpty()) {
            computeReport(context, year - 1, includeComparison = false)
        } else {
            null
        }
        val primaryUnitShifts = units.firstOrNull()?.shiftCount ?: 0
        val otherUnitShiftsCount = (totalShifts - primaryUnitShifts).coerceAtLeast(0)
        val totalCommuteKmForProfile = units.sumOf { u ->
            val oneWay = commuteKmMapForDays[u.unitName] ?: 0.0
            if (oneWay > 0.0 && u.commuteDays > 0) oneWay * 2.0 * u.commuteDays else 0.0
        }
        val prevProfileKind = prevReport?.funStats
            ?.takeIf { it.profileState == YearlyFunStatsHelper.ProfileReadiness.READY }
            ?.profileKind

        val funStats = YearlyFunStatsHelper.compute(
            context = context,
            year = year,
            allDays = allDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            unitsCount = units.size,
            otherUnitShiftsCount = otherUnitShiftsCount,
            totalCommuteKm = totalCommuteKmForProfile,
            prevProfileKind = prevProfileKind
        )
        val extras = YearlyReportExtrasHelper.computeExtras(
            context = context,
            year = year,
            allDays = allDays,
            workedDays = workedDates.size,
            totalMinutes = totalMinutes,
            sickDays = sickDates.size,
            coveredMonths = coveredMonths,
            units = units,
            prevReport = prevReport,
            includeVacationEstimate = includeComparison
        )

        val holidayMedals = if (includeComparison && workedDates.isNotEmpty()) {
            HolidayMedalHelper.computeYearMedals(
                context = context,
                year = year,
                coveredMonths = coveredMonths,
                nightCount = nightCount,
                sickDays = sickDates.size,
                unitsCount = units.size,
                longestWorkStreakDays = funStats?.longestWorkStreakDays ?: 0,
                longestSingleOffStreakDays = if ((funStats?.longestSingleOffStreakSingleOffs ?: 0) > 0) (funStats?.longestSingleOffStreakWorkDays ?: 0) else 0,
                compensationCount = extras.allowances.compensationCount,
                commuteTotalKm = extras.commuteTotalKm
            )
        } else {
            emptyList()
        }

        val insights = if (includeComparison) {
            YearlyInsightsHelper.computeYearlyInsights(
                context = context,
                year = year,
                allDays = allDays,
                coveredMonths = coveredMonths
            )
        } else {
            null
        }
        val hourlyMinutes = when {
            insights != null -> insights.hourlyMinutes
            includeHourlyClock -> YearlyInsightsHelper.computeHourlyMinutes(allDays, year)
            else -> null
        }

        return YearlyReportData(
            year = year,
            coveredMonths = coveredMonths,
            workedDays = workedDates.size,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            sickDays = sickDates.size,
            otherAbsenceDays = otherAbsDates.size,
            noteCount = yearNotes.size,
            units = units,
            rows = rows,
            missingMonths = missingMonths,
            funStats = funStats,
            extras = extras,
            holidayMedals = holidayMedals,
            insights = insights,
            hourlyMinutes = hourlyMinutes
        )
    }

    private const val PREF_UNIT_MERGE_MAP = PrefKeys.UNIT_MERGE_MAP_JSON
    private const val PREF_UNIT_COMMUTE_KM = PrefKeys.UNIT_COMMUTE_KM_JSON
    internal data class CommuteTaxYearRule(
        val ratePerKmEur: Double,
        val deductibleEur: Double,
        val maxDeductionEur: Double,
        val isRatePreliminary: Boolean = false
    )

    // Verohallinnon vuosikohtaiset oman auton matkakuluvähennyksen arvot (TVL 93 § + matkakuluvähennyspäätös).
    // Lisää uusi vuosi taulukkoon heti, kun Verohallinto vahvistaa vuoden arvot.
    private val COMMUTE_TAX_RULES_BY_YEAR: Map<Int, CommuteTaxYearRule> = mapOf(
        2020 to CommuteTaxYearRule(ratePerKmEur = 0.25, deductibleEur = 750.0, maxDeductionEur = 7000.0),
        2021 to CommuteTaxYearRule(ratePerKmEur = 0.25, deductibleEur = 750.0, maxDeductionEur = 7000.0),
        2022 to CommuteTaxYearRule(ratePerKmEur = 0.30, deductibleEur = 750.0, maxDeductionEur = 8400.0),
        2023 to CommuteTaxYearRule(ratePerKmEur = 0.30, deductibleEur = 750.0, maxDeductionEur = 8400.0),
        2024 to CommuteTaxYearRule(ratePerKmEur = 0.27, deductibleEur = 900.0, maxDeductionEur = 7000.0),
        2025 to CommuteTaxYearRule(ratePerKmEur = 0.27, deductibleEur = 900.0, maxDeductionEur = 7000.0),
        2026 to CommuteTaxYearRule(ratePerKmEur = 0.28, deductibleEur = 800.0, maxDeductionEur = 7000.0),
        // 2027: omavastuu (900 €) ja enimmäismäärä (7 800 €) vahvistettu; oman auton km-hinta vahvistetaan loka-marraskuussa 2027.
        2027 to CommuteTaxYearRule(ratePerKmEur = 0.28, deductibleEur = 900.0, maxDeductionEur = 7800.0, isRatePreliminary = true)
    )

    internal fun resolveCommuteTaxRule(year: Int): CommuteTaxYearRule {
        COMMUTE_TAX_RULES_BY_YEAR[year]?.let { return it }
        val minYear = COMMUTE_TAX_RULES_BY_YEAR.keys.min()
        if (year < minYear) return COMMUTE_TAX_RULES_BY_YEAR.getValue(minYear)
        val maxYear = COMMUTE_TAX_RULES_BY_YEAR.keys.max()
        return COMMUTE_TAX_RULES_BY_YEAR.getValue(maxYear).copy(isRatePreliminary = true)
    }

    internal data class CommuteTaxEstimate(
        val year: Int,
        val ratePerKmEur: Double,
        val deductibleEur: Double,
        val maxDeductionEur: Double,
        val grossEur: Double,
        val deductibleAmountEur: Double,
        val remainingToDeductibleEur: Double,
        val isRatePreliminary: Boolean = false
    )

    internal fun computeCommuteTaxEstimate(
        totalKm: Double,
        year: Int = LocalDate.now().year
    ): CommuteTaxEstimate {
        val rule = resolveCommuteTaxRule(year)
        val safeKm = totalKm.coerceAtLeast(0.0)
        val gross = safeKm * rule.ratePerKmEur
        val net = (gross - rule.deductibleEur)
            .coerceAtLeast(0.0)
            .coerceAtMost(rule.maxDeductionEur)
        val remaining = (rule.deductibleEur - gross).coerceAtLeast(0.0)
        return CommuteTaxEstimate(
            year = year,
            ratePerKmEur = rule.ratePerKmEur,
            deductibleEur = rule.deductibleEur,
            maxDeductionEur = rule.maxDeductionEur,
            grossEur = gross,
            deductibleAmountEur = net,
            remainingToDeductibleEur = remaining,
            isRatePreliminary = rule.isRatePreliminary
        )
    }

    internal fun formatCommuteTaxRate(est: CommuteTaxEstimate, en: Boolean): String {
        val rate = "${ShiftDomainUtils.formatDecimal(est.ratePerKmEur, en, decimals = 2)} €/km"
        return if (est.isRatePreliminary) {
            if (en) "$rate (est.)" else "$rate (arvio)"
        } else {
            rate
        }
    }

    internal fun formatCommuteTaxRate(context: Context, est: CommuteTaxEstimate): String {
        val en = DemoModeHelper.isEnglish(context)
        val rate = "${ShiftDomainUtils.formatDecimal(est.ratePerKmEur, en, decimals = 2)} €/km"
        return if (est.isRatePreliminary) {
            DemoModeHelper.str(context, R.string.commute_tax_rate_est, rate)
        } else {
            rate
        }
    }

    internal fun formatCommuteTaxStatusLine(context: Context, est: CommuteTaxEstimate): String {
        val en = DemoModeHelper.isEnglish(context)
        val dedStr = ShiftDomainUtils.formatDecimal(est.deductibleEur, en, decimals = 0)
        return if (est.deductibleAmountEur > 0.0) {
            val netStr = ShiftAllowanceHelper.formatEuros(est.deductibleAmountEur, en)
            DemoModeHelper.str(context, R.string.commute_tax_deductible_line, netStr, dedStr)
        } else {
            val remStr = ShiftAllowanceHelper.formatEuros(est.remainingToDeductibleEur, en)
            DemoModeHelper.str(context, R.string.commute_tax_below_threshold_line, dedStr, remStr)
        }
    }

    internal fun formatCommuteTaxRate(en: Boolean, year: Int = LocalDate.now().year): String =
        formatCommuteTaxRate(computeCommuteTaxEstimate(0.0, year), en)

    private fun mergePrefKey(context: Context): String =
        ShiftDomainUtils.demoScopedPrefKey(context, PREF_UNIT_MERGE_MAP)

    private fun commutePrefKey(context: Context): String =
        ShiftDomainUtils.demoScopedPrefKey(context, PREF_UNIT_COMMUTE_KM)

    fun getUnitMergeMap(context: Context): Map<String, String> =
        ShiftDomainUtils.getUnitMergeMap(context)

    fun resolveMergedUnit(rawUnit: String, mergeMap: Map<String, String>): String =
        ShiftDomainUtils.resolveMergedUnitName(rawUnit, mergeMap)

    private fun saveUnitMergeMap(context: Context, map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) {
            if (k.isNotBlank() && v.isNotBlank() && k != v) {
                obj.put(k.trim(), v.trim())
            }
        }
        val editor = context.numeronPrefs().edit()
        if (obj.length() == 0) {
            editor.remove(mergePrefKey(context))
        } else {
            editor.putString(mergePrefKey(context), obj.toString())
        }
        editor.apply()
        ShiftDomainUtils.invalidateUnitMergeCache()
        HolidayMedalHelper.invalidateCache()
    }

    fun setUnitMergeTarget(context: Context, sourceUnit: String, targetUnit: String) {
        val src = sourceUnit.trim()
        val dst = targetUnit.trim()
        if (src.isEmpty() || dst.isEmpty() || src == dst) return
        val map = LinkedHashMap(getUnitMergeMap(context))
        for ((k, v) in map.toList()) {
            if (v == src) {
                if (k == dst) map.remove(k) else map[k] = dst
            }
        }
        map[src] = dst
        saveUnitMergeMap(context, map)
    }

    fun removeUnitMergeSource(context: Context, sourceUnit: String) {
        val src = sourceUnit.trim()
        if (src.isEmpty()) return
        val map = LinkedHashMap(getUnitMergeMap(context))
        if (map.remove(src) != null) {
            saveUnitMergeMap(context, map)
        }
    }

    fun getMergedSourcesForTarget(context: Context, targetUnit: String): List<String> {
        val dst = targetUnit.trim()
        if (dst.isEmpty()) return emptyList()
        return getUnitMergeMap(context)
            .filterValues { it == dst }
            .keys
            .sorted()
    }

    fun getUnitCommuteKmMap(context: Context): Map<String, Double> {
        val raw = context.numeronPrefs().getString(commutePrefKey(context), "").orEmpty().trim()
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Double>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optDouble(k, 0.0)
                if (v > 0.0 && v.isFinite()) {
                    result[k] = v
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun setUnitCommuteKm(context: Context, unitName: String, oneWayKm: Double?) {
        val key = unitName.trim()
        if (key.isEmpty()) return
        val map = LinkedHashMap(getUnitCommuteKmMap(context))
        if (oneWayKm == null || oneWayKm <= 0.0 || !oneWayKm.isFinite()) {
            map.remove(key)
        } else {
            map[key] = oneWayKm
        }
        val obj = JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        val editor = context.numeronPrefs().edit()
        if (obj.length() == 0) {
            editor.remove(commutePrefKey(context))
        } else {
            editor.putString(commutePrefKey(context), obj.toString())
        }
        editor.apply()
        HolidayMedalHelper.invalidateCache()
    }

    internal fun formatKm(km: Double, en: Boolean): String {
        val safe = if (km.isFinite() && km >= 0.0) km else 0.0
        val sep = ShiftDomainUtils.decimalSeparator(en)
        val isWhole = kotlin.math.abs(safe - kotlin.math.round(safe)) < 0.05
        val raw = if (isWhole) {
            String.format(Locale.US, "%,.0f", safe)
        } else {
            String.format(Locale.US, "%,.1f", safe)
        }
        return raw.replace(",", " ").replace(".", sep) + " km"
    }

    private fun showUnitCommuteDialog(
        context: Context,
        unitName: String,
        currentOneWayKm: Double?,
        otherUnitNames: List<String>,
        onSaved: () -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(20), context.dp(6), context.dp(20), context.dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, context.dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = unitName
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, context.dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, context.dp(10))
            }
        )

        val editKm = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.yearly_commute_dialog_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            if (currentOneWayKm != null && currentOneWayKm > 0.0) {
                val sep = ShiftDomainUtils.decimalSeparator(en)
                val str = if (kotlin.math.abs(currentOneWayKm - kotlin.math.round(currentOneWayKm)) < 0.05) {
                    String.format(Locale.US, "%.0f", currentOneWayKm)
                } else {
                    String.format(Locale.US, "%.1f", currentOneWayKm).replace(".", sep)
                }
                setText(str)
                setSelection(str.length)
            }
        }
        root.addView(
            editKm,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(12) }
        )

        val dlg = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (currentOneWayKm != null && currentOneWayKm > 0.0) {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            val btnClear = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.day_note_delete)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, strokeHex = negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    setUnitCommuteKm(context, unitName, null)
                    dlg.dismiss()
                    onSaved()
                }
            }
            btnRow.addView(btnClear, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.day_note_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val parsed = ShiftDomainUtils.parsePositiveDecimal(editKm.text?.toString())
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_commute_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                setUnitCommuteKm(context, unitName, parsed)
                dlg.dismiss()
                onSaved()
            }
        }
        btnRow.addView(btnSave, LayoutParams(0, context.dp(42), 1f))
        root.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val mergedSources = getMergedSourcesForTarget(context, unitName)
        if (mergedSources.isNotEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_included_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, context.dp(12), 0, context.dp(6))
                }
            )
            for (src in mergedSources) {
                val chipRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(context.dp(10), context.dp(7), context.dp(10), context.dp(7))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        removeUnitMergeSource(context, src)
                        dlg.dismiss()
                        onSaved()
                    }
                }
                chipRow.addView(
                    TextView(context).apply {
                        text = src
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                chipRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_merge_unmerge_btn)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                    }
                )
                root.addView(
                    chipRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) }
                )
            }
        }

        if (otherUnitNames.isNotEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_into_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, context.dp(12), 0, context.dp(2))
                }
            )
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_into_sub)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, 0, 0, context.dp(6))
                }
            )
            for (target in otherUnitNames) {
                val targetBtn = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_target_row, target)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        setUnitMergeTarget(context, unitName, target)
                        dlg.dismiss()
                        onSaved()
                    }
                }
                root.addView(
                    targetBtn,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) }
                )
            }
        }
        dlg.show()
    }

    internal class DonutChartView(
        context: Context,
        private val slices: List<Pair<Int, Float>>,
        private val centerMain: String,
        private val centerSub: String,
        private val mainTextColor: Int,
        private val subTextColor: Int
    ) : View(context) {
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
        }
        private val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mainTextColor
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subTextColor
            textAlign = Paint.Align.CENTER
        }
        private val oval = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val total = slices.sumOf { it.second.toDouble() }.toFloat()
            if (total <= 0f) return
            val size = minOf(width, height).toFloat()
            if (size <= 0f) return
            val stroke = size * 0.21f
            arcPaint.strokeWidth = stroke
            val pad = stroke / 2f + 2f
            val left = (width - size) / 2f + pad
            val top = (height - size) / 2f + pad
            oval.set(left, top, left + size - 2f * pad, top + size - 2f * pad)

            val nonZeroCount = slices.count { it.second > 0f }
            val gapDeg = if (nonZeroCount > 1) 2.2f else 0f
            var startAngle = -90f
            for ((color, value) in slices) {
                if (value <= 0f) continue
                val rawSweep = (value / total) * 360f
                val sweep = (rawSweep - gapDeg).coerceAtLeast(1.5f)
                arcPaint.color = color
                canvas.drawArc(oval, startAngle + gapDeg / 2f, sweep, false, arcPaint)
                startAngle += rawSweep
            }

            val cx = width / 2f
            val cy = height / 2f
            mainPaint.textSize = size * 0.22f
            subPaint.textSize = size * 0.115f
            canvas.drawText(centerMain, cx, cy + mainPaint.textSize * 0.15f, mainPaint)
            if (centerSub.isNotEmpty()) {
                canvas.drawText(centerSub, cx, cy + mainPaint.textSize * 0.15f + subPaint.textSize * 1.25f, subPaint)
            }
        }
    }

    internal class StackedBarView(
        context: Context,
        private val segments: List<Pair<Int, Float>>
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val clipPath = Path()
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val total = segments.sumOf { it.second.toDouble() }.toFloat()
            val w = width.toFloat()
            val h = height.toFloat()
            if (total <= 0f || w <= 0f || h <= 0f) return

            val radius = h / 2f
            clipPath.reset()
            rect.set(0f, 0f, w, h)
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)
            val nonZero = segments.count { it.second > 0f }
            val gapPx = if (nonZero > 1) context.dp(2).toFloat() else 0f
            val availW = (w - gapPx * (nonZero - 1).coerceAtLeast(0)).coerceAtLeast(1f)
            var x = 0f
            var idx = 0
            for ((color, value) in segments) {
                if (value <= 0f) continue
                val segW = if (idx == nonZero - 1) (w - x).coerceAtLeast(0f) else (value / total) * availW
                paint.color = color
                canvas.drawRect(x, 0f, x + segW, h, paint)
                x += segW + gapPx
                idx++
            }
            canvas.restoreToCount(save)
        }
    }



    fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
        val years = LinkedHashSet(YearDataLoader.resolveYearsWithData(context, maxYear))
        years.add(maxYear)
        if (!DemoModeHelper.isDemoEnabled(context)) {
            for (yOff in 1..4) {
                years.add(maxYear - yOff)
            }
        }
        return years.sorted()
    }

    fun showDialog(
        context: Context,
        initialYear: Int = LocalDate.now().year,
        initialScrollY: Int = 0,
        initialOpenHofScrollY: Int? = null
    ) {
        val appCtx = context.applicationContext
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val currentYear = LocalDate.now().year
        var selectedYear = initialYear.coerceAtMost(currentYear)
        var availableYears = listOf(selectedYear)
        var currentReport: YearlyReportData? = null
        var loadSeq = 0
        var yearFetchJob: Job? = null
        var availableYearsJob: Job? = null
        var dialogRef: Dialog? = null
        var scrollRef: ScrollView? = null
        var pendingInitialScrollY = initialScrollY.coerceAtLeast(0)
        val mainAct = MainActivity.findIn(context)
        val navigateHighlightFromReport: ((CalendarFocusHighlight) -> Unit)? = mainAct?.let { act ->
            { highlight ->
                val savedYear = selectedYear
                val savedScrollY = scrollRef?.scrollY ?: 0
                dialogRef?.dismiss()
                act.openCalendarHighlight(highlight) {
                    showDialog(context, initialYear = savedYear, initialScrollY = savedScrollY)
                }
            }
        }
        fun openHofFromReport(hofScrollY: Int = 0) {
            val hofHighlightHandler: ((CalendarFocusHighlight, Int) -> Unit)? = mainAct?.let { act ->
                { highlight, savedHofScroll ->
                    val savedYear = selectedYear
                    val savedReportScroll = scrollRef?.scrollY ?: 0
                    dialogRef?.dismiss()
                    act.openCalendarHighlight(highlight) {
                        showDialog(
                            context = context,
                            initialYear = savedYear,
                            initialScrollY = savedReportScroll,
                            initialOpenHofScrollY = savedHofScroll
                        )
                    }
                }
            }
            YearlyShowcaseHelper.showHallOfFameDialog(
                context = context,
                initialScrollY = hofScrollY,
                onOpenCalendarHighlight = hofHighlightHandler
            )
        }

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(18), context.dp(4), context.dp(18), context.dp(8))
        }

        val topTitleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topTitleRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_report_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val (hofBg, hofBd, hofFg) = UiStyleHelper.warningColors(context)
        topTitleRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.hof_chip_label)
                setTextColor(UiStyleHelper.parseColorCached(hofFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, hofBg, 99f, strokeHex = hofBd)
                setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    openHofFromReport()
                }
            }
        )
        root.addView(topTitleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val yearRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(8), 0, context.dp(10))
        }
        val yearTitleTv = TextView(context).apply {
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            UiStyleHelper.applyTabularNums(this)
        }
        val contentHost = LinearLayout(context).apply { orientation = VERTICAL }

        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, context.dp(10), 0, context.dp(4))
        }
        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.positiveButtonBg(context, 12f)
            isEnabled = false
            alpha = 0.55f
        }
        val btnShareCard = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_share_card_btn)
            isAllCaps = false
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            isEnabled = false
            alpha = 0.55f
        }

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.68f)
            .toInt()
            .coerceAtLeast(context.dp(300))
        val scroll = UiStyleHelper.createMaxHeightScrollView(context, maxScrollH, contentHost).apply {
            clipChildren = true
            clipToPadding = true
        }
        scrollRef = scroll

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = context.dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }
        )
        dialogRef = dialog

        val reportCache = HashMap<Int, YearlyReportData>()
        var lockedScrollMinH = 0
        val animationsEnabled = UiStyleHelper.areAnimationsEnabled(context)
        val initialUnitMergeVer = ShiftDomainUtils.unitMergeVersion

        dialog.setOnDismissListener {
            yearFetchJob?.cancel()
            availableYearsJob?.cancel()
            contentHost.animate().cancel()
            yearTitleTv.animate().cancel()
            if (ShiftDomainUtils.unitMergeVersion != initialUnitMergeVer) {
                mainAct?.refreshAfterUnitMergeChange()
            }
        }
        var refreshYear: (() -> Unit)? = null
        var jumpToPrevYearRef: ((Int) -> Unit)? = null
        var refreshEarlyYearPrevBtn: (() -> Unit)? = null

        fun bindReport(report: YearlyReportData) {
            currentReport = report
            btnPdf.isEnabled = true
            btnPdf.alpha = 1f
            btnShareCard.isEnabled = report.totalShifts > 0
            btnShareCard.alpha = if (report.totalShifts > 0) 1f else 0.55f
            contentHost.removeAllViews()
            refreshEarlyYearPrevBtn = null

            // 0. VUODEN PROFIILI / ALKUVUODEN MYSTEERIKORTTI YLIMMÄKSI
            var mysteryPrevYearHandled = false
            report.funStats?.let { topStats ->
                if (report.totalShifts > 0) {
                    val topProfileView = if (topStats.profileState == YearlyFunStatsHelper.ProfileReadiness.READY) {
                        val commuteKmNow = report.extras?.commuteTotalKm ?: topStats.totalCommuteKm
                        val extraText = YearlyFunStatsHelper.buildProfileExtraSummary(context, topStats, commuteKmNow)
                        YearlyFunStatsHelper.createProfileCardView(
                            context = context,
                            kind = topStats.profileKind,
                            metric1 = topStats.profileMetric1,
                            metric2 = topStats.profileMetric2,
                            animEnabled = animationsEnabled,
                            kickerOverride = DemoModeHelper.str(context, R.string.yearly_profile_kicker_year, report.year),
                            extraSummary = extraText
                        )
                    } else {
                        if (topStats.profileState == YearlyFunStatsHelper.ProfileReadiness.EARLY_YEAR) {
                            mysteryPrevYearHandled = true
                        }
                        YearlyFunStatsHelper.createMysteryProfileCardView(
                            context = context,
                            year = report.year,
                            state = topStats.profileState,
                            totalShifts = report.totalShifts,
                            animEnabled = animationsEnabled,
                            prevYearButtonOut = { btnPrevQuick ->
                                fun syncMysteryPrevBtn() {
                                    val prevY = availableYears.lastOrNull { it < report.year }
                                    if (prevY != null) {
                                        btnPrevQuick.text = DemoModeHelper.str(context, R.string.yearly_view_prev_year_btn, prevY)
                                        btnPrevQuick.visibility = View.VISIBLE
                                        btnPrevQuick.setOnClickListener {
                                            UiStyleHelper.performTickHaptic(it)
                                            jumpToPrevYearRef?.invoke(prevY)
                                        }
                                    } else {
                                        btnPrevQuick.visibility = View.GONE
                                    }
                                }
                                syncMysteryPrevBtn()
                                refreshEarlyYearPrevBtn = ::syncMysteryPrevBtn
                            }
                        )
                    }
                    contentHost.addView(
                        topProfileView,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
                    )
                }
            }

            val hoursStr = ShiftDomainUtils.formatHoursDecimal(report.totalMinutes, en)
            val (heroInfoBg, heroInfoBd, heroInfoFg) = UiStyleHelper.infoColors(context)
            val heroSummaryCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.heroCornerAccentBg(
                    context = context,
                    startHex = UiStyleHelper.heroStartHex(context),
                    endHex = UiStyleHelper.heroEndHex(context),
                    radiusDp = 16f,
                    accentHex = accentHex,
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
                    text = DemoModeHelper.str(context, R.string.yearly_hero_work_time_kicker)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            heroTopRow.addView(
                TextView(context).apply {
                    text = if (report.year == currentYear) {
                        DemoModeHelper.str(context, R.string.yearly_hero_months_pill_in_progress, report.coveredMonths)
                    } else {
                        DemoModeHelper.str(context, R.string.yearly_hero_months_pill, report.coveredMonths)
                    }
                    setTextColor(UiStyleHelper.parseColorCached(heroInfoFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, heroInfoBg, 99f, heroInfoBd)
                    setPadding(context.dp(9), context.dp(2), context.dp(9), context.dp(2))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            heroSummaryCard.addView(heroTopRow)

            val heroMainRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(6), 0, context.dp(10))
            }
            heroMainRow.addView(
                TextView(context).apply {
                    text = "$hoursStr h"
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
                if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many
            )
            heroMainRow.addView(
                TextView(context).apply {
                    text = "${report.totalShifts} $shiftWordHero"
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, altBg, 99f)
                    setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            heroSummaryCard.addView(heroMainRow)

            val heroStrip = LinearLayout(context).apply {
                orientation = HORIZONTAL
                background = UiStyleHelper.hairlineBg(context, altBg, 11f)
                setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
            }
            val heroHairlineCol = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
            val sickValColor = if (report.sickDays == 0) {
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
                    dividerColor = heroHairlineCol
                )
            addHeroMetric(
                report.workedDays.toString(),
                DemoModeHelper.str(context, R.string.yearly_stat_worked_days),
                primaryColor,
                true
            )
            addHeroMetric(
                report.sickDays.toString(),
                DemoModeHelper.str(context, R.string.yearly_hero_sick_days),
                sickValColor,
                true
            )
            addHeroMetric(
                report.otherAbsenceDays.toString(),
                DemoModeHelper.str(context, R.string.yearly_hero_other_off),
                secondaryColor,
                false
            )
            heroSummaryCard.addView(heroStrip)
            contentHost.addView(
                heroSummaryCard,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
            )

            val isEarlyCurrentYear = !mysteryPrevYearHandled &&
                report.year == currentYear &&
                (report.coveredMonths <= 2 || LocalDate.now().monthValue <= 2)
            if (isEarlyCurrentYear) {
                val inProgCard = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, heroInfoBg, 14f, heroInfoBd)
                    setPadding(context.dp(12), context.dp(10), context.dp(10), context.dp(10))
                }
                inProgCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_in_progress_banner, report.year)
                        setTextColor(UiStyleHelper.parseColorCached(heroInfoFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                        setLineSpacing(0f, 1.18f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                )
                val btnPrevYearQuick = TextView(context).apply {
                    setTextColor(UiStyleHelper.parseColorCached(heroInfoFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f, strokeHex = heroInfoBd)
                    setPadding(context.dp(10), context.dp(5), context.dp(10), context.dp(5))
                    maxLines = 1
                    visibility = View.GONE
                    UiStyleHelper.applyTabularNums(this)
                }
                fun syncPrevYearQuickBtn() {
                    val prevY = availableYears.lastOrNull { it < report.year }
                    if (prevY != null) {
                        btnPrevYearQuick.text = DemoModeHelper.str(context, R.string.yearly_view_prev_year_btn, prevY)
                        btnPrevYearQuick.visibility = View.VISIBLE
                        btnPrevYearQuick.setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            jumpToPrevYearRef?.invoke(prevY)
                        }
                    } else {
                        btnPrevYearQuick.visibility = View.GONE
                    }
                }
                syncPrevYearQuickBtn()
                refreshEarlyYearPrevBtn = ::syncPrevYearQuickBtn
                inProgCard.addView(btnPrevYearQuick)
                contentHost.addView(
                    inProgCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
                )
            }

            val savedBaseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (!DemoModeHelper.isDemoEnabled(context) && report.missingMonths.isNotEmpty() && savedBaseUrl.isNotBlank()) {
                val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)
                val btnFetchYear = Button(context).apply {
                    text = if (report.coveredMonths == 0) {
                        DemoModeHelper.str(context, R.string.yearly_fetch_year_btn, report.year)
                    } else {
                        DemoModeHelper.str(context, R.string.yearly_fetch_missing_btn, report.missingMonths.size)
                    }
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(infoFgHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, infoBgHex, 12f, strokeHex = infoBdHex)
                    UiStyleHelper.applyTabularNums(this)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val targetYear = report.year
                        val toFetch = report.missingMonths
                        isEnabled = false
                        alpha = 0.78f
                        text = DemoModeHelper.str(context, R.string.yearly_fetch_progress, targetYear, 0, toFetch.size)
                        yearFetchJob?.cancel()
                        yearFetchJob = AppCoroutines.launchIo {
                            val res = ShiftSyncCoordinator.fetchYearMonths(
                                context = appCtx,
                                baseUrl = savedBaseUrl,
                                year = targetYear,
                                months = toFetch,
                                onProgress = { done, total ->
                                    post {
                                        if (dialog.isShowing && selectedYear == targetYear) {
                                            text = DemoModeHelper.str(context, R.string.yearly_fetch_progress, targetYear, done, total)
                                        }
                                    }
                                }
                            )
                            withContext(Dispatchers.Main) {
                                val hostAct = context as? Activity
                                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                                if (!dialog.isShowing || selectedYear != targetYear) return@withContext
                                if (res.fetchedMonths > 0) {
                                    refreshYear?.invoke()
                                } else {
                                    isEnabled = true
                                    alpha = 1f
                                    text = if (report.coveredMonths == 0) {
                                        DemoModeHelper.str(context, R.string.yearly_fetch_year_btn, report.year)
                                    } else {
                                        DemoModeHelper.str(context, R.string.yearly_fetch_missing_btn, report.missingMonths.size)
                                    }
                                    Toast.makeText(
                                        context,
                                        DemoModeHelper.str(context, R.string.yearly_fetch_failed),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
                contentHost.addView(
                    btnFetchYear,
                    LayoutParams(LayoutParams.MATCH_PARENT, context.dp(42)).apply { bottomMargin = context.dp(10) }
                )
            }

            if (report.totalShifts > 0) {
                val prefs = context.numeronPrefs()
                val (morningColor, eveningColor, nightColor) = UiStyleHelper.shiftCategoryColors(prefs)
                val totalF = report.totalShifts.toFloat()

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
                val donut = DonutChartView(
                    context = context,
                    slices = listOf(
                        morningColor to report.morningCount.toFloat(),
                        eveningColor to report.eveningCount.toFloat(),
                        nightColor to report.nightCount.toFloat()
                    ),
                    centerMain = report.totalShifts.toString(),
                    centerSub = DemoModeHelper.str(context, if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many),
                    mainTextColor = primaryColor,
                    subTextColor = mutedColor
                )
                chartCard.addView(
                    donut,
                    LayoutParams(context.dp(92), context.dp(92)).apply { marginEnd = context.dp(14) }
                )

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
                addLegendRow(morningColor, DemoModeHelper.str(context, R.string.yearly_type_morning), report.morningCount)
                addLegendRow(eveningColor, DemoModeHelper.str(context, R.string.yearly_type_evening), report.eveningCount)
                addLegendRow(nightColor, DemoModeHelper.str(context, R.string.yearly_type_night), report.nightCount)

                chartCard.addView(legendCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                contentHost.addView(
                    chartCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
                )
            }
            YearlyReportExtrasHelper.appendComparisonAndBarChart(context, contentHost, report)
            report.insights?.let { ins ->
                YearlyInsightsHelper.appendYearlyInsightsSection(context, contentHost, report, ins)
            }


            if (report.units.isNotEmpty()) {
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_units_header)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.05f
                        setPadding(0, context.dp(2), 0, context.dp(6))
                    }
                )
                val commuteMap = getUnitCommuteKmMap(context)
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
                val unitChartPalette = UiStyleHelper.unitChartPalette(context)
                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                val unitSegments = report.units.mapIndexed { idx, u ->
                    unitChartPalette[idx % unitChartPalette.size] to u.totalMinutes.toFloat()
                }
                unitsBox.addView(
                    StackedBarView(context, unitSegments),
                    LayoutParams(LayoutParams.MATCH_PARENT, context.dp(12)).apply { bottomMargin = context.dp(9) }
                )
                for ((idx, u) in report.units.withIndex()) {
                    val uColor = unitChartPalette[idx % unitChartPalette.size]
                    val uHours = ShiftDomainUtils.formatHoursDecimal(u.totalMinutes, en)
                    val uPct = Math.round((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f)
                    val oneWayKm = commuteMap[u.unitName]
                    val mergedCount = getMergedSourcesForTarget(context, u.unitName).size
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, altBg, 8f)
                        setPadding(context.dp(6), context.dp(5), context.dp(6), context.dp(5))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            val otherUnits = report.units.map { it.unitName }.filter { it != u.unitName }
                            showUnitCommuteDialog(context, u.unitName, oneWayKm, otherUnits) {
                                refreshYear?.invoke()
                            }
                        }
                    }
                    row.addView(
                        View(context).apply {
                            background = UiStyleHelper.ovalBg(uColor)
                        },
                        LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(8) }
                    )
                    val nameCol = LinearLayout(context).apply { orientation = VERTICAL }
                    nameCol.addView(
                        TextView(context).apply {
                            text = u.unitName
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        }
                    )
                    val baseSub = if (oneWayKm != null) {
                        DemoModeHelper.str(
                            context,
                            R.string.yearly_commute_unit_sub_set,
                            formatKm(oneWayKm, en)
                        )
                    } else {
                        DemoModeHelper.str(context, R.string.yearly_commute_unit_sub_add)
                    }
                    val fullSub = if (mergedCount > 0) {
                        "$baseSub • ${DemoModeHelper.str(context, R.string.yearly_merge_badge_count, mergedCount)}"
                    } else {
                        baseSub
                    }
                    nameCol.addView(
                        TextView(context).apply {
                            text = fullSub
                            setTextColor(if (oneWayKm != null || mergedCount > 0) accentColor else mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    row.addView(nameCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(
                        TextView(context).apply {
                            text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(
                        row,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(4) }
                    )
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })

                val commuteEntries = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    if (u.commuteDays <= 0) return@mapNotNull null
                    val totalKm = u.commuteDays * 2.0 * oneWay
                    Triple(u, oneWay, totalKm)
                }
                if (commuteEntries.isNotEmpty()) {
                    val grandTotalKm = commuteEntries.sumOf { it.third }
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_commute_section_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, context.dp(2), 0, context.dp(6))
                        }
                    )
                    val commuteBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = altBg,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = false
                        )
                        setPadding(context.dp(12), context.dp(11), context.dp(12), context.dp(10))
                    }
                    for ((u, oneWay, totalKm) in commuteEntries) {
                        val cRow = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, context.dp(2), 0, context.dp(2))
                        }
                        cRow.addView(
                            TextView(context).apply {
                                text = u.unitName
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                        )
                        cRow.addView(
                            TextView(context).apply {
                                text = DemoModeHelper.str(
                                    context,
                                    R.string.yearly_commute_row_val,
                                    u.commuteDays,
                                    formatKm(oneWay, en),
                                    formatKm(totalKm, en)
                                )
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setTypeface(typeface, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        commuteBox.addView(cRow)
                    }
                    val totalRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, context.dp(6), 0, 0)
                    }
                    totalRow.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_commute_total_label)
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    totalRow.addView(
                        TextView(context).apply {
                            text = formatKm(grandTotalKm, en)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    commuteBox.addView(totalRow)

                    // OmaVero-matkakuluyhteenveto (työssäolokuukaudet, matkapäivät ja kokonaiskilometrit + kopiointi)
                    val workedMonths = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                        ?: report.coveredMonths.coerceAtLeast(1)
                    val commuteDays = commuteEntries.sumOf { it.first.commuteDays }
                    val grandKmStr = formatKm(grandTotalKm, en)
                    val taxEst = computeCommuteTaxEstimate(grandTotalKm, report.year)
                    val grossEurStr = ShiftAllowanceHelper.formatEuros(taxEst.grossEur, en)
                    val rateStr = formatCommuteTaxRate(context, taxEst)
                    val taxStatusLine = formatCommuteTaxStatusLine(context, taxEst)
                    val (taxBg, taxBd, taxFg) = UiStyleHelper.infoColors(context)
                    val taxFgCol = UiStyleHelper.parseColorCached(taxFg)
                    val taxStatusCol = if (taxEst.deductibleAmountEur > 0.0) {
                        UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
                    } else {
                        mutedColor
                    }
                    val taxBox = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.hairlineBg(context, taxBg, 9f, taxBd)
                        setPadding(context.dp(10), context.dp(7), context.dp(8), context.dp(7))
                    }
                    val taxCol = LinearLayout(context).apply { orientation = VERTICAL }
                    taxCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_header)
                            setTextColor(taxFgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                        }
                    )
                    taxCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_months_days, workedMonths, commuteDays) + " • $grandKmStr"
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            setPadding(0, context.dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    taxCol.addView(
                        TextView(context).apply {
                            text = "$rateStr → $grossEurStr"
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            setPadding(0, context.dp(3), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    taxCol.addView(
                        TextView(context).apply {
                            text = taxStatusLine
                            setTextColor(taxStatusCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, if (taxEst.deductibleAmountEur > 0.0) Typeface.BOLD else Typeface.NORMAL)
                            setPadding(0, context.dp(1), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    taxBox.addView(taxCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) })
                    taxBox.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_copy_btn)
                            setTextColor(taxFgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.cardHex(context), 99f, strokeHex = taxBd)
                            setPadding(context.dp(9), context.dp(4), context.dp(9), context.dp(4))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                val baseCopy = DemoModeHelper.str(
                                    context,
                                    R.string.yearly_tax_copy_text,
                                    report.year,
                                    workedMonths,
                                    commuteDays,
                                    grandKmStr
                                )
                                val copyTxt = "$baseCopy\n$rateStr → $grossEurStr • $taxStatusLine"
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("OmaVero", copyTxt))
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.yearly_tax_copied_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                    commuteBox.addView(
                        taxBox,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) }
                    )
                    contentHost.addView(commuteBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
                }
            } else {
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_empty_hint)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, context.dp(4), 0, context.dp(8))
                    }
                )
            }

            YearlyReportExtrasHelper.appendAllowancesSection(
                context = context,
                parent = contentHost,
                report = report,
                onEditSalary = {
                    ShiftSummaryCardsHelper.showSalaryConfigDialog(context) {
                        refreshYear?.invoke()
                    }
                }
            )

            report.funStats?.let { stats ->
                if (report.totalShifts > 0) {
                    val funCommuteMap = getUnitCommuteKmMap(context)
                    val funCommuteKm = report.units.sumOf { u ->
                        val oneWay = funCommuteMap[u.unitName] ?: 0.0
                        u.commuteDays * 2.0 * oneWay
                    }
                    val funCommuteDays = report.units.sumOf { u ->
                        val oneWay = funCommuteMap[u.unitName] ?: 0.0
                        if (oneWay > 0.0) u.commuteDays else 0
                    }
                    YearlyFunStatsHelper.appendFunStatsSection(
                        context = context,
                        parent = contentHost,
                        stats = stats,
                        totalCommuteKm = funCommuteKm,
                        holidayMedals = report.holidayMedals,
                        onOpenCalendarHighlight = navigateHighlightFromReport,
                        commuteDays = funCommuteDays,
                        unitNames = report.units.map { it.unitName }
                    )
                }
            }

        }

        fun animateYearTitle(newYearText: String, slideDirection: Int) {
            yearTitleTv.animate().cancel()
            yearTitleTv.text = newYearText
            if (slideDirection == 0 || !animationsEnabled) {
                yearTitleTv.translationX = 0f
                yearTitleTv.alpha = 1f
                return
            }
            yearTitleTv.translationX = context.dp(14).toFloat() * slideDirection
            yearTitleTv.alpha = 0f
            yearTitleTv.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        fun applyComputedReportWithTransition(
            computed: YearlyReportData,
            slideDirection: Int,
            hadVisibleReport: Boolean,
            seq: Int
        ) {
            if (!dialog.isShowing || seq != loadSeq) return
            contentHost.animate().cancel()

            fun lockScrollHeightAfterBind() {
                scroll.post {
                    if (!dialog.isShowing) return@post
                    val h = scroll.height.coerceAtMost(maxScrollH)
                    if (h > lockedScrollMinH) {
                        lockedScrollMinH = h
                        scroll.minimumHeight = lockedScrollMinH
                    }
                }
            }

            fun restorePendingScrollIfAny() {
                val restoreY = pendingInitialScrollY
                if (restoreY > 0) {
                    pendingInitialScrollY = 0
                    scroll.post {
                        if (dialog.isShowing) scroll.scrollTo(0, restoreY)
                    }
                }
            }

            if (!animationsEnabled) {
                if (slideDirection != 0) {
                    pendingInitialScrollY = 0
                    scroll.scrollTo(0, 0)
                }
                bindReport(computed)
                restorePendingScrollIfAny()
                contentHost.translationX = 0f
                contentHost.alpha = 1f
                lockScrollHeightAfterBind()
                return
            }

            if (!hadVisibleReport) {
                scroll.scrollTo(0, 0)
                bindReport(computed)
                restorePendingScrollIfAny()
                contentHost.translationX = 0f
                contentHost.alpha = 0f
                contentHost.animate()
                    .alpha(1f)
                    .setDuration(170L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                lockScrollHeightAfterBind()
                return
            }

            if (slideDirection == 0) {
                val savedScrollY = scroll.scrollY
                bindReport(computed)
                scroll.post {
                    if (dialog.isShowing) scroll.scrollTo(0, savedScrollY)
                }
                contentHost.translationX = 0f
                contentHost.alpha = 0.72f
                contentHost.animate()
                    .alpha(1f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                lockScrollHeightAfterBind()
                return
            }

            val outShift = -context.dp(24).toFloat() * slideDirection
            val inShift = context.dp(32).toFloat() * slideDirection
            contentHost.animate()
                .translationX(outShift)
                .alpha(0f)
                .setDuration(95L)
                .withEndAction {
                    if (!dialog.isShowing || seq != loadSeq) return@withEndAction
                    scroll.scrollTo(0, 0)
                    bindReport(computed)
                    contentHost.translationX = inShift
                    contentHost.alpha = 0f
                    contentHost.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(190L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    lockScrollHeightAfterBind()
                }
                .start()
        }

        fun renderYear(slideDirection: Int = 0, forceRecompute: Boolean = false) {
            yearFetchJob?.cancel()
            val targetYear = selectedYear
            val seq = ++loadSeq
            val hadVisibleReport = currentReport != null && contentHost.childCount > 0

            if (scroll.height > lockedScrollMinH) {
                lockedScrollMinH = scroll.height.coerceAtMost(maxScrollH)
                scroll.minimumHeight = lockedScrollMinH
            }

            animateYearTitle(targetYear.toString(), slideDirection)

            val cached = if (!forceRecompute) reportCache[targetYear] else null
            if (cached != null) {
                applyComputedReportWithTransition(cached, slideDirection, hadVisibleReport, seq)
                return
            }

            if (!hadVisibleReport) {
                currentReport = null
                btnPdf.isEnabled = false
                btnPdf.alpha = 0.55f
                btnShareCard.isEnabled = false
                btnShareCard.alpha = 0.55f
                contentHost.removeAllViews()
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
            } else {
                btnPdf.isEnabled = false
                btnPdf.alpha = 0.55f
                btnShareCard.isEnabled = false
                btnShareCard.alpha = 0.55f
                if (animationsEnabled && slideDirection != 0) {
                    contentHost.animate().cancel()
                    contentHost.animate()
                        .alpha(0.55f)
                        .setDuration(80L)
                        .start()
                }
            }

            AppCoroutines.launchIo {
                val computed = computeReport(appCtx, targetYear)
                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (dialog.isShowing && seq == loadSeq) {
                        reportCache[targetYear] = computed
                        applyComputedReportWithTransition(computed, slideDirection, hadVisibleReport, seq)
                    }
                }
                if (!DemoModeHelper.isDemoEnabled(appCtx) && !BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                    val baseUrl = UrlNormalizer.getSavedBaseUrl(appCtx)
                    if (baseUrl.isNotBlank()) {
                        val enrichedAny = try {
                            ShiftSyncCoordinator.enrichMissingShiftUnitsForYear(appCtx, baseUrl, targetYear)
                        } catch (_: Throwable) {
                            false
                        }
                        if (enrichedAny) {
                            val updatedReport = computeReport(appCtx, targetYear)
                            withContext(Dispatchers.Main) {
                                val hostAct = context as? Activity
                                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                                if (dialog.isShowing && selectedYear == targetYear && seq == loadSeq) {
                                    reportCache[targetYear] = updatedReport
                                    applyComputedReportWithTransition(updatedReport, 0, true, seq)
                                }
                            }
                        }
                    }
                }
            }
        }

        lateinit var btnPrev: Button
        lateinit var btnNext: Button

        fun updateYearNavButtons() {
            val canPrev = availableYears.any { it < selectedYear }
            val canNext = selectedYear < currentYear && availableYears.any { it > selectedYear && it <= currentYear }
            btnPrev.isEnabled = canPrev
            btnPrev.alpha = if (canPrev) 1f else 0.32f
            btnNext.isEnabled = canNext
            btnNext.alpha = if (canNext) 1f else 0.32f
        }

        btnPrev = UiStyleHelper.createSheetNavArrowButton(context, "◀", textSizeSp = 14f) {
            val prevYear = availableYears.lastOrNull { y -> y < selectedYear } ?: return@createSheetNavArrowButton
            UiStyleHelper.performTickHaptic(it)
            selectedYear = prevYear
            updateYearNavButtons()
            renderYear(slideDirection = -1)
        }.apply {
            isEnabled = false
            alpha = 0.32f
        }
        btnNext = UiStyleHelper.createSheetNavArrowButton(context, "▶", textSizeSp = 14f) {
            val nextYear = availableYears.firstOrNull { y -> y > selectedYear && y <= currentYear } ?: return@createSheetNavArrowButton
            UiStyleHelper.performTickHaptic(it)
            selectedYear = nextYear
            updateYearNavButtons()
            renderYear(slideDirection = 1)
        }.apply {
            isEnabled = false
            alpha = 0.32f
        }
        yearRow.addView(btnPrev, LayoutParams(context.dp(44), context.dp(36)))
        yearRow.addView(yearTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(btnNext, LayoutParams(context.dp(44), context.dp(36)))
        root.addView(yearRow)
        val yearSwipeHost = UiStyleHelper.HorizontalSwipeFrameLayout(context) { dir ->
            val targetYr = if (dir < 0) {
                availableYears.lastOrNull { it < selectedYear }
            } else {
                availableYears.firstOrNull { it > selectedYear && it <= currentYear }
            }
            if (targetYr == null) return@HorizontalSwipeFrameLayout false
            selectedYear = targetYr
            updateYearNavButtons()
            renderYear(slideDirection = dir)
            true
        }
        yearSwipeHost.addView(
            UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(yearSwipeHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnPdf.setOnClickListener {
            val rep = currentReport ?: return@setOnClickListener
            UiStyleHelper.performTickHaptic(it)
            exportPdf(context, rep)
        }
        btnShareCard.setOnClickListener {
            val rep = currentReport ?: return@setOnClickListener
            UiStyleHelper.performTickHaptic(it)
            YearlyShowcaseHelper.shareYearCardAsPng(context, rep)
        }
        btnRow.addView(btnShareCard, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
        btnRow.addView(btnPdf, LayoutParams(0, context.dp(42), 1f))
        root.addView(btnRow)

        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)).apply { topMargin = context.dp(4) }
        )

        jumpToPrevYearRef = { targetYr ->
            if (targetYr != selectedYear) {
                selectedYear = targetYr
                updateYearNavButtons()
                renderYear(slideDirection = -1)
            }
        }
        refreshYear = {
            reportCache.clear()
            renderYear(slideDirection = 0, forceRecompute = true)
        }
        updateYearNavButtons()
        dialog.show()
        renderYear()
        if (initialOpenHofScrollY != null) {
            openHofFromReport(initialOpenHofScrollY)
        }
        availableYearsJob = AppCoroutines.launchIo {
            val years = resolveAvailableYears(appCtx, currentYear)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (dialog.isShowing) {
                    availableYears = years
                    updateYearNavButtons()
                    refreshEarlyYearPrevBtn?.invoke()
                }
            }
        }
    }

    fun exportPdf(context: Context, report: YearlyReportData) =
        YearlyReportExportHelper.exportPdf(context, report)
}
