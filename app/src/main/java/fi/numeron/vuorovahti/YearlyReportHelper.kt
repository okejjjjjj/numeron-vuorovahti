package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.YearMonth
import android.app.Activity
import android.content.res.ColorStateList
import android.widget.ProgressBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.text.InputType
import android.widget.EditText
import org.json.JSONObject
import java.util.Locale
import android.provider.Settings
import android.view.animation.DecelerateInterpolator

/**
 * Vuosi- ja työmatkakooste (CSV & PDF).
 * Kerää valitun vuoden välimuistissa olevat työpäivät, vuorojakauman (aamu/ilta/yö),
 * yksikkökohtaisen erittelyn (matkakuluvähennyksiä ja kilometrikorvauksia varten),
 * sairauspoissaolot sekä omat muistiinpanot.
 */
object YearlyReportHelper {

    data class UnitStats(
        val unitName: String,
        val workedDays: Int,
        val shiftCount: Int,
        val totalMinutes: Int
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
        val insights: YearlyInsightsHelper.YearlyInsightsData? = null
    )

    private fun shiftKindLabel(context: Context, kind: ShiftDomainUtils.ShiftCategory): String {
        return when (kind) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> DemoModeHelper.str(context, R.string.yearly_type_night)
            ShiftDomainUtils.ShiftCategory.EVENING -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            ShiftDomainUtils.ShiftCategory.MORNING -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }

