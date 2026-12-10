package fi.numeron.vuorovahti

import android.content.Context
import android.content.Intent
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
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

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
        val rows: List<ShiftLogRow>
    )

    private fun classifyShiftKind(shift: CalendarDisplayShift): String {
        return when {
            shift.startMinutes >= 20 * 60 || shift.endMinutes < shift.startMinutes -> "night"
            shift.startMinutes >= 12 * 60 -> "evening"
            else -> "morning"
        }
    }

    private fun shiftKindLabel(context: Context, kind: String): String {
        return when (kind) {
            "night" -> DemoModeHelper.str(context, R.string.yearly_type_night)
            "evening" -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            else -> DemoModeHelper.str(context, R.string.yearly_type_morning)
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

        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var coveredMonths = 0

        for (month in 1..12) {
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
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
                    val kind = classifyShiftKind(sh)
                    when (kind) {
                        "night" -> nightCount++
                        "evening" -> eveningCount++
                        else -> morningCount++
                    }
                    totalShifts++
                    totalMinutes += mins

                    val unitRaw = sh.location.trim().ifBlank { homeUnitFallback }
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
            rows = rows
        )
    }

    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        var selectedYear = initialYear
        var currentReport = computeReport(context, selectedYear)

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

        fun renderYear() {
            currentReport = computeReport(context, selectedYear)
            yearTitleTv.text = selectedYear.toString()
            contentHost.removeAllViews()

            val hoursStr = PeriodBalanceManager.formatHoursDecimal(currentReport.totalMinutes, en)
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

            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_worked_days), "${currentReport.workedDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours), "${currentReport.totalShifts} • $hoursStr h")
            addStatRow(
                DemoModeHelper.str(context, R.string.yearly_stat_distribution),
                DemoModeHelper.str(
                    context,
                    R.string.yearly_dist_fmt,
                    currentReport.morningCount,
                    currentReport.eveningCount,
                    currentReport.nightCount
                )
            )
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_sick_days), "${currentReport.sickDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_other_abs), "${currentReport.otherAbsenceDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_months_covered), "${currentReport.coveredMonths} / 12")
            contentHost.addView(summaryBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

            if (currentReport.units.isNotEmpty()) {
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
                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                for (u in currentReport.units) {
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(
                        TextView(context).apply {
                            text = u.unitName
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(row)
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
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

        val btnPrev = Button(context).apply {
            text = "◀"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear--
                renderYear()
            }
        }
        val btnNext = Button(context).apply {
            text = "▶"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear++
                renderYear()
            }
        }
        yearRow.addView(btnPrev, LayoutParams(dp(44), dp(36)))
        yearRow.addView(yearTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(btnNext, LayoutParams(dp(44), dp(36)))
        root.addView(yearRow)

        val scroll = ScrollView(context).apply {
            addView(contentHost)
        }
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(320)))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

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
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                exportCsv(context, currentReport)
            }
        }
        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                exportPdf(context, currentReport)
            }
        }
        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 1f))
        root.addView(btnRow)

        renderYear()
        dialog.show()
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
        try {
            val en = DemoModeHelper.isEnglish(context)
            val sb = StringBuilder()
            sb.append('\uFEFF')
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_report_title)};${report.year}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_worked_days)};${report.workedDays}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours)};${report.totalShifts};${PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)} h")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_sick_days)};${report.sickDays}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_other_abs)};${report.otherAbsenceDays}")
            sb.appendLine()
            sb.appendLine(DemoModeHelper.str(context, R.string.yearly_csv_units_header))
            for (u in report.units) {
                val hStr = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${u.shiftCount};$hStr")
            }
            sb.appendLine()
            sb.appendLine(DemoModeHelper.str(context, R.string.yearly_csv_shifts_header))
            for (r in report.rows) {
                val hStr = PeriodBalanceManager.formatHoursDecimal(r.durationMinutes, en)
                sb.appendLine(
                    "${r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)};${r.startText};${r.endText};$hStr;${csvEscape(r.shiftType)};${csvEscape(r.unitName)};${csvEscape(r.note)}"
                )
            }

            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.csv")
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            shareFile(context, outFile, "text/csv")
        } catch (_: Exception) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
        }
    }

    fun exportPdf(context: Context, report: YearlyReportData) {
        val pdf = PdfDocument()
        try {
            val en = DemoModeHelper.isEnglish(context)
            val pageW = 595
            val pageH = 842
            val margin = 42f
            var pageNum = 1

            var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            var canvas = page.canvas
            var y = 52f

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#475569")
                textSize = 10.5f
            }
            val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1D4ED8")
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1E293B")
                textSize = 10.5f
            }
            val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#CBD5E1")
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

            canvas.drawText("${DemoModeHelper.str(context, R.string.yearly_report_title)} ${report.year}", margin, y, titlePaint)
            y += 18f
            canvas.drawText(
                "${DemoModeHelper.str(context, R.string.app_name)} • ${LocalDate.now().format(ShiftDomainUtils.FMT_DATE_PADDED)}",
                margin,
                y,
                subPaint
            )
            y += 14f
            canvas.drawLine(margin, y, pageW - margin, y, linePaint)
            y += 22f

            val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
            val summaryPairs = listOf(
                DemoModeHelper.str(context, R.string.yearly_stat_worked_days) to "${report.workedDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours) to "${report.totalShifts} ($totalHoursStr h)",
                DemoModeHelper.str(context, R.string.yearly_stat_distribution) to DemoModeHelper.str(
                    context, R.string.yearly_dist_fmt, report.morningCount, report.eveningCount, report.nightCount
                ),
                DemoModeHelper.str(context, R.string.yearly_stat_sick_days) to "${report.sickDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_other_abs) to "${report.otherAbsenceDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_months_covered) to "${report.coveredMonths} / 12"
            )
            for ((k, v) in summaryPairs) {
                canvas.drawText(k, margin, y, bodyPaint)
                canvas.drawText(v, 280f, y, boldPaint)
                y += 16f
            }

            y += 14f
            ensureSpace(40f)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_units_header), margin, y, secPaint)
            y += 16f
            canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
            for (u in report.units) {
                ensureSpace(18f)
                val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                canvas.drawText(u.unitName.take(42), margin, y, boldPaint)
                canvas.drawText(DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours), 340f, y, bodyPaint)
                y += 16f
            }

            if (report.rows.isNotEmpty()) {
                y += 14f
                ensureSpace(40f)
                canvas.drawText(DemoModeHelper.str(context, R.string.yearly_pdf_shifts_header), margin, y, secPaint)
                y += 16f
                canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
                for (r in report.rows) {
                    ensureSpace(16f)
                    val dateStr = r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)
                    val lineText = "$dateStr  ${r.startText}–${r.endText}  ${r.shiftType}  •  ${r.unitName.take(28)}"
                    canvas.drawText(lineText, margin, y, bodyPaint)
                    y += 14f
                    if (r.note.isNotBlank()) {
                        ensureSpace(14f)
                        canvas.drawText("    ${r.note.take(70)}", margin, y, subPaint)
                        y += 13f
                    }
                }
            }

            pdf.finishPage(page)

            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.pdf")
            FileOutputStream(outFile).use { fos -> pdf.writeTo(fos) }
            shareFile(context, outFile, "application/pdf")
        } catch (_: Exception) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
        } finally {
            pdf.close()
        }
    }

    private fun shareFile(context: Context, file: File, mimeType: String) {
        val appCtx = context.applicationContext
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}
