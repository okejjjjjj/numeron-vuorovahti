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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Vuosi- ja työmatkakoosteen PDF-vienti.
 * Erotettu YearlyReportHelper.kt-tiedostosta luettavuuden ja ylläpidettävyyden parantamiseksi.
 */
internal object YearlyReportExportHelper {

    private val isExporting = AtomicBoolean(false)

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
                    val (morningRgb, eveningRgb, nightRgb) = UiStyleHelper.shiftCategoryColors(prefs)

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

                    fun wrapPdfLines(raw: String, paint: Paint, maxW: Float): List<String> {
                        val words = raw.trim().split(" ").filter { it.isNotEmpty() }
                        if (words.isEmpty()) return emptyList()
                        val out = ArrayList<String>(2)
                        val cur = StringBuilder()
                        for (w in words) {
                            val cand = if (cur.isEmpty()) w else "$cur $w"
                            if (cur.isEmpty() || paint.measureText(cand) <= maxW) {
                                cur.clear()
                                cur.append(cand)
                            } else {
                                out.add(cur.toString())
                                cur.clear()
                                cur.append(w)
                            }
                        }
                        if (cur.isNotEmpty()) out.add(cur.toString())
                        return out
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
                        ellipsize(DemoModeHelper.str(appCtx, R.string.app_name).uppercase(DemoModeHelper.appLocale(appCtx)), brandPaint, hdrMaxW),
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
                        if (u.commuteDays <= 0) return@mapNotNull null
                        Triple(u, oneWay, u.commuteDays * 2.0 * oneWay)
                    }
                    val grandKmPdf = commutePdfRows.sumOf { it.third }
                    val totalHoursStr = ShiftDomainUtils.formatHoursDecimal(report.totalMinutes, en)
                    val shiftWord = DemoModeHelper.str(appCtx, if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many)
                    val avgPerDayStr = if (report.workedDays > 0) {
                        val avgMin = (report.totalMinutes.toDouble() / report.workedDays).toInt()
                        val unitStr = DemoModeHelper.str(appCtx, R.string.yearly_pdf_avg_hours_unit)
                        "${ShiftDomainUtils.formatHoursDecimal(avgMin, en)} $unitStr"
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
                                "${commutePdfRows.size} ${DemoModeHelper.str(appCtx, R.string.yearly_units_header).lowercase(DemoModeHelper.appLocale(appCtx))}"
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
                        canvas.drawText(ellipsize(lbl.uppercase(DemoModeHelper.appLocale(appCtx)), kpiLabelPaint, innerW), left + padX, y + 18f, kpiLabelPaint)
                        val valPaint = if (isCommuteHighlight) kpiAccentValuePaint else kpiValuePaint
                        canvas.drawText(ellipsize(mainVal, valPaint, innerW), left + padX, y + 40f, valPaint)
                        canvas.drawText(ellipsize(subVal, kpiSubPaint, innerW), left + padX, y + 56f, kpiSubPaint)
                    }
                    y += kpiH + 18f

