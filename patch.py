#!/usr/bin/env python3
# Numeron Vuorovahti - Optimointi Osa 2/3: Suorituskyky, taustasäikeen levy-IO & välimuistit (patch.py)
#
# 1. YearlyReportHelper.kt:
#    - Siirtää `computeReport()`-, `exportCsv()`- ja `exportPdf()`-ajot pois UI-säikeeltä
#      `AppCoroutines.launchIo` + `withContext(Dispatchers.Main)` -rakenteeseen.
#    - Näyttää latausindikaattorin vuosikoostetta laskettaessa ja estää päällekkäiset viennit.
# 2. SettingsBackupManager.kt & MainActivity.kt:
#    - Siirtää varmuuskopion JSON-viennin (`exportAndShareBackup`) ja tuonnin (`backupImportLauncher`)
#      pois UI-säikeeltä taustasäikeeseen.
#    - Invalidoi palkkahistorian muistivälimuistin (`ShiftAllowanceHelper.invalidateSalaryCache()`)
#      varmuuskopion palautuksen jälkeen.
# 3. DayNotesManager.kt & NativeShiftsView.kt:
#    - Lisää `DayNotesManager.preload(context)`-esilatauksen (kutsutaan taustasäikeessä
#      `PeriodBalanceManager.preload()`-kutsun rinnalla sekä demotilan alussa).
#    - Tekee muistiinpanojen ja kertakorvausten levytallennuksesta asynkronisen UI-säikeeltä
#      kutsuttaessa (`schedulePersistLocked` / `schedulePersistCompLocked`), kuten PeriodBalanceManagerissa.
# 4. ShiftAllowanceHelper.kt:
#    - Lisää lukolla suojatun muistivälimuistin `getSalaryHistory()`-parsinnalle (erillinen
#      demo/oikea-tila) ja `invalidateSalaryCache()`-invalidointimetodin.
#    - Siivoaa turhan `android.content.Context`-FQN:n ja siirtää `org.json.*`-luokat importteihin.
# 5. NativeShiftsGridRenderer.kt:
#    - Alustaa kertakorvauspisteen värin (`compDotColor`) kerran ennen silmukkaa ja käyttää
#      jo alustettua `commentDotColor`-väriä muistiinpanopisteelle.
#    - Yhdistää `applySpanBounds()`-funktion duplikoituneet asemointilohkot yhdeksi
#      `placeOverlayView()`-apuriksi, ohittaa turhat `measure()`/`layout()`-kutsut kun koordinaatit
#      eivät ole muuttuneet, ja poistaa ylimääräisen `row.post { applySpanBounds() }` -tuplakierroksen.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


