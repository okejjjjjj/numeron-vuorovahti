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
        val missingMonths: List<Int> = emptyList()
    )

    private fun shiftKindLabel(context: Context, kind: ShiftDomainUtils.ShiftCategory): String {
        return when (kind) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> DemoModeHelper.str(context, R.string.yearly_type_night)
            ShiftDomainUtils.ShiftCategory.EVENING -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            ShiftDomainUtils.ShiftCategory.MORNING -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }

    fun computeReport(context: Context, year: Int): YearlyReportData {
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
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null) {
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
            missingMonths = missingMonths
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

    private fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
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

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_report_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )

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
            addView(contentHost)
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }
        )

        dialog.setOnDismissListener { yearFetchJob?.cancel() }
        var refreshYear: (() -> Unit)? = null

        fun bindReport(report: YearlyReportData) {
            currentReport = report
            btnCsv.isEnabled = true
            btnCsv.alpha = 1f
            btnPdf.isEnabled = true
            btnPdf.alpha = 1f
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
                    centerSub = if (en) "shifts" else "vuoroa",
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

            contentHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cache_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(2), 0, dp(8))
                }
            )
        }

        fun renderYear() {
            yearFetchJob?.cancel()
            val targetYear = selectedYear
            val seq = ++loadSeq
            yearTitleTv.text = targetYear.toString()
            currentReport = null
            btnCsv.isEnabled = false
            btnCsv.alpha = 0.55f
            btnPdf.isEnabled = false
            btnPdf.alpha = 0.55f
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
            AppCoroutines.launchIo {
                val computed = computeReport(appCtx, targetYear)
                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (dialog.isShowing && seq == loadSeq) {
                        bindReport(computed)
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
                renderYear()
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
                renderYear()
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
        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 1f))
        root.addView(btnRow)

        refreshYear = { renderYear() }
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
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                File(outDir, "vuosikooste-${report.year}.csv").apply {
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
                    val margin = 42f
                    var pageNum = 1

                    var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                    var canvas = page.canvas
                    var y = 52f

                    val pdfColors = UiStyleHelper.pdfPrintColors()
                    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.title
                        textSize = 18f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.subtitle
                        textSize = 10.5f
                    }
                    val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.section
                        textSize = 12f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.body
                        textSize = 10.5f
                    }
                    val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = pdfColors.bold
                        textSize = 10.5f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val linePaint = Paint().apply {
                        color = pdfColors.line
                        strokeWidth = 1f
                    }

                    fun ensureSpace(needed: Float) {
                        if (y + needed > pageH - 42f) {
                            pdf.finishPage(page)
                            pageNum++
                            page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                            canvas = page.canvas
                            y = 48f
                        }
                    }

                    canvas.drawText("${DemoModeHelper.str(appCtx, R.string.yearly_report_title)} ${report.year}", margin, y, titlePaint)
                    y += 18f
                    canvas.drawText(
                        "${DemoModeHelper.str(appCtx, R.string.app_name)} • ${LocalDate.now().format(ShiftDomainUtils.FMT_DATE_PADDED)}",
                        margin,
                        y,
                        subPaint
                    )
                    y += 14f
                    canvas.drawLine(margin, y, pageW - margin, y, linePaint)
                    y += 22f

                    val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
                    val summaryPairs = listOf(
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_worked_days) to "${report.workedDays}",
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_shifts_hours) to "${report.totalShifts} ($totalHoursStr h)",
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_distribution) to DemoModeHelper.str(
                            appCtx, R.string.yearly_dist_fmt, report.morningCount, report.eveningCount, report.nightCount
                        ),
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_sick_days) to "${report.sickDays}",
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_other_abs) to "${report.otherAbsenceDays}",
                        DemoModeHelper.str(appCtx, R.string.yearly_stat_months_covered) to "${report.coveredMonths} / 12"
                    )
                    for ((k, v) in summaryPairs) {
                        canvas.drawText(k, margin, y, bodyPaint)
                        canvas.drawText(v, 280f, y, boldPaint)
                        y += 16f
                    }

                    y += 14f
                    ensureSpace(40f)
                    canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_units_header), margin, y, secPaint)
                    y += 16f
                    canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
                    for (u in report.units) {
                        ensureSpace(18f)
                        val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                        canvas.drawText(u.unitName.take(42), margin, y, boldPaint)
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_unit_row_val, u.workedDays, uHours), 340f, y, bodyPaint)
                        y += 16f
                    }

                    val commuteMapPdf = getUnitCommuteKmMap(appCtx)
                    val commutePdfRows = report.units.mapNotNull { u ->
                        val oneWay = commuteMapPdf[u.unitName] ?: return@mapNotNull null
                        Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                    }
                    if (commutePdfRows.isNotEmpty()) {
                        y += 12f
                        ensureSpace(40f)
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_commute_section_header), margin, y, secPaint)
                        y += 16f
                        canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
                        for ((u, oneWay, totalKm) in commutePdfRows) {
                            ensureSpace(18f)
                            canvas.drawText(u.unitName.take(36), margin, y, bodyPaint)
                            canvas.drawText(
                                DemoModeHelper.str(appCtx, R.string.yearly_commute_row_val, u.workedDays, formatKm(oneWay, en), formatKm(totalKm, en)),
                                280f,
                                y,
                                boldPaint
                            )
                            y += 16f
                        }
                        ensureSpace(20f)
                        val grandKmPdf = commutePdfRows.sumOf { it.third }
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label), margin, y, boldPaint)
                        canvas.drawText(formatKm(grandKmPdf, en), 280f, y, secPaint)
                        y += 16f
                    }

                    pdf.finishPage(page)

                    val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                    val file = File(outDir, "vuosikooste-${report.year}.pdf")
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