    fun computeReport(context: Context, year: Int, includeComparison: Boolean = true): YearlyReportData {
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

        for (month in 1..12) {
            val diskCache = if (isDemo) null else NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            val archivedMonth = if (isDemo || diskCache != null) null else YearlyArchiveStore.loadArchivedMonth(context, year, month)
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache
                    ?: archivedMonth
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null && archivedMonth == null) {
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

        val workedDates = LinkedHashSet<LocalDate>()
        val sickDates = LinkedHashSet<LocalDate>()
        val otherAbsDates = LinkedHashSet<LocalDate>()

        val unitDates = LinkedHashMap<String, MutableSet<LocalDate>>()
        val unitShiftCounts = LinkedHashMap<String, Int>()
        val unitMinutes = LinkedHashMap<String, Int>()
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
                for (sh in day.shifts) {
                    val mins = ShiftDomainUtils.shiftDurationMinutes(date, sh)
                    val kind = ShiftDomainUtils.classifyShift(sh)
                    when (kind) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                    totalShifts++
                    totalMinutes += mins

                    val unitRaw = resolveMergedUnit(sh.location.trim().ifBlank { homeUnitFallback }, unitMergeMap)
                    unitDates.getOrPut(unitRaw) { LinkedHashSet() }.add(date)
                    unitShiftCounts[unitRaw] = (unitShiftCounts[unitRaw] ?: 0) + 1
                    unitMinutes[unitRaw] = (unitMinutes[unitRaw] ?: 0) + mins

                    rows.add(
                        ShiftLogRow(
                            date = date,
                            startText = sh.startText,
                            endText = sh.endText,
                            durationMinutes = mins,
                            shiftType = shiftKindLabel(context, kind),
                            unitName = unitRaw,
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

        val units = unitDates.keys.map { u ->
            UnitStats(
                unitName = u,
                workedDays = unitDates[u]?.size ?: 0,
                shiftCount = unitShiftCounts[u] ?: 0,
                totalMinutes = unitMinutes[u] ?: 0
            )
        }.sortedWith(compareByDescending<UnitStats> { it.workedDays }.thenByDescending { it.totalMinutes })

        val funStats = YearlyFunStatsHelper.compute(
            context = context,
            year = year,
            allDays = allDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            unitsCount = units.size
        )

        val prevReport = if (includeComparison && workedDates.isNotEmpty()) {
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

        val holidayMedals = if (includeComparison && workedDates.isNotEmpty()) {
            HolidayMedalHelper.computeYearMedals(
                context = context,
                year = year,
                coveredMonths = coveredMonths,
                nightCount = nightCount,
                sickDays = sickDates.size,
                unitsCount = units.size,
                longestWorkStreakDays = funStats?.longestWorkStreakDays ?: 0,
                shortRestCount = funStats?.shortRestCount ?: 0,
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
            insights = insights
        )
    }

    private const val PREF_UNIT_MERGE_MAP = "unit_merge_map_json"
    private const val PREF_UNIT_COMMUTE_KM = "unit_commute_km_json"

    private fun mergePrefKey(context: Context): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$PREF_UNIT_MERGE_MAP" else PREF_UNIT_MERGE_MAP

    private fun commutePrefKey(context: Context): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$PREF_UNIT_COMMUTE_KM" else PREF_UNIT_COMMUTE_KM

    fun getUnitMergeMap(context: Context): Map<String, String> {
        val raw = context.numeronPrefs().getString(mergePrefKey(context), "").orEmpty().trim()
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (k.isNotEmpty() && v.isNotEmpty() && k != v) {
                    result[k] = v
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun resolveMergedUnit(rawUnit: String, mergeMap: Map<String, String>): String {
        var cur = rawUnit.trim()
        val visited = HashSet<String>()
        var steps = 0
        while (steps < 8 && cur.isNotEmpty()) {
            val next = mergeMap[cur] ?: break
            if (next == cur || !visited.add(cur)) break
            cur = next
            steps++
        }
        return cur
    }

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
    }

    private fun formatKm(km: Double, en: Boolean): String {
        val safe = if (km.isFinite() && km >= 0.0) km else 0.0
        val sep = if (en) "." else ","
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
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = unitName
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(10))
            }
        )

        val editKm = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.yearly_commute_dialog_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (currentOneWayKm != null && currentOneWayKm > 0.0) {
                val sep = if (en) "." else ","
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
            setTextColor(Color.WHITE)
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
                    setPadding(0, dp(12), 0, dp(6))
                }
            )
            for (src in mergedSources) {
                val chipRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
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
                    setPadding(0, dp(12), 0, dp(2))
                }
            )
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_into_sub)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, 0, 0, dp(6))
                }
            )
            for (target in otherUnitNames) {
                val targetBtn = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_target_row, target)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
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

    private class DonutChartView(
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

    private class StackedBarView(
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



    @Volatile
    private var isExporting: Boolean = false

    private val MONTH_CACHE_YEAR_REGEX = Regex("^vv_month_(\\d{4})_")

    fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
        val years = HashSet<Int>()
        years.add(maxYear)
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context).forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        } else {
            for (yOff in 1..4) {
                years.add(maxYear - yOff)
            }
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->
                    if (!f.isFile || f.length() <= 32L) return@forEach
                    val m = MONTH_CACHE_YEAR_REGEX.find(f.name) ?: return@forEach
                    val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                    if (y <= maxYear) years.add(y)
                }
            } catch (_: Exception) {
            }
            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
            YearlyArchiveStore.getArchivedYears(context).forEach { y ->
                if (y <= maxYear) years.add(y)
            }
        }
        return years.sorted()
    }

    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {
        fun dp(v: Int): Int = context.dp(v)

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

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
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
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    YearlyShowcaseHelper.showHallOfFameDialog(context)
                }
            }
        )
        root.addView(topTitleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val yearRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(10))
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
            setPadding(0, dp(10), 0, dp(4))
        }
        val btnCsv = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_csv)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            isEnabled = false
            alpha = 0.55f
        }
        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(Color.WHITE)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            isEnabled = false
            alpha = 0.55f
        }

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.62f)
            .toInt()
            .coerceAtLeast(dp(320))
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHSpec = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHSpec)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipChildren = true
            clipToPadding = true
            addView(contentHost)
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }
        )

        val reportCache = HashMap<Int, YearlyReportData>()
        var lockedScrollMinH = 0
        val animationsEnabled = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }

        dialog.setOnDismissListener {
            yearFetchJob?.cancel()
            contentHost.animate().cancel()
            yearTitleTv.animate().cancel()
        }
        var refreshYear: (() -> Unit)? = null

        fun bindReport(report: YearlyReportData) {
            currentReport = report
            btnCsv.isEnabled = true
            btnCsv.alpha = 1f
            btnPdf.isEnabled = true
            btnPdf.alpha = 1f
            btnShareCard.isEnabled = report.totalShifts > 0
            btnShareCard.alpha = if (report.totalShifts > 0) 1f else 0.55f
            contentHost.removeAllViews()

            val hoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
            val summaryBox = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }

            fun addStatRow(label: String, value: String) {
                val r = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    setPadding(0, dp(2), 0, dp(2))
                }
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                r.addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                summaryBox.addView(r)
            }

            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_worked_days), "${report.workedDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours), "${report.totalShifts} • $hoursStr h")
            addStatRow(
                DemoModeHelper.str(context, R.string.yearly_stat_distribution),
                DemoModeHelper.str(
                    context,
                    R.string.yearly_dist_fmt,
                    report.morningCount,
                    report.eveningCount,
                    report.nightCount
                )
            )
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_sick_days), "${report.sickDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_other_abs), "${report.otherAbsenceDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_months_covered), "${report.coveredMonths} / 12")
            contentHost.addView(summaryBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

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
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(10) }
                )
            }

            if (report.totalShifts > 0) {
                val prefs = context.numeronPrefs()
                val morningColor = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
                val eveningColor = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
                val nightColor = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
                val totalF = report.totalShifts.toFloat()

                val chartCard = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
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
                    LayoutParams(dp(92), dp(92)).apply { marginEnd = dp(14) }
                )

                val legendCol = LinearLayout(context).apply { orientation = VERTICAL }
                fun addLegendRow(dotColor: Int, label: String, count: Int) {
                    val pct = Math.round((count / totalF) * 100f)
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(
                        View(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(dotColor)
                            }
                        },
                        LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
                    )
                    row.addView(
                        TextView(context).apply {
                            text = label
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = "$count ($pct %)"
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    legendCol.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                }
                addLegendRow(morningColor, DemoModeHelper.str(context, R.string.yearly_type_morning), report.morningCount)
                addLegendRow(eveningColor, DemoModeHelper.str(context, R.string.yearly_type_evening), report.eveningCount)
                addLegendRow(nightColor, DemoModeHelper.str(context, R.string.yearly_type_night), report.nightCount)

                chartCard.addView(legendCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                contentHost.addView(
                    chartCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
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
                        setPadding(0, dp(2), 0, dp(6))
                    }
                )
                val commuteMap = getUnitCommuteKmMap(context)
                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(8))
                }
                val unitChartPalette = UiStyleHelper.unitChartPalette(context)
                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                val unitSegments = report.units.mapIndexed { idx, u ->
                    unitChartPalette[idx % unitChartPalette.size] to u.totalMinutes.toFloat()
                }
                unitsBox.addView(
                    StackedBarView(context, unitSegments),
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply { bottomMargin = dp(9) }
                )
                for ((idx, u) in report.units.withIndex()) {
                    val uColor = unitChartPalette[idx % unitChartPalette.size]
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val uPct = Math.round((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f)
                    val oneWayKm = commuteMap[u.unitName]
                    val mergedCount = getMergedSourcesForTarget(context, u.unitName).size
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, altBg, 8f)
                        setPadding(dp(6), dp(5), dp(6), dp(5))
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
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(uColor)
                            }
                        },
                        LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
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
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                    )
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                val commuteEntries = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    val totalKm = u.workedDays * 2.0 * oneWay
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
                            setPadding(0, dp(2), 0, dp(6))
                        }
                    )
                    val commuteBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
                    for ((u, oneWay, totalKm) in commuteEntries) {
                        val cRow = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(2), 0, dp(2))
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
                                    u.workedDays,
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
                        setPadding(0, dp(6), 0, 0)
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
                    contentHost.addView(commuteBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                }
            } else {
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_empty_hint)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, dp(8))
                    }
                )
            }

            YearlyReportExtrasHelper.appendAllowancesSection(context, contentHost, report)

            report.funStats?.let { stats ->
                if (report.totalShifts > 0) {
                    val funCommuteMap = getUnitCommuteKmMap(context)
                    val funCommuteKm = report.units.sumOf { u ->
                        val oneWay = funCommuteMap[u.unitName] ?: 0.0
                        u.workedDays * 2.0 * oneWay
                    }
                    YearlyFunStatsHelper.appendFunStatsSection(
                        context = context,
                        parent = contentHost,
                        stats = stats,
                        totalCommuteKm = funCommuteKm,
                        holidayMedals = report.holidayMedals
                    )
                }
            }

            contentHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cache_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(2), 0, dp(8))
                }
            )
        }

        fun animateYearTitle(newYearText: String, slideDirection: Int) {
            yearTitleTv.animate().cancel()
            yearTitleTv.text = newYearText
            if (slideDirection == 0 || !animationsEnabled) {
                yearTitleTv.translationX = 0f
                yearTitleTv.alpha = 1f
                return
            }
            yearTitleTv.translationX = dp(14).toFloat() * slideDirection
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

            if (!animationsEnabled) {
                if (slideDirection != 0) scroll.scrollTo(0, 0)
                bindReport(computed)
                contentHost.translationX = 0f
                contentHost.alpha = 1f
                lockScrollHeightAfterBind()
                return
            }

            if (!hadVisibleReport) {
                scroll.scrollTo(0, 0)
                bindReport(computed)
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

            val outShift = -dp(24).toFloat() * slideDirection
            val inShift = dp(32).toFloat() * slideDirection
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
                btnCsv.isEnabled = false
                btnCsv.alpha = 0.55f
                btnPdf.isEnabled = false
                btnPdf.alpha = 0.55f
                btnShareCard.isEnabled = false
                btnShareCard.alpha = 0.55f
                contentHost.removeAllViews()
                contentHost.addView(
                    ProgressBar(context).apply {
                        isIndeterminate = true
                        indeterminateTintList = ColorStateList.valueOf(accentColor)
                        setPadding(0, dp(32), 0, dp(32))
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )
            } else {
                btnCsv.isEnabled = false
                btnCsv.alpha = 0.55f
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

        btnPrev = Button(context).apply {
            text = "◀"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            isEnabled = false
            alpha = 0.32f
            setOnClickListener {
                val prevYear = availableYears.lastOrNull { it < selectedYear } ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                selectedYear = prevYear
                updateYearNavButtons()
                renderYear(slideDirection = -1)
            }
        }
        btnNext = Button(context).apply {
            text = "▶"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            isEnabled = false
            alpha = 0.32f
            setOnClickListener {
                val nextYear = availableYears.firstOrNull { it > selectedYear && it <= currentYear } ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                selectedYear = nextYear
                updateYearNavButtons()
                renderYear(slideDirection = 1)
            }
        }
        yearRow.addView(btnPrev, LayoutParams(dp(44), dp(36)))
        yearRow.addView(yearTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(btnNext, LayoutParams(dp(44), dp(36)))
        root.addView(yearRow)
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnCsv.setOnClickListener {
            val rep = currentReport ?: return@setOnClickListener
            UiStyleHelper.performTickHaptic(it)
            exportCsv(context, rep)
        }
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
        btnRow.addView(btnShareCard, LayoutParams(0, dp(42), 1.08f).apply { marginEnd = dp(6) })
        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 0.96f).apply { marginEnd = dp(6) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 0.96f))
        root.addView(btnRow)

        refreshYear = {
            reportCache.clear()
            renderYear(slideDirection = 0, forceRecompute = true)
        }
        updateYearNavButtons()
        dialog.show()
        renderYear()
        AppCoroutines.launchIo {
            val years = resolveAvailableYears(appCtx, currentYear)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (dialog.isShowing) {
                    availableYears = years
                    updateYearNavButtons()
                }
            }
        }
    }

    private fun csvEscape(raw: String): String {
        val cleaned = raw.replace("\r", " ").replace("\n", " ")
        return if (cleaned.contains(';') || cleaned.contains('"')) {
            val doubled = cleaned.replace("\"", "\"\"")
            "\"$doubled\""
        } else {
            cleaned
        }
    }

    fun exportCsv(context: Context, report: YearlyReportData) {
        if (isExporting) return
        isExporting = true
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val outFile = try {
                val en = DemoModeHelper.isEnglish(appCtx)
                val sb = StringBuilder()
                sb.append('\uFEFF')
                sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_report_title)};${report.year}")
                sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_stat_worked_days)};${report.workedDays}")
                sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_stat_shifts_hours)};${report.totalShifts};${PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)} h")
                sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_stat_sick_days)};${report.sickDays}")
                sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_stat_other_abs)};${report.otherAbsenceDays}")
                sb.appendLine()
                sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_units_header))
                for (u in report.units) {
                    val hStr = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${u.shiftCount};$hStr")
                }
                val commuteMap = getUnitCommuteKmMap(appCtx)
                val commuteRows = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                }
                if (commuteRows.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_commute_header))
                    for ((u, oneWay, totalKm) in commuteRows) {
                        sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${formatKm(oneWay, en)};${formatKm(totalKm, en)}")
                    }
                    val grandKm = commuteRows.sumOf { it.third }
                    sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label)};;;${formatKm(grandKm, en)}")
                }
                val allowCsv = report.extras?.allowances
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
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val csvPrefix = DemoModeHelper.str(appCtx, R.string.yearly_export_file_prefix)
                File(outDir, "$csvPrefix-${report.year}.csv").apply {
                    writeText(sb.toString(), Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(hostAct ?: appCtx, DemoModeHelper.str(appCtx, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
                        return@withContext
                    }
                    ShiftDomainUtils.shareFileViaProvider(hostAct ?: appCtx, outFile, "text/csv")
                } catch (_: Exception) {
                    Toast.makeText(appCtx, DemoModeHelper.str(appCtx, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
                } finally {
                    isExporting = false
                }
            }
        }
    }

    fun exportPdf(context: Context, report: YearlyReportData) {
        if (isExporting) return
        isExporting = true
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val outFile = try {
                val pdf = PdfDocument()
                try {
                    val en = DemoModeHelper.isEnglish(appCtx)
                    val pageW = 595
                    val pageH = 842
                    val margin = 36f
                    val contentW = pageW - margin * 2f
                    val rightEdge = pageW - margin
                    val footerTopY = pageH - 38f
                    var pageNum = 1

                    val fontRegular = try {
                        appCtx.resources.getFont(R.font.inter_regular)
                    } catch (_: Exception) {
                        Typeface.DEFAULT
                    }
                    val fontBold = try {
                        appCtx.resources.getFont(R.font.inter_bold)
                    } catch (_: Exception) {
                        Typeface.create(fontRegular, Typeface.BOLD)
                    }

                    val pdfColors = UiStyleHelper.pdfPrintColors()
                    val prefs = appCtx.numeronPrefs()
                    val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
                    val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
                    val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)

                    fun makePaint(
                        sizePt: Float,
                        colorInt: Int,
                        bold: Boolean = false,
                        tabular: Boolean = false,
                        align: Paint.Align = Paint.Align.LEFT,
                        letterSp: Float = 0f
                    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = sizePt
                        color = colorInt
                        typeface = if (bold) fontBold else fontRegular
                        textAlign = align
                        if (tabular) fontFeatureSettings = "tnum"
                        if (letterSp != 0f) letterSpacing = letterSp
                    }

                    fun ellipsize(raw: String, paint: Paint, maxW: Float): String {
                        if (paint.measureText(raw) <= maxW) return raw
                        val ellipsis = "…"
                        val target = (maxW - paint.measureText(ellipsis)).coerceAtLeast(8f)
                        var lo = 0
                        var hi = raw.length
                        while (lo < hi) {
                            val mid = (lo + hi + 1) / 2
                            if (paint.measureText(raw, 0, mid) <= target) lo = mid else hi = mid - 1
                        }
                        return raw.substring(0, lo).trimEnd() + ellipsis
                    }

                    val brandPaint = makePaint(8.5f, pdfColors.accent, bold = true, letterSp = 0.08f)
                    val titlePaint = makePaint(18f, pdfColors.title, bold = true)
                    val subPaint = makePaint(9.5f, pdfColors.subtitle, tabular = true)
                    val yearBadgePaint = makePaint(18f, pdfColors.onAccent, bold = true, tabular = true, align = Paint.Align.CENTER)
                    val secPaint = makePaint(9.5f, pdfColors.section, bold = true, letterSp = 0.07f)
                    val kpiLabelPaint = makePaint(7.8f, pdfColors.muted, bold = true, letterSp = 0.05f)
                    val kpiValuePaint = makePaint(16f, pdfColors.title, bold = true, tabular = true)
                    val kpiAccentValuePaint = makePaint(15f, pdfColors.accent, bold = true, tabular = true)
                    val kpiSubPaint = makePaint(8.5f, pdfColors.subtitle, tabular = true)
                    val bodyPaint = makePaint(10f, pdfColors.body)
                    val boldPaint = makePaint(10f, pdfColors.bold, bold = true)
                    val rightBoldPaint = makePaint(10f, pdfColors.bold, bold = true, tabular = true, align = Paint.Align.RIGHT)
                    val rightBodyPaint = makePaint(9.5f, pdfColors.subtitle, tabular = true, align = Paint.Align.RIGHT)
                    val totalValuePaint = makePaint(12f, pdfColors.accent, bold = true, tabular = true, align = Paint.Align.RIGHT)
                    val donutBigPaint = makePaint(15f, pdfColors.title, bold = true, tabular = true, align = Paint.Align.CENTER)
                    val donutSubPaint = makePaint(8.2f, pdfColors.muted, align = Paint.Align.CENTER)
                    val footerLeftPaint = makePaint(8f, pdfColors.muted)
                    val footerRightPaint = makePaint(8f, pdfColors.muted, tabular = true, align = Paint.Align.RIGHT)

                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 0.85f
                        color = pdfColors.cardBorder
                    }
                    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.line
                        strokeWidth = 0.75f
                    }

                    var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                    var canvas = page.canvas
                    var y = margin

                    fun drawFooter(c: Canvas, pNum: Int) {
                        c.drawLine(margin, footerTopY, rightEdge, footerTopY, linePaint)
                        val hintText = DemoModeHelper.str(appCtx, R.string.yearly_cache_hint)
                        c.drawText(ellipsize(hintText, footerLeftPaint, contentW - 70f), margin, footerTopY + 14f, footerLeftPaint)
                        c.drawText(DemoModeHelper.str(appCtx, R.string.yearly_pdf_page_num, pNum), rightEdge, footerTopY + 14f, footerRightPaint)
                    }

                    fun startNextPage() {
                        drawFooter(canvas, pageNum)
                        pdf.finishPage(page)
                        pageNum++
                        page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                        canvas = page.canvas
                        y = margin + 6f
                    }

                    fun ensureSpace(needed: Float) {
                        if (y + needed > footerTopY - 12f) {
                            startNextPage()
                        }
                    }

                    fun drawCardBox(left: Float, top: Float, right: Float, bottom: Float, bgColor: Int, radius: Float = 10f) {
                        val rect = RectF(left, top, right, bottom)
                        fillPaint.color = bgColor
                        canvas.drawRoundRect(rect, radius, radius, fillPaint)
                        strokePaint.color = pdfColors.cardBorder
                        canvas.drawRoundRect(rect, radius, radius, strokePaint)
                    }

                    // 1. Otsikkokortti
                    val headerH = 78f
                    val headerRect = RectF(margin, y, rightEdge, y + headerH)
                    val headerPath = Path().apply { addRoundRect(headerRect, 12f, 12f, Path.Direction.CW) }
                    fillPaint.color = pdfColors.headerBg
                    canvas.drawPath(headerPath, fillPaint)
                    val saveHdr = canvas.save()
                    canvas.clipPath(headerPath)
                    fillPaint.color = pdfColors.accent
                    canvas.drawRect(margin, y, margin + 5f, y + headerH, fillPaint)
                    canvas.restoreToCount(saveHdr)
                    strokePaint.color = pdfColors.cardBorder
                    canvas.drawPath(headerPath, strokePaint)

                    val badgeW = 78f
                    val badgeH = 38f
                    val badgeLeft = rightEdge - 16f - badgeW
                    val badgeTop = y + (headerH - badgeH) / 2f
                    fillPaint.color = pdfColors.accent
                    canvas.drawRoundRect(RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH), 10f, 10f, fillPaint)
                    val yearFm = yearBadgePaint.fontMetrics
                    val yearCy = badgeTop + badgeH / 2f - (yearFm.ascent + yearFm.descent) / 2f
                    canvas.drawText(report.year.toString(), badgeLeft + badgeW / 2f, yearCy, yearBadgePaint)

                    val hdrTextX = margin + 18f
                    val hdrMaxW = (badgeLeft - hdrTextX - 14f).coerceAtLeast(120f)
                    canvas.drawText(
                        ellipsize(DemoModeHelper.str(appCtx, R.string.app_name).uppercase(Locale.getDefault()), brandPaint, hdrMaxW),
                        hdrTextX,
                        y + 22f,
                        brandPaint
                    )
                    canvas.drawText(
                        ellipsize(DemoModeHelper.str(appCtx, R.string.yearly_report_title), titlePaint, hdrMaxW),
                        hdrTextX,
                        y + 45f,
                        titlePaint
                    )
                    val generatedDate = LocalDate.now().format(ShiftDomainUtils.FMT_DATE_PADDED)
                    val coveredLabel = "${DemoModeHelper.str(appCtx, R.string.yearly_stat_months_covered)}: ${report.coveredMonths} / 12"
                    canvas.drawText(
                        ellipsize("$generatedDate  •  $coveredLabel", subPaint, hdrMaxW),
                        hdrTextX,
                        y + 63f,
                        subPaint
                    )
                    y += headerH + 16f

                    // Lasketaan työmatkat jo etukäteen KPI-kortteja ja työmatkaosiota varten
                    val commuteMapPdf = getUnitCommuteKmMap(appCtx)
                    val commutePdfRows = report.units.mapNotNull { u ->
                        val oneWay = commuteMapPdf[u.unitName] ?: return@mapNotNull null
                        Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                    }
                    val grandKmPdf = commutePdfRows.sumOf { it.third }
                    val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
                    val shiftWord = DemoModeHelper.str(appCtx, if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many)
                    val avgPerDayStr = if (report.workedDays > 0) {
                        val avgMin = (report.totalMinutes.toDouble() / report.workedDays).toInt()
                        val unitStr = if (en) "h / d" else "h / pv"
                        "${PeriodBalanceManager.formatHoursDecimal(avgMin, en)} $unitStr"
                    } else {
                        "—"
                    }
                    val totalAbsences = report.sickDays + report.otherAbsenceDays

                    // 2. KPI-tunnuslukukortit (4 rinnakkaista korttia)
                    val kpiGap = 10f
                    val kpiW = (contentW - kpiGap * 3f) / 4f
                    val kpiH = 66f
                    val kpiItems = listOf(
                        Triple(
                            DemoModeHelper.str(appCtx, R.string.yearly_stat_worked_days),
                            "${report.workedDays}",
                            avgPerDayStr
                        ),
                        Triple(
                            DemoModeHelper.str(appCtx, R.string.yearly_stat_shifts_hours),
                            "$totalHoursStr h",
                            "${report.totalShifts} $shiftWord"
                        ),
                        Triple(
                            DemoModeHelper.str(appCtx, R.string.yearly_pdf_absences_label),
                            "$totalAbsences",
                            DemoModeHelper.str(appCtx, R.string.yearly_pdf_absences_sub, report.sickDays, report.otherAbsenceDays)
                        ),
                        if (commutePdfRows.isNotEmpty()) {
                            Triple(
                                DemoModeHelper.str(appCtx, R.string.yearly_pdf_commute_short),
                                formatKm(grandKmPdf, en),
                                "${commutePdfRows.size} ${DemoModeHelper.str(appCtx, R.string.yearly_units_header).lowercase(Locale.getDefault())}"
                            )
                        } else {
                            Triple(
                                DemoModeHelper.str(appCtx, R.string.yearly_stat_months_covered),
                                "${report.coveredMonths} / 12",
                                DemoModeHelper.str(appCtx, R.string.yearly_dist_fmt, report.morningCount, report.eveningCount, report.nightCount)
                            )
                        }
                    )
                    kpiItems.forEachIndexed { idx, (lbl, mainVal, subVal) ->
                        val left = margin + idx * (kpiW + kpiGap)
                        val isCommuteHighlight = (idx == 3 && commutePdfRows.isNotEmpty())
                        drawCardBox(left, y, left + kpiW, y + kpiH, if (isCommuteHighlight) pdfColors.accentSoft else pdfColors.cardBg, 10f)
                        val padX = 10f
                        val innerW = kpiW - padX * 2f
                        canvas.drawText(ellipsize(lbl.uppercase(Locale.getDefault()), kpiLabelPaint, innerW), left + padX, y + 18f, kpiLabelPaint)
                        val valPaint = if (isCommuteHighlight) kpiAccentValuePaint else kpiValuePaint
                        canvas.drawText(ellipsize(mainVal, valPaint, innerW), left + padX, y + 40f, valPaint)
                        canvas.drawText(ellipsize(subVal, kpiSubPaint, innerW), left + padX, y + 56f, kpiSubPaint)
                    }
                    y += kpiH + 18f

                    // 3. Vuorojakauma (vektoridonitsi + selite)
                    if (report.totalShifts > 0) {
                        ensureSpace(136f)
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_stat_distribution).uppercase(Locale.getDefault()),
                            margin,
                            y,
                            secPaint
                        )
                        y += 8f

                        val distCardH = 110f
                        drawCardBox(margin, y, rightEdge, y + distCardH, pdfColors.cardBg, 10f)

                        val donutR = 36f
                        val donutStroke = 13f
                        val cx = margin + 62f
                        val cy = y + distCardH / 2f
                        val oval = RectF(cx - donutR, cy - donutR, cx + donutR, cy + donutR)
                        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = donutStroke
                            strokeCap = Paint.Cap.BUTT
                        }
                        arcPaint.color = pdfColors.line
                        canvas.drawArc(oval, 0f, 360f, false, arcPaint)

                        val slices = listOf(
                            morningRgb to report.morningCount.toFloat(),
                            eveningRgb to report.eveningCount.toFloat(),
                            nightRgb to report.nightCount.toFloat()
                        )
                        val totalF = report.totalShifts.toFloat()
                        val nonZeroCount = slices.count { it.second > 0f }
                        val gapDeg = if (nonZeroCount > 1) 2.5f else 0f
                        var startAngle = -90f
                        for ((col, value) in slices) {
                            if (value <= 0f) continue
                            val sweep = (value / totalF) * 360f
                            val drawSweep = (sweep - gapDeg).coerceAtLeast(1.5f)
                            arcPaint.color = col
                            canvas.drawArc(oval, startAngle + gapDeg / 2f, drawSweep, false, arcPaint)
                            startAngle += sweep
                        }

                        canvas.drawText("${report.totalShifts}", cx, cy + 2f, donutBigPaint)
                        canvas.drawText(shiftWord, cx, cy + 14f, donutSubPaint)

                        val legendX = margin + 132f
                        val legendRight = rightEdge - 16f
                        val barStartX = legendX + 96f
                        val barEndX = legendRight - 82f
                        val legendRows = listOf(
                            Triple(morningRgb, DemoModeHelper.str(appCtx, R.string.yearly_type_morning), report.morningCount),
                            Triple(eveningRgb, DemoModeHelper.str(appCtx, R.string.yearly_type_evening), report.eveningCount),
                            Triple(nightRgb, DemoModeHelper.str(appCtx, R.string.yearly_type_night), report.nightCount)
                        )
                        var ly = y + 32f
                        for ((dotColor, label, count) in legendRows) {
                            val pct = ((count / totalF) * 100f).toInt()
                            fillPaint.color = dotColor
                            canvas.drawCircle(legendX + 4f, ly - 3.5f, 4.2f, fillPaint)
                            canvas.drawText(ellipsize(label, bodyPaint, 80f), legendX + 15f, ly, bodyPaint)

                            if (barEndX - barStartX > 40f) {
                                val barTop = ly - 6.5f
                                val barH = 5.5f
                                fillPaint.color = pdfColors.line
                                canvas.drawRoundRect(RectF(barStartX, barTop, barEndX, barTop + barH), 3f, 3f, fillPaint)
                                val fillW = ((count / totalF) * (barEndX - barStartX)).coerceAtLeast(if (count > 0) 4f else 0f)
                                if (fillW > 0f) {
                                    fillPaint.color = dotColor
                                    canvas.drawRoundRect(RectF(barStartX, barTop, barStartX + fillW, barTop + barH), 3f, 3f, fillPaint)
                                }
                            }
                            canvas.drawText("$count ($pct %)", legendRight, ly, rightBoldPaint)
                            ly += 26f
                        }
                        y += distCardH + 18f
                    }

                    // 4. Toimipisteet (pinottu osuuspalkki + korttitaulukko)
                    if (report.units.isNotEmpty()) {
                        ensureSpace(64f)
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_units_header).uppercase(Locale.getDefault()),
                            margin,
                            y,
                            secPaint
                        )
                        y += 8f

                        val unitPalette = pdfColors.unitPalette
                        val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                        val rowH = 26f
                        val barAreaH = 24f

                        // Piirretään toimipistekortti (tarvittaessa sivutettuna, jos yksiköitä on erittäin paljon)
                        var uStart = 0
                        while (uStart < report.units.size) {
                            val showBar = (uStart == 0)
                            val headerSpace = if (showBar) barAreaH else 8f
                            val availH = (footerTopY - 12f) - y - headerSpace - 8f
                            val maxRowsHere = (availH / rowH).toInt()
                            if (maxRowsHere <= 0) {
                                startNextPage()
                                continue
                            }
                            val uEnd = minOf(report.units.size, uStart + maxRowsHere)
                            val chunkCount = uEnd - uStart
                            val cardH = headerSpace + chunkCount * rowH + 8f
                            drawCardBox(margin, y, rightEdge, y + cardH, pdfColors.cardBg, 10f)

                            var cyRow = y + 12f
                            if (showBar) {
                                val barL = margin + 14f
                                val barR = rightEdge - 14f
                                val barH = 9f
                                val barRect = RectF(barL, cyRow, barR, cyRow + barH)
                                val barPath = Path().apply { addRoundRect(barRect, barH / 2f, barH / 2f, Path.Direction.CW) }
                                val saveBar = canvas.save()
                                canvas.clipPath(barPath)
                                fillPaint.color = pdfColors.line
                                canvas.drawRect(barRect, fillPaint)
                                val segGap = 1.5f
                                val nonZeroUnits = report.units.count { it.totalMinutes > 0 }
                                val availBarW = ((barR - barL) - segGap * (nonZeroUnits - 1).coerceAtLeast(0)).coerceAtLeast(1f)
                                var sx = barL
                                report.units.forEachIndexed { idx, u ->
                                    if (u.totalMinutes <= 0) return@forEachIndexed
                                    val sw = (u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * availBarW
                                    fillPaint.color = unitPalette[idx % unitPalette.size]
                                    canvas.drawRect(sx, cyRow, sx + sw, cyRow + barH, fillPaint)
                                    sx += sw + segGap
                                }
                                canvas.restoreToCount(saveBar)
                                cyRow += barH + 10f
                            } else {
                                cyRow += 2f
                            }

                            for (idx in uStart until uEnd) {
                                val u = report.units[idx]
                                val dotCol = unitPalette[idx % unitPalette.size]
                                val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                                val uPct = ((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f).toInt()
                                val valStr = "${DemoModeHelper.str(appCtx, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                                val valW = rightBoldPaint.measureText(valStr)
                                val nameMaxW = (contentW - 44f - valW).coerceAtLeast(100f)

                                val textBaseline = cyRow + 15f
                                fillPaint.color = dotCol
                                canvas.drawCircle(margin + 18f, textBaseline - 3.5f, 3.8f, fillPaint)
                                canvas.drawText(ellipsize(u.unitName, boldPaint, nameMaxW), margin + 28f, textBaseline, boldPaint)
                                canvas.drawText(valStr, rightEdge - 14f, textBaseline, rightBoldPaint)

                                cyRow += rowH
                                if (idx < uEnd - 1) {
                                    canvas.drawLine(margin + 14f, cyRow, rightEdge - 14f, cyRow, linePaint)
                                }
                            }

                            y += cardH + 14f
                            uStart = uEnd
                        }
                    }

                    // 5. Kuljetut työmatkat
                    if (commutePdfRows.isNotEmpty()) {
                        val rowH = 24f
                        val totalBarH = 32f
                        val neededTotal = 26f + commutePdfRows.size * rowH + totalBarH + 10f
                        ensureSpace(minOf(neededTotal, 110f))

                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_section_header).uppercase(Locale.getDefault()),
                            margin,
                            y,
                            secPaint
                        )
                        y += 8f

                        val cardH = 8f + commutePdfRows.size * rowH + totalBarH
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
                        commutePdfRows.forEachIndexed { idx, (u, oneWay, totalKm) ->
                            val detailStr = DemoModeHelper.str(
                                appCtx,
                                R.string.yearly_commute_row_val,
                                u.workedDays,
                                formatKm(oneWay, en),
                                formatKm(totalKm, en)
                            )
                            val detailW = rightBodyPaint.measureText(detailStr)
                            val nameMaxW = (contentW - 36f - detailW).coerceAtLeast(100f)
                            val baseline = cyRow + 14f
                            canvas.drawText(ellipsize(u.unitName, bodyPaint, nameMaxW), margin + 14f, baseline, bodyPaint)
                            canvas.drawText(detailStr, rightEdge - 14f, baseline, rightBodyPaint)
                            cyRow += rowH
                            if (idx < commutePdfRows.lastIndex) {
                                canvas.drawLine(margin + 14f, cyRow, rightEdge - 14f, cyRow, linePaint)
                            }
                        }

                        // Korostettu yhteensä-rivi kortin alaosassa
                        val saveTot = canvas.save()
                        canvas.clipPath(cardPath)
                        fillPaint.color = pdfColors.accentSoft
                        canvas.drawRect(margin, cyRow, rightEdge, cardBottom, fillPaint)
                        canvas.drawLine(margin, cyRow, rightEdge, cyRow, linePaint)
                        canvas.restoreToCount(saveTot)

                        val totBaseline = cyRow + totalBarH / 2f + 4f
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label),
                            margin + 14f,
                            totBaseline,
                            boldPaint
                        )
                        canvas.drawText(formatKm(grandKmPdf, en), rightEdge - 14f, totBaseline, totalValuePaint)

                        strokePaint.color = pdfColors.cardBorder
                        canvas.drawPath(cardPath, strokePaint)
                        y = cardBottom + 12f
                    }

                    // 6. Vuoden lisät ja kertakorvaukset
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

                    drawFooter(canvas, pageNum)
                    pdf.finishPage(page)

                    val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                    val pdfPrefix = DemoModeHelper.str(appCtx, R.string.yearly_export_file_prefix)
                    val file = File(outDir, "$pdfPrefix-${report.year}.pdf")
                    FileOutputStream(file).use { fos -> pdf.writeTo(fos) }
                    file
                } finally {
                    pdf.close()
                }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(hostAct ?: appCtx, DemoModeHelper.str(appCtx, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
                        return@withContext
                    }
                    ShiftDomainUtils.shareFileViaProvider(hostAct ?: appCtx, outFile, "application/pdf")
                } catch (_: Exception) {
                    Toast.makeText(appCtx, DemoModeHelper.str(appCtx, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
                } finally {
                    isExporting = false
                }
            }
        }
    }
}