YEARLY_SHOW_AND_EXPORT = r'''    @Volatile
    private var isExporting: Boolean = false

    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val appCtx = context.applicationContext
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        var selectedYear = initialYear
        var currentReport: YearlyReportData? = null
        var loadSeq = 0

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
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            isEnabled = false
            alpha = 0.55f
        }
        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            isEnabled = false
            alpha = 0.55f
        }

        val scroll = ScrollView(context).apply {
            addView(contentHost)
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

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
                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                for (u in report.units) {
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

        fun renderYear() {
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
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(320)))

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

        dialog.show()
        renderYear()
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
                sb.appendLine()
                sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_shifts_header))
                for (r in report.rows) {
                    val hStr = PeriodBalanceManager.formatHoursDecimal(r.durationMinutes, en)
                    sb.appendLine(
                        "${r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)};${r.startText};${r.endText};$hStr;${csvEscape(r.shiftType)};${csvEscape(r.unitName)};${csvEscape(r.note)}"
                    )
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

                    if (report.rows.isNotEmpty()) {
                        y += 14f
                        ensureSpace(40f)
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_pdf_shifts_header), margin, y, secPaint)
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
'''


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private var isExporting: Boolean = false" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    for imp in [
        "android.app.Activity",
        "android.content.res.ColorStateList",
        "android.widget.ProgressBar",
        "kotlinx.coroutines.Dispatchers",
        "kotlinx.coroutines.withContext",
    ]:
        text = ensure_import(text, imp)

    marker = "    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {"
    idx = text.find(marker)
    if idx < 0:
        print("  [VIRHE] showDialog-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False

    text = text[:idx] + YEARLY_SHOW_AND_EXPORT
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private var isExporting: Boolean = false" in text and "ShiftAllowanceHelper.invalidateSalaryCache()" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    for imp in [
        "android.app.Activity",
        "kotlinx.coroutines.Dispatchers",
        "kotlinx.coroutines.withContext",
    ]:
        text = ensure_import(text, imp)

    old_export_fn = """    fun exportAndShareBackup(context: Context) {
        try {
            val appCtx = context.applicationContext
            val json = buildBackupJson(appCtx)
            val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
            val dateStr = LocalDate.now().toString()
            val outFile = File(outDir, "numeron-vuorovahti-backup-$dateStr.json")
            outFile.writeText(json.toString(2), Charsets.UTF_8)
            ShiftDomainUtils.shareFileViaProvider(
                context = context,
                file = outFile,
                mimeType = "application/json",
                subject = outFile.name,
                chooserTitle = DemoModeHelper.str(context, R.string.backup_export_chooser_title)
            )
        } catch (_: Exception) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.backup_export_failed),
                Toast.LENGTH_LONG
            ).show()
        }
    }"""

    new_export_fn = """    @Volatile
    private var isExporting: Boolean = false

    fun exportAndShareBackup(context: Context) {
        if (isExporting) return
        isExporting = true
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val outFile = try {
                val json = buildBackupJson(appCtx)
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val dateStr = LocalDate.now().toString()
                File(outDir, "numeron-vuorovahti-backup-$dateStr.json").apply {
                    writeText(json.toString(2), Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            DemoModeHelper.str(appCtx, R.string.backup_export_failed),
                            Toast.LENGTH_LONG
                        ).show()
                        return@withContext
                    }
                    ShiftDomainUtils.shareFileViaProvider(
                        context = hostAct ?: appCtx,
                        file = outFile,
                        mimeType = "application/json",
                        subject = outFile.name,
                        chooserTitle = DemoModeHelper.str(appCtx, R.string.backup_export_chooser_title)
                    )
                } catch (_: Exception) {
                    Toast.makeText(
                        appCtx,
                        DemoModeHelper.str(appCtx, R.string.backup_export_failed),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    isExporting = false
                }
            }
        }
    }"""

    if old_export_fn in text:
        text = text.replace(old_export_fn, new_export_fn, 1)

    old_apply = "                editor.apply()\n            }"
    new_apply = "                editor.apply()\n                ShiftAllowanceHelper.invalidateSalaryCache()\n            }"
    if old_apply in text and "ShiftAllowanceHelper.invalidateSalaryCache()" not in text:
        text = text.replace(old_apply, new_apply, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    print("  [OK - jo sovellettu] SettingsBackupManager.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "withContext(Dispatchers.IO) {\n                SettingsBackupManager.importFromUri(" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    old_launcher = """    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val res = SettingsBackupManager.importFromUri(this, uri)
        if (res.success) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this, R.string.backup_import_ok, res.prefsCount, res.notesCount, res.periodsCount),
                Toast.LENGTH_LONG
            ).show()
            val appCtx = applicationContext
            AppCoroutines.launchIo {
                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                ShiftWidgetProvider.updateAllWidgets(appCtx)
                QuickStampTileService.requestTileUpdate(appCtx)
            }
            if (!applyAppThemeColors()) {
                navigateToTab(currentTab)
            }
        } else {
            Toast.makeText(
                this,
                res.errorMessage ?: DemoModeHelper.str(this, R.string.backup_import_invalid),
                Toast.LENGTH_LONG
            ).show()
        }
    }"""

    new_launcher = """    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val appCtx = applicationContext
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                SettingsBackupManager.importFromUri(appCtx, uri)
            }
            if (isFinishing || isDestroyed) return@launch
            if (res.success) {
                Toast.makeText(
                    this@MainActivity,
                    DemoModeHelper.str(this@MainActivity, R.string.backup_import_ok, res.prefsCount, res.notesCount, res.periodsCount),
                    Toast.LENGTH_LONG
                ).show()
                AppCoroutines.launchIo {
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    ShiftWidgetProvider.updateAllWidgets(appCtx)
                    QuickStampTileService.requestTileUpdate(appCtx)
                }
                if (!applyAppThemeColors()) {
                    navigateToTab(currentTab)
                }
            } else {
                Toast.makeText(
                    this@MainActivity,
                    res.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }"""

    if old_launcher in text:
        text = text.replace(old_launcher, new_launcher, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_day_notes_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun preload(context: Context)" in text and "private fun schedulePersistLocked(" in text:
        print("  [OK - jo sovellettu] DayNotesManager.kt")
        return False

    text = ensure_import(text, "android.os.Looper")

    old_persist_pair = """    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
        } catch (_: Exception) {
        }
    }"""

    new_persist_pair = """    fun preload(context: Context) {
        val demo = isDemo(context)
        synchronized(lock) {
            ensureLoadedLocked(context, demo)
            ensureCompLoadedLocked(context, demo)
        }
    }

    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun schedulePersistLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (loadedForDemo == demo) {
                        persistLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistLocked(appCtx, demo)
        }
    }

    private fun schedulePersistCompLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (compLoadedForDemo == demo) {
                        persistCompLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistCompLocked(appCtx, demo)
        }
    }"""

    if old_persist_pair not in text:
        print("  [VIRHE] persistLocked-ankkuria ei löytynyt: DayNotesManager.kt")
        return False

    text = text.replace(old_persist_pair, new_persist_pair, 1)
    text = text.replace("            persistLocked(context, demo)", "            schedulePersistLocked(context, demo)")
    text = text.replace("            persistCompLocked(context, demo)", "            schedulePersistCompLocked(context, demo)")
    text = text.replace("                persistLocked(context, demo)", "                schedulePersistLocked(context, demo)")
    text = text.replace("                persistCompLocked(context, demo)", "                schedulePersistCompLocked(context, demo)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DayNotesManager.kt")
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "DayNotesManager.preload(context)" in text:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")
        return False

    text = text.replace(
        "                        PeriodBalanceManager.preload(context)\n",
        "                        PeriodBalanceManager.preload(context)\n                        DayNotesManager.preload(context)\n",
    )
    text = text.replace(
        "                PeriodBalanceManager.preload(context)\n",
        "                PeriodBalanceManager.preload(context)\n                DayNotesManager.preload(context)\n",
    )
    old_demo_branch = """        if (DemoModeHelper.isDemoEnabled(context)) {
            swipeRefresh.isRefreshing = false"""
    new_demo_branch = """        if (DemoModeHelper.isDemoEnabled(context)) {
            val appCtx = context.applicationContext
            AppCoroutines.launchIo { DayNotesManager.preload(appCtx) }
            swipeRefresh.isRefreshing = false"""
    if old_demo_branch in text:
        text = text.replace(old_demo_branch, new_demo_branch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_shift_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun invalidateSalaryCache()" in text:
        print("  [OK - jo sovellettu] ShiftAllowanceHelper.kt")
        return False

    text = ensure_import(text, "org.json.JSONArray")
    text = ensure_import(text, "org.json.JSONObject")

    text = text.replace(
        "fun formatMinutesAsHoursAndMins(context: android.content.Context, minutes: Int): String {",
        "fun formatMinutesAsHoursAndMins(context: Context, minutes: Int): String {",
        1,
    )
    text = text.replace("org.json.JSONArray(", "JSONArray(")
    text = text.replace("org.json.JSONObject()", "JSONObject()")

    old_clear_demo = """    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)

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
    }"""

    new_clear_demo = """    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)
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
    }"""

    if old_clear_demo not in text:
        print("  [VIRHE] clearDemoSalarySettings-ankkuria ei löytynyt: ShiftAllowanceHelper.kt")
        return False
    text = text.replace(old_clear_demo, new_clear_demo, 1)

    old_get_hist = """    fun getSalaryHistory(context: Context): List<SalaryHistoryEntry> {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)"""
    new_get_hist = """    fun getSalaryHistory(context: Context): List<SalaryHistoryEntry> {
        val demo = DemoModeHelper.isDemoEnabled(context)
        synchronized(salaryCacheLock) {
            val cached = cachedHistoryEntries
            if (cached != null && cachedHistoryDemo == demo) {
                return cached
            }
        }
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)"""
    if old_get_hist in text:
        text = text.replace(old_get_hist, new_get_hist, 1)

    old_ret_hist = """        return list.sortedBy { it.effectiveFrom }
    }"""
    new_ret_hist = """        val sorted = list.sortedBy { it.effectiveFrom }
        synchronized(salaryCacheLock) {
            cachedHistoryDemo = demo
            cachedHistoryEntries = sorted
        }
        return sorted
    }"""
    if old_ret_hist in text:
        text = text.replace(old_ret_hist, new_ret_hist, 1)

    old_save_end = """        editor.apply()
    }

    fun clearSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .apply()
    }"""
    new_save_end = """        editor.apply()
        invalidateSalaryCache()
    }

    fun clearSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .apply()
        invalidateSalaryCache()
    }"""
    if old_save_end in text:
        text = text.replace(old_save_end, new_save_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftAllowanceHelper.kt")
        return True
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun placeOverlayView(" in text and "val compDotColor =" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    old_dot_color = '    val commentDotColor = UiStyleHelper.parseColorCached("#F59E0B")'
    new_dot_color = (
        '    val commentDotColor = UiStyleHelper.parseColorCached("#F59E0B")\n'
        '    val compDotColor = UiStyleHelper.parseColorCached("#10B981")'
    )
    if old_dot_color in text and "val compDotColor =" not in text:
        text = text.replace(old_dot_color, new_dot_color, 1)

    text = text.replace(
        'setColor(UiStyleHelper.parseColorCached("#F59E0B"))',
        'setColor(commentDotColor)',
    )
    text = text.replace(
        'setColor(UiStyleHelper.parseColorCached("#10B981"))',
        'setColor(compDotColor)',
    )

    old_apply = """            val applySpanBounds: () -> Unit = {
                val insetPx = dp(2)
                val halfGapPx = dp(2)
                for ((nSpan, nightTv) in nightSpanBindings) {
                    val startCell = dayCells[nSpan.startOffset] ?: continue
                    val endCell = dayCells[nSpan.endOffset] ?: continue
                    val placeholder = nightPlaceholders[nSpan.startOffset] ?: nightPlaceholders[nSpan.endOffset] ?: continue
                    val leftPx = if (nSpan.startsAtMidpoint) {
                        startCell.left + (startCell.width / 2) + halfGapPx
                    } else {
                        startCell.left + dp(1)
                    }
                    val rightPx = if (nSpan.endsAtMidpoint) {
                        endCell.left + (endCell.width / 2) - halfGapPx
                    } else {
                        endCell.right - dp(1)
                    }
                    val targetW = (rightPx - leftPx).coerceAtLeast(0)
                    val targetH = placeholder.height
                    val topPx = row.top + startCell.top + placeholder.top
                    if (targetW > 0 && targetH > 0) {
                        val lp = nightTv.layoutParams as FrameLayout.LayoutParams
                        val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                        if (changed) {
                            lp.width = targetW
                            lp.height = targetH
                            lp.leftMargin = leftPx
                            lp.topMargin = topPx
                            nightTv.layoutParams = lp
                            nightTv.requestLayout()
                        }
                        nightTv.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                        )
                        nightTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                        if (nightTv.visibility != View.VISIBLE) {
                            nightTv.visibility = View.VISIBLE
                        }
                    }
                }
                for ((span, spanTv, placeholder) in spanBindings) {
                    val startCell = dayCells[span.startOffset] ?: continue
                    val endCell = dayCells[span.endOffset] ?: continue
                    val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx
                    val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx
                    val targetW = (rightPx - leftPx).coerceAtLeast(0)
                    val targetH = placeholder.height
                    val topPx = row.top + startCell.top + placeholder.top
                    if (targetW > 0 && targetH > 0) {
                        val lp = spanTv.layoutParams as FrameLayout.LayoutParams
                        val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                        if (changed) {
                            lp.width = targetW
                            lp.height = targetH
                            lp.leftMargin = leftPx
                            lp.topMargin = topPx
                            spanTv.layoutParams = lp
                            spanTv.requestLayout()
                        }
                        spanTv.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                        )
                        spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                        if (spanTv.visibility != View.VISIBLE) {
                            spanTv.visibility = View.VISIBLE
                        }
                    }
                }
            }
            row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applySpanBounds()
                row.post { applySpanBounds() }
            }"""

    new_apply = """            val applySpanBounds: () -> Unit = {
                if (row.width > 0) {
                    val insetPx = dp(2)
                    val halfGapPx = dp(2)
                    val edgePx = dp(1)

                    fun placeOverlayView(tv: TextView, leftPx: Int, topPx: Int, targetW: Int, targetH: Int) {
                        if (targetW <= 0 || targetH <= 0) return
                        val lp = tv.layoutParams as FrameLayout.LayoutParams
                        val lpChanged = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                        val needsMeasure = lpChanged || tv.visibility != View.VISIBLE ||
                            tv.left != leftPx || tv.top != topPx || tv.width != targetW || tv.height != targetH
                        if (!needsMeasure) return
                        if (lpChanged) {
                            lp.width = targetW
                            lp.height = targetH
                            lp.leftMargin = leftPx
                            lp.topMargin = topPx
                            tv.layoutParams = lp
                        }
                        tv.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                        )
                        tv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                        if (tv.visibility != View.VISIBLE) {
                            tv.visibility = View.VISIBLE
                        }
                    }

                    for ((nSpan, nightTv) in nightSpanBindings) {
                        val startCell = dayCells[nSpan.startOffset] ?: continue
                        val endCell = dayCells[nSpan.endOffset] ?: continue
                        val placeholder = nightPlaceholders[nSpan.startOffset] ?: nightPlaceholders[nSpan.endOffset] ?: continue
                        val leftPx = if (nSpan.startsAtMidpoint) {
                            startCell.left + (startCell.width / 2) + halfGapPx
                        } else {
                            startCell.left + edgePx
                        }
                        val rightPx = if (nSpan.endsAtMidpoint) {
                            endCell.left + (endCell.width / 2) - halfGapPx
                        } else {
                            endCell.right - edgePx
                        }
                        placeOverlayView(
                            tv = nightTv,
                            leftPx = leftPx,
                            topPx = row.top + startCell.top + placeholder.top,
                            targetW = (rightPx - leftPx).coerceAtLeast(0),
                            targetH = placeholder.height
                        )
                    }
                    for ((span, spanTv, placeholder) in spanBindings) {
                        val startCell = dayCells[span.startOffset] ?: continue
                        val endCell = dayCells[span.endOffset] ?: continue
                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx
                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx
                        placeOverlayView(
                            tv = spanTv,
                            leftPx = leftPx,
                            topPx = row.top + startCell.top + placeholder.top,
                            targetW = (rightPx - leftPx).coerceAtLeast(0),
                            targetH = placeholder.height
                        )
                    }
                }
            }
            row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applySpanBounds()
            }"""

    if old_apply not in text:
        print("  [VIRHE] applySpanBounds-ankkuria ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_apply, new_apply, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    tasks = [
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
        ("MainActivity.kt", patch_main_activity),
        ("DayNotesManager.kt", patch_day_notes_manager),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("ShiftAllowanceHelper.kt", patch_shift_allowance_helper),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
    ]
    changed = 0
    for fname, fn in tasks:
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
