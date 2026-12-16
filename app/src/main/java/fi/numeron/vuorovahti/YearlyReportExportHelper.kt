package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Vuosi- ja työmatkakoosteen CSV- ja PDF-vienti.
 * Erotettu YearlyReportHelper.kt-tiedostosta luettavuuden ja ylläpidettävyyden parantamiseksi.
 */
internal object YearlyReportExportHelper {

    private val isExporting = AtomicBoolean(false)

    private fun csvEscape(raw: String): String {
        val cleaned = raw.replace("\r", " ").replace("\n", " ")
        return if (cleaned.contains(';') || cleaned.contains('"')) {
            val doubled = cleaned.replace("\"", "\"\"")
            "\"$doubled\""
        } else {
            cleaned
        }
    }

    fun exportCsv(context: Context, report: YearlyReportHelper.YearlyReportData) {
        if (!isExporting.compareAndSet(false, true)) return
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
                val commuteMap = YearlyReportHelper.getUnitCommuteKmMap(appCtx)
                val commuteRows = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                }
                if (commuteRows.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_commute_header))
                    for ((u, oneWay, totalKm) in commuteRows) {
                        sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${YearlyReportHelper.formatKm(oneWay, en)};${YearlyReportHelper.formatKm(totalKm, en)}")
                    }
                    val grandKm = commuteRows.sumOf { it.third }
                    val workedMonthsCsv = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                        ?: report.coveredMonths.coerceAtLeast(1)
                    val commuteDaysCsv = commuteRows.sumOf { it.first.workedDays }
                    val taxDetailCsv = DemoModeHelper.str(appCtx, R.string.yearly_tax_months_days, workedMonthsCsv, commuteDaysCsv)
                    sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label)};$commuteDaysCsv;;${YearlyReportHelper.formatKm(grandKm, en)}")
                    val taxEstCsv = YearlyReportHelper.computeCommuteTaxEstimate(grandKm)
                    val grossCsv = ShiftAllowanceHelper.formatEuros(taxEstCsv.grossEur, en)
                    val statusCsv = YearlyReportHelper.formatCommuteTaxStatusLine(taxEstCsv, en)
                    sb.appendLine("${csvEscape(DemoModeHelper.str(appCtx, R.string.yearly_tax_header))};${csvEscape(taxDetailCsv)};${csvEscape(YearlyReportHelper.formatCommuteTaxRate(en) + " -> " + grossCsv)};${csvEscape(statusCsv)}")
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
                    isExporting.set(false)
                }
            }
        }
    }

    fun exportPdf(context: Context, report: YearlyReportHelper.YearlyReportData) {
        if (!isExporting.compareAndSet(false, true)) return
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
                    val commuteMapPdf = YearlyReportHelper.getUnitCommuteKmMap(appCtx)
                    val commutePdfRows = report.units.mapNotNull { u ->
                        val oneWay = commuteMapPdf[u.unitName] ?: return@mapNotNull null
                        Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                    }
                    val grandKmPdf = commutePdfRows.sumOf { it.third }
                    val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
                    val shiftWord = DemoModeHelper.str(appCtx, if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many)
                    val avgPerDayStr = if (report.workedDays > 0) {
                        val avgMin = (report.totalMinutes.toDouble() / report.workedDays).toInt()
                        val unitStr = DemoModeHelper.str(appCtx, R.string.yearly_pdf_avg_hours_unit)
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
                                YearlyReportHelper.formatKm(grandKmPdf, en),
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
                        val totalBarH = 56f
                        val neededTotal = 26f + commutePdfRows.size * rowH + totalBarH + 10f
                        ensureSpace(minOf(neededTotal, 122f))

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
                                YearlyReportHelper.formatKm(oneWay, en),
                                YearlyReportHelper.formatKm(totalKm, en)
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

                        val totBaseline = cyRow + 17f
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label),
                            margin + 14f,
                            totBaseline,
                            boldPaint
                        )
                        canvas.drawText(YearlyReportHelper.formatKm(grandKmPdf, en), rightEdge - 14f, totBaseline, totalValuePaint)
                        val workedMonthsPdf = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                            ?: report.coveredMonths.coerceAtLeast(1)
                        val commuteDaysPdf = commutePdfRows.sumOf { it.first.workedDays }
                        val taxEstPdf = YearlyReportHelper.computeCommuteTaxEstimate(grandKmPdf)
                        val grossPdf = ShiftAllowanceHelper.formatEuros(taxEstPdf.grossEur, en)
                        val taxLine1Pdf = "${DemoModeHelper.str(appCtx, R.string.yearly_tax_header)}: " +
                            DemoModeHelper.str(appCtx, R.string.yearly_tax_months_days, workedMonthsPdf, commuteDaysPdf) +
                            " • ${YearlyReportHelper.formatCommuteTaxRate(en)} = $grossPdf"
                        val taxLine2Pdf = YearlyReportHelper.formatCommuteTaxStatusLine(taxEstPdf, en)
                        canvas.drawText(
                            ellipsize(taxLine1Pdf, kpiSubPaint, contentW - 28f),
                            margin + 14f,
                            cyRow + 33f,
                            kpiSubPaint
                        )
                        canvas.drawText(
                            ellipsize(taxLine2Pdf, kpiSubPaint, contentW - 28f),
                            margin + 14f,
                            cyRow + 46f,
                            kpiSubPaint
                        )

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
                    isExporting.set(false)
                }
            }
        }
    }
}
