#!/usr/bin/env python3
# Numeron Vuorovahti - Moderni vuosikoosteen PDF-ulkoasu ja sovelluksen Inter-fontti (patch.py)
#
# 1. UiStyleHelper.kt:
#    - Laajentaa `PdfPrintColors`-palettia paperille optimoiduilla, sovelluksen pohjoismaiseen
#      slate-värimaailmaan sointuvilla sävyillä (otsikkokortti, KPI-kortit, reunukset,
#      korostussininen ja vaalea yksikköpaletti).
# 2. YearlyReportHelper.kt:
#    - Ottaa PDF:ssä käyttöön sovelluksen oman Inter-fontin (`R.font.inter_regular` & `R.font.inter_bold`)
#      ja tasalevyiset numerot (`fontFeatureSettings = "tnum"`).
#    - Uudistaa `exportPdf`-asettelun moderniksi A4-raportiksi:
#      * Yläosan pyöristetty otsikkokortti korostusraidalla ja vuosilukupillerillä
#      * 4 rinnakkaista KPI-tunnuslukukorttia (työpäivät + keskiarvo, tunnit + vuorot, poissaolot, työmatkat/kuukaudet)
#      * Vektoridonitsikaavio käyttäjän omilla vuoroväreillä + osuuspalkit ja selitteet
#      * Toimipistekortti pinotulla suhdepalkilla ja siistillä taulukolla (leveysmitattu katkaisu)
#      * Kuljettujen työmatkojen kortti korostetulla yhteensä-rivillä
#      * Alatunniste sivunumerolla ja välimuistihuomautuksella
# 3. values/strings.xml & values-fi/strings.xml:
#    - Lisää PDF:n uudet lokalisoidut otsikot (FI/EN).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


PDF_COLORS_BLOCK = r'''    data class PdfPrintColors(
        val title: Int,
        val subtitle: Int,
        val section: Int,
        val body: Int,
        val bold: Int,
        val line: Int,
        val muted: Int,
        val headerBg: Int,
        val accent: Int,
        val accentSoft: Int,
        val onAccent: Int,
        val cardBg: Int,
        val cardBorder: Int,
        val unitPalette: IntArray
    )

    fun pdfPrintColors(): PdfPrintColors = PdfPrintColors(
        title = parseColorCached("#0F172A"),
        subtitle = parseColorCached("#475569"),
        section = parseColorCached("#256B9A"),
        body = parseColorCached("#1E293B"),
        bold = parseColorCached("#0F172A"),
        line = parseColorCached("#DCE5EF"),
        muted = parseColorCached("#64748B"),
        headerBg = parseColorCached("#EEF4FA"),
        accent = parseColorCached("#256B9A"),
        accentSoft = parseColorCached("#E4EFF7"),
        onAccent = parseColorCached("#FFFFFF"),
        cardBg = parseColorCached("#F8FAFC"),
        cardBorder = parseColorCached("#DCE5EF"),
        unitPalette = intArrayOf(
            parseColorCached("#3B6E9C"),
            parseColorCached("#2F7E74"),
            parseColorCached("#B08338"),
            parseColorCached("#755A99"),
            parseColorCached("#A85562"),
            parseColorCached("#56657A")
        )
    )'''
EXPORT_PDF_KT = r'''    fun exportPdf(context: Context, report: YearlyReportData) {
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

                    drawFooter(canvas, pageNum)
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
    }'''

EN_STRINGS = [
    ("yearly_pdf_absences_label", "Absences"),
    ("yearly_pdf_absences_sub", "Sick %1$d • Other %2$d"),
    ("yearly_pdf_commute_short", "Commute"),
    ("yearly_pdf_page_num", "Page %1$d"),
]

FI_STRINGS = [
    ("yearly_pdf_absences_label", "Poissaolot"),
    ("yearly_pdf_absences_sub", "SL %1$d • Muut %2$d"),
    ("yearly_pdf_commute_short", "Työmatkat"),
    ("yearly_pdf_page_num", "Sivu %1$d"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "val headerBg: Int," in text and "val unitPalette: IntArray" in text:
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    # Case 1: PdfPrintColors already exists (from earlier color patch) -> replace it cleanly
    pat_existing = re.compile(
        r'    data class PdfPrintColors\([\s\S]*?    fun pdfPrintColors\(\): PdfPrintColors = PdfPrintColors\([\s\S]*?\n    \)'
    )
    if pat_existing.search(text):
        text = pat_existing.sub(lambda _m: PDF_COLORS_BLOCK, text, count=1)
    else:
        # Case 2: Base repo without PdfPrintColors yet -> insert after negativeTextHex
        pat_anchor = re.compile(r'(    fun negativeTextHex\(context: Context\): String = [^\n]+)')
        if not pat_anchor.search(text):
            print("  [VIRHE] negativeTextHex-ankkuria ei löytynyt: UiStyleHelper.kt")
            return False
        text = pat_anchor.sub(lambda m: m.group(1) + "\n\n" + PDF_COLORS_BLOCK, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def replace_kotlin_function(text: str, fn_signature_prefix: str, replacement: str) -> str | None:
    idx = text.find(fn_signature_prefix)
    if idx == -1:
        return None
    brace_start = text.find("{", idx)
    if brace_start == -1:
        return None
    depth = 0
    pos = brace_start
    in_str = False
    in_char = False
    in_triple = False
    in_lc = False
    in_bc = False
    n = len(text)
    while pos < n:
        if in_lc:
            if text[pos] == "\n":
                in_lc = False
            pos += 1
            continue
        if in_bc:
            if text[pos:pos + 2] == "*/":
                in_bc = False
                pos += 2
                continue
            pos += 1
            continue
        if in_triple:
            if text[pos:pos + 3] == '"""':
                in_triple = False
                pos += 3
                continue
            pos += 1
            continue
        if in_str:
            if text[pos] == "\\" and pos + 1 < n:
                pos += 2
                continue
            if text[pos] == '"':
                in_str = False
            pos += 1
            continue
        if in_char:
            if text[pos] == "\\" and pos + 1 < n:
                pos += 2
                continue
            if text[pos] == "'":
                in_char = False
            pos += 1
            continue
        if text[pos:pos + 2] == "//":
            in_lc = True
            pos += 2
            continue
        if text[pos:pos + 2] == "/*":
            in_bc = True
            pos += 2
            continue
        if text[pos:pos + 3] == '"""':
            in_triple = True
            pos += 3
            continue
        ch = text[pos]
        if ch == '"':
            in_str = True
        elif ch == "'":
            in_char = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[:idx] + replacement + text[pos + 1:]
        pos += 1
    return None


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "appCtx.resources.getFont(R.font.inter_regular)" in text and "yearly_pdf_page_num" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    replaced = replace_kotlin_function(
        text,
        "    fun exportPdf(context: Context, report: YearlyReportData) {",
        EXPORT_PDF_KT,
    )
    if replaced is None:
        print("  [VIRHE] exportPdf-metodia ei löytynyt: YearlyReportHelper.kt")
        return False
    text = replaced

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
