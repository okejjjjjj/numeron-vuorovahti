#!/usr/bin/env python3
# Numeron Vuorovahti - Yövuoron 2-rivinen kellonaikanäyttö & Vuosikoosteen kaaviot (patch.py)
#
# 1. NativeShiftsGridRenderer.kt:
#    - Näyttää yövuoropalkin kellonajat 2 rivillä (`21:00\n7:00`) aamu- ja iltavuorojen tapaan,
#      jolloin molemmat kellonajat mahtuvat kokonaan näkyviin eivätkä katkea (`21:00 ...`).
#    - Viikonvaihteen puolikkaissa paloissa teksti näytetään 2 rivillä (`21:00\n→` sunnuntaina ja
#      `→\n7:00` maanantaina) tiiviimmällä `1dp` vaakapaddingilla.
# 2. YearlyReportHelper.kt:
#    - Lisää työvuorojakaumaan natiivin donitsikaavion (DonutChartView), joka käyttää suoraan
#      käyttäjän omia vuorovärejä (`color_morning_rgb`, `color_evening_rgb`, `color_night_rgb`),
#      sekä selitteen vuoromäärineen ja prosentteineen.
#    - Lisää toimipisteiden kohdalle vaakasuoran pinotun osuuspalkin (StackedBarView) sekä
#      väripallukat ja prosenttiosuudet jokaiselle toimipisteelle.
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


CHARTS_CODE = r'''    private class DonutChartView(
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

    private val UNIT_CHART_PALETTE = intArrayOf(
        Color.parseColor("#2563EB"),
        Color.parseColor("#0D9488"),
        Color.parseColor("#D97706"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#E11D48"),
        Color.parseColor("#475569")
    )
'''

SHIFT_DONUT_BLOCK = r'''            if (report.totalShifts > 0) {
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
'''

UNITS_BOX_NEW = r'''                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(8))
                }
                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                val unitSegments = report.units.mapIndexed { idx, u ->
                    UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size] to u.totalMinutes.toFloat()
                }
                unitsBox.addView(
                    StackedBarView(context, unitSegments),
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply { bottomMargin = dp(9) }
                )
                for ((idx, u) in report.units.withIndex()) {
                    val uColor = UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size]
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val uPct = Math.round((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f)
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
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
                            text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(row)
                }'''


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if 'label = "$prefix${sh.startText}\\n${sh.endText}"' in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    replacements = [
        ('label = "$prefix→ ${prevSh.endText}",', 'label = "$prefix→\\n${prevSh.endText}",'),
        ('label = "$prefix${sh.startText} → ${sh.endText}",', 'label = "$prefix${sh.startText}\\n${sh.endText}",'),
        ('label = "$prefix${sh.startText} →",', 'label = "$prefix${sh.startText}\\n→",'),
        (
            """                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 8.5f else 9.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) dp(2) else dp(3), dp(3), if (isHalfSegment) dp(2) else dp(3), dp(3))""",
            """                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 8.5f else 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(1).toFloat(), 1f)
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) dp(1) else dp(2), dp(3), if (isHalfSegment) dp(1) else dp(2), dp(3))""",
        ),
    ]

    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private class DonutChartView(" in text and "private class StackedBarView(" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    for imp in [
        "android.graphics.Canvas",
        "android.graphics.Path",
        "android.graphics.RectF",
        "android.graphics.drawable.GradientDrawable",
        "android.view.View",
    ]:
        text = ensure_import(text, imp)

    # 1. Insert DonutChartView, StackedBarView & UNIT_CHART_PALETTE before `object YearlyReportHelper` closing or before showDialog
    anchor_charts = "    @Volatile\n    private var isExporting: Boolean = false"
    if anchor_charts not in text:
        anchor_charts = "    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {"
    if anchor_charts not in text:
        print("  [VIRHE] charts-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(anchor_charts, CHARTS_CODE + "\n" + anchor_charts, 1)

    # 2. Insert Shift distribution Donut chart right after summaryBox
    summary_anchor = '            contentHost.addView(summaryBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })'
    if summary_anchor not in text:
        print("  [VIRHE] summaryBox-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(summary_anchor, summary_anchor + "\n\n" + SHIFT_DONUT_BLOCK, 1)

    # 3. Replace unitsBox block with StackedBarView + colored dots & percentages
    old_units = """                val unitsBox = LinearLayout(context).apply {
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
                }"""

    if old_units not in text:
        print("  [VIRHE] unitsBox-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_units, UNITS_BOX_NEW, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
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