                    // 3. Vuorojakauma (vektoridonitsi + selite)
                    if (report.totalShifts > 0) {
                        ensureSpace(136f)
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_stat_distribution).uppercase(DemoModeHelper.appLocale(appCtx)),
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
                            DemoModeHelper.str(appCtx, R.string.yearly_units_header).uppercase(DemoModeHelper.appLocale(appCtx)),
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
                                val uHours = ShiftDomainUtils.formatHoursDecimal(u.totalMinutes, en)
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
                        val cardH = 8f + commutePdfRows.size * rowH + totalBarH
                        val sectionWithCardH = 8f + cardH
                        val maxPageContentH = (footerTopY - 12f) - (margin + 6f)
                        if (sectionWithCardH <= maxPageContentH) {
                            ensureSpace(sectionWithCardH)
                        } else {
                            ensureSpace(minOf(sectionWithCardH, 122f))
                        }

                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_section_header).uppercase(DemoModeHelper.appLocale(appCtx)),
                            margin,
                            y,
                            secPaint
                        )
                        y += 8f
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
                                u.commuteDays,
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
                        val commuteDaysPdf = commutePdfRows.sumOf { it.first.commuteDays }
                        val taxEstPdf = YearlyReportHelper.computeCommuteTaxEstimate(grandKmPdf, report.year)
                        val grossPdf = ShiftAllowanceHelper.formatEuros(taxEstPdf.grossEur, en)
                        val taxLine1Pdf = "${DemoModeHelper.str(appCtx, R.string.yearly_tax_header)}: " +
                            DemoModeHelper.str(appCtx, R.string.yearly_tax_months_days, workedMonthsPdf, commuteDaysPdf) +
                            " • ${YearlyReportHelper.formatCommuteTaxRate(appCtx, taxEstPdf)} = $grossPdf"
                        val taxLine2Pdf = YearlyReportHelper.formatCommuteTaxStatusLine(appCtx, taxEstPdf)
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
                    val dedPdf = allowPdf?.deductionEstimate
                    val vacPdfTop = allowPdf?.vacationEstimate
                    val hasVacPdfTop = vacPdfTop != null && (vacPdfTop.incrementPercent > 0.0 || (vacPdfTop.holidayBonusEuros ?: 0.0) > 0.0)
                    if (allowPdf != null && (allowPdf.totalAllowanceMinutes > 0 || allowPdf.compensationCount > 0 || allowPdf.overtimeTotalMinutes > 0 || hasVacPdfTop)) {
                        val allowRowsPdf = ArrayList<Pair<String, String>>()
                        val pdfTesRules = ShiftAllowanceHelper.getAllowanceTesRules(appCtx)
                        fun addPdfAllow(labelText: String, mins: Int, eur: Double?) {
                            if (mins <= 0) return
                            val dur = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(appCtx, mins)
                            val valTxt = if (eur != null && eur > 0.0) {
                                "$dur  (+${ShiftAllowanceHelper.formatEuros(eur, en)})"
                            } else {
                                dur
                            }
                            allowRowsPdf.add(labelText to valTxt)
                        }
                        addPdfAllow(ShiftAllowanceHelper.formatEveningAllowanceLabel(appCtx, pdfTesRules), allowPdf.eveningMinutes, allowPdf.eveningEuros)
                        addPdfAllow(ShiftAllowanceHelper.formatNightAllowanceLabel(appCtx, pdfTesRules), allowPdf.nightMinutes, allowPdf.nightEuros)
                        addPdfAllow(ShiftAllowanceHelper.formatSaturdayAllowanceLabel(appCtx, pdfTesRules), allowPdf.saturdayMinutes, allowPdf.saturdayEuros)
                        addPdfAllow(ShiftAllowanceHelper.formatSundayAllowanceLabel(appCtx, pdfTesRules), allowPdf.sundayMinutes, allowPdf.sundayEuros)
                        if (allowPdf.compensationCount > 0 && allowPdf.compensationTotalEuros > 0.0) {
                            allowRowsPdf.add(
                                DemoModeHelper.str(appCtx, R.string.allowance_extra_comp_row, allowPdf.compensationCount) to
                                    "+${ShiftAllowanceHelper.formatEuros(allowPdf.compensationTotalEuros, en)}"
                            )
                        }
                        val showEuroTot = allowPdf.combinedEuros != null && allowPdf.combinedEuros > 0.0
                        if (allowRowsPdf.isNotEmpty()) {
                            val rowH = 23f
                            val totalBarH = 30f
                            val cardH = 8f + allowRowsPdf.size * rowH + totalBarH
                            ensureSpace(8f + cardH)
                            canvas.drawText(
                                DemoModeHelper.str(appCtx, R.string.yearly_allowances_header).uppercase(DemoModeHelper.appLocale(appCtx)),
                                margin,
                                y,
                                secPaint
                            )
                            y += 8f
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

                            val totLbl = DemoModeHelper.str(
                                appCtx,
                                if (showEuroTot) R.string.yearly_allowances_total_label else R.string.yearly_allowances_hours_total
                            )
                            val totVal = if (showEuroTot) {
                                val grossStr = "+${ShiftAllowanceHelper.formatEuros(allowPdf.combinedEuros ?: 0.0, en)}"
                                val netPdf = allowPdf.effectiveDeductionPercent?.let { dedP ->
                                    ShiftAllowanceHelper.computeNetEuros(allowPdf.combinedEuros ?: 0.0, dedP)
                                }
                                if (netPdf != null) {
                                    "$grossStr (${DemoModeHelper.str(appCtx, R.string.allowance_net_inline_val, ShiftAllowanceHelper.formatEuros(netPdf, en))})"
                                } else {
                                    grossStr
                                }
                            } else {
                                ShiftAllowanceHelper.formatMinutesAsHoursAndMins(appCtx, allowPdf.totalAllowanceMinutes)
                            }
                            val totBaseline = cyRow + totalBarH / 2f + 4f
                            canvas.drawText(totLbl, margin + 14f, totBaseline, boldPaint)
                            canvas.drawText(totVal, rightEdge - 14f, totBaseline, totalValuePaint)

                            strokePaint.color = pdfColors.cardBorder
                            canvas.drawPath(cardPath, strokePaint)
                            y = cardBottom + 10f
                        }

                        run {
                            val extraEstRows = ArrayList<Pair<String, String>>()
                            if (allowPdf.overtimeTotalMinutes > 0) {
                                val otDur = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(appCtx, allowPdf.overtimeTotalMinutes)
                                val otCash = allowPdf.overtimeCashEuros
                                val otVal = if (otCash != null && otCash > 0.0) {
                                    "$otDur  •  ${DemoModeHelper.str(appCtx, R.string.allowance_overtime_cash_val, ShiftAllowanceHelper.formatEuros(otCash, en))}"
                                } else {
                                    otDur
                                }
                                extraEstRows.add(DemoModeHelper.str(appCtx, R.string.yearly_overtime_label) to otVal)
                            }
                            val vacPdf = allowPdf.vacationEstimate
                            if (vacPdf != null && (vacPdf.incrementPercent > 0.0 || (vacPdf.holidayBonusEuros ?: 0.0) > 0.0)) {
                                if (vacPdf.incrementPercent > 0.0) {
                                    val pctStr = "${ShiftDomainUtils.formatDecimal(vacPdf.incrementPercent * 100.0, en, 1)} %"
                                    val incEur = vacPdf.vacationIncrementEuros
                                    val incVal = if (incEur != null && incEur > 0.0) {
                                        "${DemoModeHelper.str(appCtx, R.string.yearly_vac_inc_days_val, pctStr, vacPdf.vacationCalendarDays)}  •  +~${ShiftAllowanceHelper.formatEuros(incEur, en)}"
                                    } else {
                                        "+$pctStr"
                                    }
                                    extraEstRows.add(DemoModeHelper.str(appCtx, R.string.yearly_vac_increment_label) to incVal)
                                }
                                val bEur = vacPdf.holidayBonusEuros
                                if (bEur != null && bEur > 0.0) {
                                    val bSub = YearlyReportExtrasHelper.formatHolidayBonusSubtitle(appCtx, vacPdf)
                                    val bLbl = if (bSub.isNotBlank()) {
                                        "${DemoModeHelper.str(appCtx, R.string.yearly_vac_bonus_label)} ($bSub)"
                                    } else {
                                        DemoModeHelper.str(appCtx, R.string.yearly_vac_bonus_label)
                                    }
                                    extraEstRows.add(bLbl to "+~${ShiftAllowanceHelper.formatEuros(bEur, en)}")
                                }
                            }
                            if (extraEstRows.isNotEmpty()) {
                                val vacCardH = 22f + extraEstRows.size * 21f + 6f
                                ensureSpace(vacCardH)
                                val vTop = y
                                val vBottom = y + vacCardH
                                drawCardBox(margin, vTop, rightEdge, vBottom, pdfColors.cardBg, 10f)
                                val kickerRes = if (allowPdf.overtimeTotalMinutes > 0 && !hasVacPdfTop) {
                                    R.string.yearly_overtime_label
                                } else {
                                    R.string.yearly_vac_section_kicker
                                }
                                canvas.drawText(
                                    DemoModeHelper.str(appCtx, kickerRes).uppercase(DemoModeHelper.appLocale(appCtx)),
                                    margin + 14f,
                                    vTop + 16f,
                                    secPaint
                                )
                                var vy = vTop + 22f
                                extraEstRows.forEachIndexed { idx, (lbl, valStr) ->
                                    val valW = rightBodyPaint.measureText(valStr)
                                    val nameMaxW = (contentW - 36f - valW).coerceAtLeast(100f)
                                    val bl = vy + 13f
                                    canvas.drawText(ellipsize(lbl, bodyPaint, nameMaxW), margin + 14f, bl, bodyPaint)
                                    canvas.drawText(valStr, rightEdge - 14f, bl, rightBodyPaint)
                                    vy += 21f
                                    if (idx < extraEstRows.lastIndex) {
                                        canvas.drawLine(margin + 14f, vy, rightEdge - 14f, vy, linePaint)
                                    }
                                }
                                y = vBottom + 10f
                            } else {
                                y += 2f
                            }
                            if (showEuroTot || (allowPdf.overtimeCashEuros ?: 0.0) > 0.0 ||
                                (vacPdf?.vacationIncrementEuros ?: 0.0) > 0.0 ||
                                (vacPdf?.holidayBonusEuros ?: 0.0) > 0.0
                            ) {
                                val pdfBasis = ShiftAllowanceHelper.resolveSalaryBasisNotice(
                                    context = appCtx,
                                    rangeStart = LocalDate.of(report.year, 1, 1),
                                    rangeEnd = LocalDate.of(report.year, 12, 31)
                                )
                                if (pdfBasis != null) {
                                    val basisLines = wrapPdfLines(pdfBasis.text, kpiSubPaint, contentW - 4f)
                                    ensureSpace(basisLines.size * 11f + 8f)
                                    for (bLine in basisLines) {
                                        canvas.drawText(bLine, margin + 2f, y + 6f, kpiSubPaint)
                                        y += 11f
                                    }
                                    y += 4f
                                }
                            }
                        }
                    }

                    if (dedPdf != null) {
                        val dedRows = ArrayList<Pair<String, String>>(5)
                        dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_gross_label) to "~${ShiftAllowanceHelper.formatEuros(dedPdf.annualGrossEuros, en)}")
                        if (dedPdf.taxFreeBenefitsEuros > 0.0) {
                            dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_benefit_tax_free_row) to "−${ShiftAllowanceHelper.formatEuros(dedPdf.taxFreeBenefitsEuros, en)}")
                        }
                        if (dedPdf.taxableBenefitsOnTopEuros > 0.0) {
                            dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_benefit_taxable_row) to "+${ShiftAllowanceHelper.formatEuros(dedPdf.taxableBenefitsOnTopEuros, en)}")
                        }
                        if (dedPdf.taxFreeBenefitsEuros > 0.0 || dedPdf.taxableBenefitsOnTopEuros > 0.0) {
                            dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_taxable_income_row) to "~${ShiftAllowanceHelper.formatEuros(dedPdf.taxableAnnualIncomeEuros, en)}")
                        }
                        val taxPctStr = ShiftDomainUtils.formatDecimal(dedPdf.taxPercent, en, 1)
                        dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_tax_row, taxPctStr) to "−${ShiftAllowanceHelper.formatEuros(dedPdf.taxEuros, en)}")
                        if (dedPdf.includeStatutory && dedPdf.statutoryEuros > 0.0) {
                            val sStr = ShiftDomainUtils.formatDecimal(dedPdf.statutoryPercent, en, 1)
                            dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_statutory_row, sStr) to "−${ShiftAllowanceHelper.formatEuros(dedPdf.statutoryEuros, en)}")
                        }
                        if (dedPdf.unionEuros > 0.0) {
                            val uLbl = if (dedPdf.unionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                                DemoModeHelper.str(appCtx, R.string.yearly_ded_union_fixed_row, ShiftAllowanceHelper.formatEuros(dedPdf.unionRateOrFixed, en), dedPdf.unionMonthsCount)
                            } else {
                                DemoModeHelper.str(appCtx, R.string.yearly_ded_union_pct_row, ShiftDomainUtils.formatDecimal(dedPdf.unionRateOrFixed, en, 1))
                            }
                            dedRows.add(uLbl to "−${ShiftAllowanceHelper.formatEuros(dedPdf.unionEuros, en)}")
                        }
                        if (dedPdf.netBenefitDeductionsEuros > 0.0) {
                            dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_benefit_net_row) to "−${ShiftAllowanceHelper.formatEuros(dedPdf.netBenefitDeductionsEuros, en)}")
                        }
                        dedRows.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_total_row) to "−${ShiftAllowanceHelper.formatEuros(dedPdf.totalDeductionsEuros, en)}")
                        val rowH = 20f
                        val totalBarH = 28f
                        val cardH = 8f + dedRows.size * rowH + totalBarH
                        ensureSpace(22f + cardH + 48f)
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_ded_header).uppercase(DemoModeHelper.appLocale(appCtx)),
                            margin,
                            y + 6f,
                            secPaint
                        )
                        y += 14f
                        val cardTop = y
                        val cardBottom = y + cardH
                        val cardRect = RectF(margin, cardTop, rightEdge, cardBottom)
                        val cardPath = Path().apply { addRoundRect(cardRect, 10f, 10f, Path.Direction.CW) }
                        fillPaint.color = pdfColors.cardBg
                        canvas.drawPath(cardPath, fillPaint)
                        var dy = cardTop + 8f
                        dedRows.forEachIndexed { idx, (lbl, vStr) ->
                            val valW = rightBodyPaint.measureText(vStr)
                            val nameMaxW = (contentW - 36f - valW).coerceAtLeast(100f)
                            val bl = dy + 12f
                            canvas.drawText(ellipsize(lbl, bodyPaint, nameMaxW), margin + 14f, bl, bodyPaint)
                            canvas.drawText(vStr, rightEdge - 14f, bl, rightBodyPaint)
                            dy += rowH
                            if (idx < dedRows.lastIndex) {
                                canvas.drawLine(margin + 14f, dy, rightEdge - 14f, dy, linePaint)
                            }
                        }
                        val saveNet = canvas.save()
                        canvas.clipPath(cardPath)
                        fillPaint.color = pdfColors.accentSoft
                        canvas.drawRect(margin, dy, rightEdge, cardBottom, fillPaint)
                        canvas.drawLine(margin, dy, rightEdge, dy, linePaint)
                        canvas.restoreToCount(saveNet)
                        val netBl = dy + totalBarH / 2f + 4f
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_ded_net_row), margin + 14f, netBl, boldPaint)
                        canvas.drawText("~${ShiftAllowanceHelper.formatEuros(dedPdf.netEuros, en)}", rightEdge - 14f, netBl, totalValuePaint)
                        strokePaint.color = pdfColors.cardBorder
                        canvas.drawPath(cardPath, strokePaint)
                        y = cardBottom + 8f

                        val isCurrentYrPdf = report.year == LocalDate.now().year
                        val incomeLimitPdf = if (isCurrentYrPdf) ShiftAllowanceHelper.getTaxIncomeLimitEuros(appCtx) else null
                        val limitProgPdf = if (incomeLimitPdf != null) {
                            ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
                                annualGrossEuros = dedPdf.taxableAnnualIncomeEuros,
                                limitEuros = incomeLimitPdf,
                                coveredMonths = dedPdf.coveredMonths,
                                isCurrentYear = true,
                                oneOffHolidayBonusIncludedEuros = dedPdf.oneOffHolidayBonusIncludedEuros,
                                annualHolidayBonusEstimateEuros = dedPdf.annualHolidayBonusEstimateEuros,
                                holidayBonusPayoutMonth = dedPdf.holidayBonusPayoutMonth
                            )
                        } else {
                            null
                        }
                        if (limitProgPdf != null) {
                            val pctIntPdf = Math.round(limitProgPdf.usedRatio * 100.0).toInt().coerceAtLeast(0)
                            val usedPdfStr = ShiftAllowanceHelper.formatEuros(limitProgPdf.currentGrossEuros, en)
                            val maxPdfStr = ShiftAllowanceHelper.formatEuros(limitProgPdf.limitEuros, en)
                            val limStatusPdf = when {
                                limitProgPdf.remainingEuros <= 0.0 -> {
                                    DemoModeHelper.str(appCtx, R.string.yearly_tax_limit_exceeded, ShiftAllowanceHelper.formatEuros(-limitProgPdf.remainingEuros, en))
                                }
                                limitProgPdf.projectedExceedMonth != null && limitProgPdf.projectedFullYearGrossEuros != null -> {
                                    val mNamesPdf = DemoModeHelper.strArray(appCtx, R.array.months_full)
                                    val mNamePdf = mNamesPdf.getOrElse(limitProgPdf.projectedExceedMonth - 1) { limitProgPdf.projectedExceedMonth.toString() }
                                    DemoModeHelper.str(appCtx, R.string.yearly_tax_limit_projected_warn, mNamePdf, ShiftAllowanceHelper.formatEuros(limitProgPdf.projectedFullYearGrossEuros, en))
                                }
                                else -> {
                                    val remPdfStr = ShiftAllowanceHelper.formatEuros(limitProgPdf.remainingEuros, en)
                                    val projPdf = limitProgPdf.projectedFullYearGrossEuros
                                    if (projPdf != null) {
                                        DemoModeHelper.str(appCtx, R.string.yearly_tax_limit_remaining_with_proj, remPdfStr, ShiftAllowanceHelper.formatEuros(projPdf, en))
                                    } else {
                                        DemoModeHelper.str(appCtx, R.string.yearly_tax_limit_remaining, remPdfStr)
                                    }
                                }
                            }
                            val limStatusLines = wrapPdfLines(limStatusPdf, kpiSubPaint, contentW - 28f)
                            val limBoxH = 34f + limStatusLines.size * 11f
                            ensureSpace(limBoxH + 16f)
                            val limRect = RectF(margin, y, rightEdge, y + limBoxH)
                            val limPath = Path().apply { addRoundRect(limRect, 8f, 8f, Path.Direction.CW) }
                            fillPaint.color = pdfColors.cardBg
                            canvas.drawPath(limPath, fillPaint)
                            strokePaint.color = pdfColors.cardBorder
                            canvas.drawPath(limPath, strokePaint)
                            val limTitle = DemoModeHelper.str(appCtx, R.string.yearly_tax_limit_title)
                            val limVal = "~$usedPdfStr / $maxPdfStr ($pctIntPdf %)"
                            canvas.drawText(limTitle, margin + 14f, y + 15f, boldPaint)
                            canvas.drawText(limVal, rightEdge - 14f, y + 15f, rightBodyPaint)
                            val barLeft = margin + 14f
                            val barRight = rightEdge - 14f
                            val barTop = y + 21f
                            val barBottom = barTop + 5f
                            fillPaint.color = pdfColors.line
                            canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barBottom), 2.5f, 2.5f, fillPaint)
                            val fillFrac = limitProgPdf.usedRatio.toFloat().coerceIn(0.02f, 1f)
                            fillPaint.color = pdfColors.accent
                            canvas.drawRoundRect(RectF(barLeft, barTop, barLeft + (barRight - barLeft) * fillFrac, barBottom), 2.5f, 2.5f, fillPaint)
                            var ly = barBottom + 11f
                            for (ln in limStatusLines) {
                                canvas.drawText(ln, margin + 14f, ly, kpiSubPaint)
                                ly += 11f
                            }
                            y += limBoxH + 8f
                        }

                        val caveatLines = ArrayList<String>(5)
                        caveatLines.addAll(wrapPdfLines(DemoModeHelper.str(appCtx, R.string.yearly_ded_caveat_rates), kpiSubPaint, contentW - 4f))
                        caveatLines.addAll(wrapPdfLines(DemoModeHelper.str(appCtx, R.string.yearly_ded_caveat_exclusions), kpiSubPaint, contentW - 4f))
                        caveatLines.add(DemoModeHelper.str(appCtx, R.string.yearly_ded_basis_months, dedPdf.coveredMonths))
                        ensureSpace(caveatLines.size * 11f + 8f)
                        for (line in caveatLines) {
                            canvas.drawText(line, margin + 2f, y + 6f, kpiSubPaint)
                            y += 11f
                        }
                        y += 6f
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
