#!/usr/bin/env python3
# Numeron Vuorovahti - Yhtenäinen väripaletti (UiStyleHelper) + vuosikoosteen siistiminen (patch.py)
#
# 1. UiStyleHelper.kt + 22 muuta Kotlin-tiedostoa + 7 XML-tiedostoa:
#    - Keskittää kaikki sovelluksen värit UiStyleHelper-metodeihin (0 suoraa hex-väriä tai
#      Color.parseColor-kutsua UiStyleHelperin ulkopuolella).
#    - Korvaa kirkkaat neonvihreät/punaiset/oranssit hillityllä pohjoismaisella slate-paletilla,
#      joka sointuu vaalean, tumman ja AMOLED-teeman sekä kaikkien 10 vuorovärin kanssa.
#    - Päivittää myös demo- ja menneiden merkintöjen hakupalkkien taustavärit MainActivityssa.
# 2. Vuosikoosteen siistiminen (`YearlyReportHelper.kt`, `values/strings.xml`, `values-fi/strings.xml`):
#    - Poistaa kaikkien yksittäisten työvuorojen luetteloinnin CSV- ja PDF-vienneistä.
#    - Poistaa maininnan verotuksesta vuosikoosteen toimipisteotsikosta (`Toimipisteet` / `Work units`).
#    - Poistaa `(CSV/PDF)`-liitteen kalenterin toimintovalikon otsikosta (`Vuosi- ja työmatkakooste` /
#      `Yearly & commute report`).
#    - Poistaa tarpeettomiksi jääneet `yearly_csv_shifts_header`- ja `yearly_pdf_shifts_header`-merkkijonot.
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


def apply_replacements(path: Path, replacements: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


UISTYLE_PALETTE_BLOCK = r'''    // === Pinnat ===
    fun bgHex(context: Context): String = pickSurface(context, "#E8EEF5", "#000000", "#0B111A")
    fun barHex(context: Context): String = pickSurface(context, "#FFFFFF", "#000000", "#090E16")
    fun cardHex(context: Context): String = pickSurface(context, "#FFFFFF", "#0C1017", "#141E2C")
    fun cardAltHex(context: Context): String = pickSurface(context, "#F1F5F9", "#06080C", "#0F1722")
    fun headerCellHex(context: Context): String = pickSurface(context, "#E2E8F0", "#141B26", "#1C2838")
    fun weekendHeaderHex(context: Context): String = pickSurface(context, "#E0ECFF", "#0D141F", "#162232")
    fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#2B3B52", "#334763")
    fun hairlineHex(context: Context): String = pickSurface(context, "#280F172A", "#26FFFFFF", "#28FFFFFF")
    fun gridDividerHex(context: Context): String = pickSurface(context, "#1A0F172A", "#1CFFFFFF", "#1EFFFFFF")
    fun weekendCellHex(context: Context): String = pickSurface(context, "#EDF4FF", "#070B11", "#111A27")
    fun pastCellHex(context: Context): String = pickSurface(context, "#F1F5F9", "#030508", "#0C131D")
    fun pastWeekendCellHex(context: Context): String = pickSurface(context, "#E8F0FC", "#05080D", "#0E1621")
    fun otherMonthCellHex(context: Context): String = pickSurface(context, "#E9EEF5", "#020305", "#090F17")
    fun periodBarStartHex(context: Context): String = pickSurface(context, "#E2EEF7", "#0E1622", "#152233")
    fun periodBarMidHex(context: Context): String = pickSurface(context, "#E8EEF5", "#080D14", "#101A28")
    fun holidayCellHex(context: Context): String = pickSurface(context, "#F7ECEC", "#160C10", "#1D151C")
    fun todayCellHex(context: Context): String = pickSurface(context, "#E3EFF8", "#0D1928", "#142538")
    fun heroStartHex(context: Context): String = pickSurface(context, "#E6F0F8", "#101722", "#172436")
    fun heroEndHex(context: Context): String = pickSurface(context, "#EBF3F1", "#090C12", "#111B26")

    // === Tekstit & korostus (hillitty pohjoismainen slate-paletti) ===
    fun textPrimaryHex(context: Context): String = if (isLight(context)) "#0F172A" else "#F1F5F9"
    fun textStrongHex(context: Context): String = if (isLight(context)) "#0F172A" else "#FFFFFF"
    fun textSoftHex(context: Context): String = if (isLight(context)) "#1E293B" else "#E2E8F0"
    fun textSecondaryHex(context: Context): String = if (isLight(context)) "#334155" else "#CBD5E1"
    fun textMutedHex(context: Context): String = if (isLight(context)) "#64748B" else "#94A3B8"
    fun textHintHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"
    fun onAccentTextHex(): String = "#FFFFFF"
    fun transparentHex(): String = "#00000000"

    fun accentHex(context: Context): String = if (isLight(context)) "#256B9A" else "#5CA4D6"
    fun accentSoftHex(context: Context): String = if (isLight(context)) "#1F5A82" else "#85BBE0"
    fun accentAltHex(context: Context): String = if (isLight(context)) "#A6762C" else "#CFA054"

    fun weekendTextHex(context: Context): String = if (isLight(context)) "#33629C" else "#8EB4DE"
    fun holidayTextHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#D48A8A"
    fun holidaySubTextHex(context: Context): String = if (isLight(context)) "#8A4141" else "#DEB0B0"
    fun otherMonthTextHex(context: Context): String = if (isLight(context)) "#94A3B8" else "#64748B"
    fun otherMonthWeekendTextHex(context: Context): String = if (isLight(context)) "#93B0D6" else "#556B85"
    fun otherMonthHolidayTextHex(context: Context): String = if (isLight(context)) "#C99DA0" else "#855359"
    fun todayCircleTextHex(context: Context): String = if (isLight(context)) "#FFFFFF" else "#09101A"
    fun sheetHandleHex(context: Context): String = if (isLight(context)) "#260F172A" else "#38FFFFFF"
    fun rippleAccentHex(context: Context): String = if (isLight(context)) "#22256B9A" else "#2A5CA4D6"
    fun whiteRippleHex(): String = "#38FFFFFF"
    fun subtleWhiteStrokeHex(): String = "#26FFFFFF"
    fun positiveRippleHex(context: Context): String = if (isLight(context)) "#262D6F56" else "#3363A689"
    fun negativeRippleHex(context: Context): String = if (isLight(context)) "#269E4B4B" else "#33C47A7A"
    fun neutralRippleHex(context: Context): String = if (isLight(context)) "#2064748B" else "#2294A3B8"

    // === Tilapillerit (Triple: bgHex, borderHex, textHex) ===
    fun positiveColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#E4F0EA", "#9CC4B0", "#246148")
        else Triple("#132620", "#445A9E80", "#7AB89B")

    fun negativeColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F5E6E6", "#D4A5A5", "#8F4242")
        else Triple("#2C191E", "#44C47A7A", "#D48A8A")

    fun warningColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F6EFE0", "#D8BE86", "#8F6524")
        else Triple("#2B2214", "#55C79A4B", "#E2C78E")

    fun warningIconHex(context: Context): String =
        if (isLight(context)) "#A6762C" else "#CFA054"

    fun commentColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#F5F0DF", "#D6C285", "#785D22")
        else Triple("#272115", "#55C7A552", "#E5D29A")

    fun requestColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#EFEAF7", "#BFAEDB", "#5E4785")
        else Triple("#251E36", "#558E74B8", "#CEC0E6")

    fun infoColors(context: Context): Triple<String, String, String> =
        if (isLight(context)) Triple("#E4EFF7", "#97BED9", "#225D85")
        else Triple("#162638", "#555CA4D6", "#8DC2E6")

    fun positiveTextHex(context: Context): String = if (isLight(context)) "#246148" else "#7AB89B"
    fun negativeTextHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#D48A8A"
    fun positiveAccentHex(context: Context): String = if (isLight(context)) "#2D6F56" else "#63A689"
    fun negativeAccentHex(context: Context): String = if (isLight(context)) "#9E4B4B" else "#C97878"
    fun warningAccentHex(context: Context): String = if (isLight(context)) "#A6762C" else "#CFA054"
    fun compensationDotHex(context: Context): String = if (isLight(context)) "#2E786E" else "#5EA398"
    fun commentDotHex(context: Context): String = warningAccentHex(context)
    fun otherLocationStrokeHex(context: Context): String = warningAccentHex(context)

    // === Painikegradientit & semanttiset napit ===
    fun primaryButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#2B74A6" to "#1E5C87" else "#2F7AA8" to "#225F88"

    fun fabGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#317DB0" to "#215E8A" else "#3380B2" to "#23628E"

    fun positiveButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#2D6F56" to "#225944" else "#2E7359" to "#235B46"

    fun negativeButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#9E4B4B" to "#823B3B" else "#9A4A4A" to "#7E3B3B"

    fun warningButtonGradient(context: Context): Pair<String, String> =
        if (isLight(context)) "#B07D32" to "#8F6324" else "#A8772E" to "#875D21"

    fun primaryButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = primaryButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun positiveButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = positiveButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun negativeButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = negativeButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun warningButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (s, e) = warningButtonGradient(context)
        return rippleGradientRoundedBg(context, s, e, radiusDp)
    }

    fun dangerOutlineButtonBg(context: Context, radiusDp: Float = 12f): Drawable {
        val (negBg, negBd, _) = negativeColors(context)
        return rippleHairlineBg(context, negBg, radiusDp, negativeRippleHex(context), negBd)
    }

    fun fabStrokeHex(context: Context): String = if (isAmoled(context)) "#44FFFFFF" else "#26FFFFFF"
    fun fabSpotShadowHex(context: Context): String = if (isLight(context)) "#66256B9A" else "#99256B9A"
    fun fabAmbientShadowHex(context: Context): String = if (isLight(context)) "#33256B9A" else "#4D256B9A"

    // === Kalenteri-, haku-, lisä- ja bannerivärit ===
    fun allowanceEveningDotHex(context: Context): String = warningAccentHex(context)
    fun allowanceNightDotHex(context: Context): String = if (isLight(context)) "#6D5494" else "#9D84C2"
    fun allowanceSaturdayDotHex(context: Context): String = accentHex(context)
    fun allowanceSundayDotHex(context: Context): String = negativeAccentHex(context)

    fun requestStatusAccentHex(context: Context, statusCode: Int): String = when (statusCode) {
        50 -> positiveAccentHex(context)
        40 -> warningAccentHex(context)
        80 -> negativeAccentHex(context)
        else -> accentHex(context)
    }

    fun vacationBadgeBgHex(context: Context): String = if (isLight(context)) "#2C6E56" else "#27634E"
    fun sickBadgeBgHex(context: Context): String = if (isLight(context)) "#8A4141" else "#7E3A3E"
    fun sickPlannedCellBgHex(context: Context): String = if (isLight(context)) "#F5E6E6" else "#663136"
    fun sickPlannedCellBorderHex(context: Context): String = if (isLight(context)) "#D4A5A5" else "#55C47A7A"
    fun sickSubTextHex(): String = "#E8C5C5"
    fun otherAbsenceBadgeBgHex(context: Context): String = if (isLight(context)) "#475569" else "#364457"
    fun otherAbsenceBadgeFgHex(): String = "#F1F5F9"
    fun darkBadgeTextHex(): String = "#0B111A"

    fun demoBannerHex(context: Context): String = if (isLight(context)) "#9E6E2B" else "#8E6225"
    fun pastFetchBannerHex(context: Context): String = if (isAmoled(context)) "#1F5478" else "#26658E"
    fun activeChipBgHex(context: Context): String = if (isLight(context)) "#256B9A" else "#2A6F9C"
    fun syncActionButtonColors(context: Context): Triple<String, String, String> =
        Triple(activeChipBgHex(context), accentHex(context), onAccentTextHex())
    fun updateBannerButtonColors(context: Context): Triple<String, String, String> =
        Triple(demoBannerHex(context), warningIconHex(context), onAccentTextHex())
    fun notificationStampAccentHex(isEnding: Boolean): String = if (isEnding) "#A85D32" else "#2D6F56"

    // === Kytkimet & värivalitsinpallukat ===
    fun switchThumbOffHex(context: Context): String = if (isLight(context)) "#FFFFFF" else "#94A3B8"
    fun switchTrackOnHex(context: Context): String = if (isLight(context)) "#B8D6EA" else "#23415C"
    fun switchTrackOffHex(context: Context): String = if (isLight(context)) "#CBD5E1" else "#233040"
    fun dotActiveStrokeHex(context: Context): String = if (isLight(context)) "#0F172A" else "#FFFFFF"
    fun dotIdleStrokeHex(context: Context): String = if (isLight(context)) "#330F172A" else "#33FFFFFF"
    fun calendarDotStrokeHex(context: Context): String = if (isLight(context)) "#260F172A" else "#33FFFFFF"

    // === Vuosikoosteen kaaviot & PDF-tuloste ===
    fun unitChartPalette(context: Context): IntArray {
        val hexes = if (isLight(context)) {
            arrayOf("#3B6E9C", "#2F7E74", "#B08338", "#755A99", "#A85562", "#56657A")
        } else {
            arrayOf("#5B8FB8", "#4D9B91", "#C79C52", "#957BB8", "#C47480", "#76879C")
        }
        return IntArray(hexes.size) { parseColorCached(hexes[it]) }
    }

    data class PdfPrintColors(
        val title: Int,
        val subtitle: Int,
        val section: Int,
        val body: Int,
        val bold: Int,
        val line: Int
    )

    fun pdfPrintColors(): PdfPrintColors = PdfPrintColors(
        title = parseColorCached("#0F172A"),
        subtitle = parseColorCached("#475569"),
        section = parseColorCached("#256B9A"),
        body = parseColorCached("#1E293B"),
        bold = parseColorCached("#0F172A"),
        line = parseColorCached("#CBD5E1")
    )'''


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun primaryButtonGradient(" not in text:
        pat = re.compile(
            r'    // === Pinnat ===[\s\S]*?    fun negativeTextHex\(context: Context\): String = [^\n]+'
        )
        if not pat.search(text):
            print("  [VIRHE] Pinnat/tilavärit-ankkuria ei löytynyt: UiStyleHelper.kt")
            return False
        text = pat.sub(lambda _m: UISTYLE_PALETTE_BLOCK, text, count=1)

    reps = [
        (
            '        rippleHex: String = "#44FFFFFF",\n        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,\n        strokeHex: String? = "#26FFFFFF"',
            '        rippleHex: String = whiteRippleHex(),\n        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,\n        strokeHex: String? = subtleWhiteStrokeHex()',
        ),
        (
            '        private val indicatorView = View(context).apply {\n            background = gradientRoundedBg(\n                context = context,\n                startHex = "#2090D8",\n                endHex = "#1675B5",\n                radiusDp = 9f,\n                orientation = GradientDrawable.Orientation.TOP_BOTTOM,\n                strokeHex = null\n            )\n            visibility = View.INVISIBLE\n        }',
            '        private val indicatorView = View(context).apply {\n            val (gStart, gEnd) = primaryButtonGradient(context)\n            background = gradientRoundedBg(\n                context = context,\n                startHex = gStart,\n                endHex = gEnd,\n                radiusDp = 9f,\n                orientation = GradientDrawable.Orientation.TOP_BOTTOM,\n                strokeHex = null\n            )\n            visibility = View.INVISIBLE\n        }',
        ),
        (
            '            ConfirmStyle.DANGER -> "#B84A4A" to "#993A3A"\n            ConfirmStyle.WARNING -> "#D97706" to "#B45309"\n            ConfirmStyle.ACCENT -> "#2090D8" to "#1675B5"',
            '            ConfirmStyle.DANGER -> negativeButtonGradient(context)\n            ConfirmStyle.WARNING -> warningButtonGradient(context)\n            ConfirmStyle.ACCENT -> primaryButtonGradient(context)',
        ),
    ]
    for old, new in reps:
        if old in text:
            text = text.replace(old, new)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "bannerDemoMode.setBackgroundColor(" not in text:
        anchor = '        bottomNavDividerView?.setBackgroundColor(divider)\n        bottomNavBarView?.setBackgroundColor(bar)'
        rep = (
            anchor
            + '\n        bannerDemoMode.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.demoBannerHex(this)))'
            + '\n        bannerPastFetch.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.pastFetchBannerHex(this)))'
        )
        if anchor in text:
            text = text.replace(anchor, rep, 1)

    old_btn = (
        '                setTextColor(UiStyleHelper.parseColorCached("#FFFFFF"))\n'
        '                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)\n'
        '                setTypeface(typeface, Typeface.BOLD)\n'
        '                background = UiStyleHelper.rippleHairlineBg(this@MainActivity, accentHex, 12f, rippleHex = "#44FFFFFF", strokeHex = null)'
    )
    new_btn = (
        '                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.onAccentTextHex()))\n'
        '                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)\n'
        '                setTypeface(typeface, Typeface.BOLD)\n'
        '                background = UiStyleHelper.primaryButtonBg(this@MainActivity, 12f)'
    )
    if old_btn in text:
        text = text.replace(old_btn, new_btn)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_yearly_report(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_pal = """    private val UNIT_CHART_PALETTE = intArrayOf(
        Color.parseColor("#2563EB"),
        Color.parseColor("#0D9488"),
        Color.parseColor("#D97706"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#E11D48"),
        Color.parseColor("#475569")
    )"""
    if old_pal in text:
        text = text.replace(old_pal, "", 1)

    if "val unitChartPalette =" not in text:
        anchor_u = '                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)'
        if anchor_u in text:
            text = text.replace(
                anchor_u,
                '                val unitChartPalette = UiStyleHelper.unitChartPalette(context)\n' + anchor_u,
                1,
            )

    reps = [
        ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)', 'UiStyleHelper.primaryButtonBg(context, 10f)'),
        ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
        ('UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)', 'UiStyleHelper.positiveButtonBg(context, 12f)'),
        ('UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size]', 'unitChartPalette[idx % unitChartPalette.size]'),
        (
            """                sb.appendLine()
                sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_shifts_header))
                for (r in report.rows) {
                    val hStr = PeriodBalanceManager.formatHoursDecimal(r.durationMinutes, en)
                    sb.appendLine(
                        "${r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)};${r.startText};${r.endText};$hStr;${csvEscape(r.shiftType)};${csvEscape(r.unitName)};${csvEscape(r.note)}"
                    )
                }
""",
            "",
        ),
        (
            """                    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
                    }""",
            """                    val pdfColors = UiStyleHelper.pdfPrintColors()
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
                    }""",
        ),
        (
            """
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
""",
            "",
        ),
    ]
    for old, new in reps:
        if old in text:
            text = text.replace(old, new)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def patch_strings_xml(path: Path, updates: dict[str, str], removals: list[str], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for key, val in updates.items():
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(key)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        line = f'    <string name="{key}">{val}</string>'
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
    for key in removals:
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(key)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
        text = pat.sub("", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    if patch_ui_style_helper(pkg / "UiStyleHelper.kt"):
        changed += 1
    if patch_main_activity(pkg / "MainActivity.kt"):
        changed += 1
    if patch_yearly_report(pkg / "YearlyReportHelper.kt"):
        changed += 1

    kt_specs: list[tuple[str, list[tuple[str, str]]]] = [
        ("CalendarChangeTracker.kt", [
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 10f)'),
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)', 'UiStyleHelper.positiveButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
        ]),
        ("DayExtrasDialogs.kt", [
            ('badgeColorHex = "#F59E0B"', 'badgeColorHex = UiStyleHelper.commentDotHex(context)'),
            ('badgeColorHex = "#10B981"', 'badgeColorHex = UiStyleHelper.compensationDotHex(context)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)', 'UiStyleHelper.primaryButtonBg(context, 10f)'),
        ]),
        ("NativeBulletinsSheet.kt", [
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 12f)'),
        ]),
        ("NativeRequestsFormSheet.kt", [
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 12f)'),
        ]),
        ("NativeRequestsView.kt", [
            ('UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 22)', 'UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, UiStyleHelper.onAccentTextHex(), 22)'),
            ('background = UiStyleHelper.rippleGradientRoundedBg(context, "#259CE8", "#1368A3", 99f)', 'val (fabStart, fabEnd) = UiStyleHelper.fabGradient(context)\n            background = UiStyleHelper.rippleGradientRoundedBg(context, fabStart, fabEnd, 99f)'),
            ('outlineSpotShadowColor = UiStyleHelper.parseColorCached("#990284C7")', 'outlineSpotShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabSpotShadowHex(context))'),
            ('outlineAmbientShadowColor = UiStyleHelper.parseColorCached("#550284C7")', 'outlineAmbientShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabAmbientShadowHex(context))'),
            (
                """        val isAmoled = UiStyleHelper.isAmoled(context)
        val isLight = UiStyleHelper.isLight(context)
        val fabStrokeHex = if (isAmoled) "#55FFFFFF" else "#26FFFFFF"
        btnAdd.background = UiStyleHelper.rippleGradientRoundedBg(
            context = context,
            startHex = "#259CE8",
            endHex = "#1368A3",
            radiusDp = 99f,
            strokeHex = fabStrokeHex
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            btnAdd.outlineSpotShadowColor = UiStyleHelper.parseColorCached(
                if (isLight) "#990284C7" else "#CC0284C7"
            )
            btnAdd.outlineAmbientShadowColor = UiStyleHelper.parseColorCached(
                if (isLight) "#550284C7" else "#660284C7"
            )
        }""",
                """        val (fabStartHex, fabEndHex) = UiStyleHelper.fabGradient(context)
        btnAdd.background = UiStyleHelper.rippleGradientRoundedBg(
            context = context,
            startHex = fabStartHex,
            endHex = fabEndHex,
            radiusDp = 99f,
            strokeHex = UiStyleHelper.fabStrokeHex(context)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            btnAdd.outlineSpotShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabSpotShadowHex(context))
            btnAdd.outlineAmbientShadowColor = UiStyleHelper.parseColorCached(UiStyleHelper.fabAmbientShadowHex(context))
        }""",
            ),
            ('UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, "#FFFFFF")', 'UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, UiStyleHelper.onAccentTextHex())'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 99f)', 'UiStyleHelper.primaryButtonBg(context, 99f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            (
                """            val barAccentHex = when (item.statusCode) {
                50 -> "#22C55E"
                40 -> "#F59E0B"
                80 -> "#C95B5B"
                else -> accentHex
            }""",
                '            val barAccentHex = UiStyleHelper.requestStatusAccentHex(context, item.statusCode)',
            ),
        ]),
        ("NativeShiftsDialogs.kt", [
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 10f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)', 'UiStyleHelper.primaryButtonBg(context, 10f)'),
        ]),
        ("NativeShiftsGridRenderer.kt", [
            ('val commentDotColor = UiStyleHelper.parseColorCached("#F59E0B")', 'val commentDotColor = UiStyleHelper.parseColorCached(UiStyleHelper.commentDotHex(context))'),
            ('val compDotColor = UiStyleHelper.parseColorCached("#10B981")', 'val compDotColor = UiStyleHelper.parseColorCached(UiStyleHelper.compensationDotHex(context))'),
            ('val sickSubTextColor = UiStyleHelper.parseColorCached("#FECACA")', 'val sickSubTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickSubTextHex())'),
            ('val vacBgColor = UiStyleHelper.parseColorCached("#15803D")', 'val vacBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))'),
            ('val sickBgColor = UiStyleHelper.parseColorCached("#993A3A")', 'val sickBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))'),
            ('val otherAbsBgColor = UiStyleHelper.parseColorCached("#334155")', 'val otherAbsBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))'),
            ('val otherAbsFgColor = UiStyleHelper.parseColorCached("#F1F5F9")', 'val otherAbsFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeFgHex())'),
            ('UiStyleHelper.hairlineBg(context, "#853232", 6f, "#66F87171")', 'UiStyleHelper.hairlineBg(context, UiStyleHelper.sickPlannedCellBgHex(context), 6f, UiStyleHelper.sickPlannedCellBorderHex(context))'),
        ]),
        ("NativeShiftsSearchSheet.kt", [
            ('UiStyleHelper.rippleHairlineBg(context, "#1982C4", 99f, "#44FFFFFF", strokeHex = null)', 'UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.activeChipBgHex(context), 99f, UiStyleHelper.whiteRippleHex(), strokeHex = null)'),
            ('badgeHex = if (a.kind == "sick") "#C95B5B" else "#16A34A"', 'badgeHex = if (a.kind == "sick") UiStyleHelper.negativeAccentHex(context) else UiStyleHelper.positiveAccentHex(context)'),
            ('if (matchedParts.isEmpty()) badgeHex = "#38BDF8"', 'if (matchedParts.isEmpty()) badgeHex = UiStyleHelper.accentHex(context)'),
            ('if (matchedParts.isEmpty()) badgeHex = "#F59E0B"', 'if (matchedParts.isEmpty()) badgeHex = UiStyleHelper.commentDotHex(context)'),
            ('if (matchedParts.isEmpty()) badgeHex = "#10B981"', 'if (matchedParts.isEmpty()) badgeHex = UiStyleHelper.compensationDotHex(context)'),
            ('rows.add(SearchRow(s, title, sub, "#22C55E"))', 'rows.add(SearchRow(s, title, sub, UiStyleHelper.positiveAccentHex(context)))'),
            ('val badge = if (firstAbs.kind == "sick") "#C95B5B" else "#16A34A"', 'val badge = if (firstAbs.kind == "sick") UiStyleHelper.negativeAccentHex(context) else UiStyleHelper.positiveAccentHex(context)'),
            (
                """                val badgeHex = when (ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)) {
                    50 -> "#22C55E"
                    40 -> "#F59E0B"
                    80 -> "#C95B5B"
                    else -> accentHex
                }""",
                '                val badgeHex = UiStyleHelper.requestStatusAccentHex(context, ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription))',
            ),
            ('val badge = if (note.isNotEmpty()) "#F59E0B" else "#38BDF8"', 'val badge = if (note.isNotEmpty()) UiStyleHelper.commentDotHex(context) else UiStyleHelper.accentHex(context)'),
            ('rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, "#10B981"))', 'rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, UiStyleHelper.compensationDotHex(context)))'),
        ]),
        ("NativeShiftsView.kt", [
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.parseColorCached("#F59E0B")', 'UiStyleHelper.parseColorCached(UiStyleHelper.otherLocationStrokeHex(context))'),
        ]),
        ("NativeStampFormSheet.kt", [
            ('    val isLight = UiStyleHelper.isLight(context)\n    val sheetAccentHex = if (isEdit) UiStyleHelper.accentHex(context) else (if (isLight) "#16A34A" else "#22C55E")', '    val sheetAccentHex = if (isEdit) UiStyleHelper.accentHex(context) else UiStyleHelper.positiveAccentHex(context)'),
            ('    val greenAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#16A34A" else "#22C55E")\n    val redAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#B84A4A" else "#C95B5B")', '    val greenAccentColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))\n    val redAccentColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeAccentHex(context))'),
            ('background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)', 'background = UiStyleHelper.positiveButtonBg(context, 12f)'),
            (
                """            val targetTitleCol = if (isOut) redAccentColor else greenAccentColor
            val targetStartCol = UiStyleHelper.parseColorCached(if (isOut) "#B84A4A" else "#16A34A")
            val targetEndCol = UiStyleHelper.parseColorCached(if (isOut) "#993A3A" else "#15803D")
            val finalSaveBg = if (isOut) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#B84A4A", "#993A3A", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            }

            dirAccentAnimator?.cancel()
            dirAccentAnimator = null

            if (animate && prevOut != null && prevOut != isOut) {
                val fromTitleCol = stampTitleTv.currentTextColor
                val fromStartCol = UiStyleHelper.parseColorCached(if (prevOut) "#B84A4A" else "#16A34A")
                val fromEndCol = UiStyleHelper.parseColorCached(if (prevOut) "#993A3A" else "#15803D")""",
                """            val (outStartHex, outEndHex) = UiStyleHelper.negativeButtonGradient(context)
            val (inStartHex, inEndHex) = UiStyleHelper.positiveButtonGradient(context)
            val targetTitleCol = if (isOut) redAccentColor else greenAccentColor
            val targetStartCol = UiStyleHelper.parseColorCached(if (isOut) outStartHex else inStartHex)
            val targetEndCol = UiStyleHelper.parseColorCached(if (isOut) outEndHex else inEndHex)
            val finalSaveBg = if (isOut) {
                UiStyleHelper.negativeButtonBg(context, 12f)
            } else {
                UiStyleHelper.positiveButtonBg(context, 12f)
            }

            dirAccentAnimator?.cancel()
            dirAccentAnimator = null

            if (animate && prevOut != null && prevOut != isOut) {
                val fromTitleCol = stampTitleTv.currentTextColor
                val fromStartCol = UiStyleHelper.parseColorCached(if (prevOut) outStartHex else inStartHex)
                val fromEndCol = UiStyleHelper.parseColorCached(if (prevOut) outEndHex else inEndHex)""",
            ),
            ('ColorStateList.valueOf(UiStyleHelper.parseColorCached("#44FFFFFF")),', 'ColorStateList.valueOf(UiStyleHelper.parseColorCached(UiStyleHelper.whiteRippleHex())),'),
            ('UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 12f)'),
        ]),
        ("NativeStampShiftLogic.kt", [
            (
                """    val fillColorHex = when {
        remainingMins < 0L -> "#F59E0B"
        ratio >= 0.85f -> "#22C55E"
        else -> "#38BDF8"
    }""",
                """    val fillColorHex = when {
        remainingMins < 0L -> UiStyleHelper.warningAccentHex(context)
        ratio >= 0.85f -> UiStyleHelper.positiveAccentHex(context)
        else -> UiStyleHelper.accentHex(context)
    }""",
            ),
        ]),
        ("NativeStampView.kt", [
            ('UiStyleHelper.roundedBg(context, UiStyleHelper.borderHex(context), "#00000000", 99f, 0)', 'UiStyleHelper.roundedBg(context, UiStyleHelper.borderHex(context), UiStyleHelper.transparentHex(), 99f, 0)'),
            ('UiStyleHelper.roundedBg(context, cardAlt, "#00000000", 99f, 0)', 'UiStyleHelper.roundedBg(context, cardAlt, UiStyleHelper.transparentHex(), 99f, 0)'),
            (
                """            applyPunchButtonStyle(
                mode = "SETTINGS",
                startColor = UiStyleHelper.parseColorCached("#2090D8"),
                endColor = UiStyleHelper.parseColorCached("#1675B5"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            )""",
                """            val (priStart, priEnd) = UiStyleHelper.primaryButtonGradient(context)
            applyPunchButtonStyle(
                mode = "SETTINGS",
                startColor = UiStyleHelper.parseColorCached(priStart),
                endColor = UiStyleHelper.parseColorCached(priEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.primaryButtonBg(context, 12f)
            )""",
            ),
            ('val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else "#FFFFFF"', 'val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else UiStyleHelper.onAccentTextHex()'),
            (
                """        val isLightTheme = UiStyleHelper.isLight(context)
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = UiStyleHelper.parseColorCached("#B84A4A"),
                endColor = UiStyleHelper.parseColorCached("#993A3A"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#B84A4A", "#993A3A", 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#B84A4A" else "#F87171",
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            applyPunchButtonStyle(
                mode = "DONE",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = "#3322C55E",
                strokeHex = posBorder,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    "#3322C55E",
                    posBorder
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else if (isUnscheduledIn) {
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            applyPunchButtonStyle(
                mode = "UNSCHEDULED_IN",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = "#2294A3B8",
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    "#2294A3B8",
                    borderHex
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else {
            applyPunchButtonStyle(
                mode = "IN",
                startColor = UiStyleHelper.parseColorCached("#16A34A"),
                endColor = UiStyleHelper.parseColorCached("#15803D"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",
                strong = true
            )
        }""",
                """        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            val (outStart, outEnd) = UiStyleHelper.negativeButtonGradient(context)
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = UiStyleHelper.parseColorCached(outStart),
                endColor = UiStyleHelper.parseColorCached(outEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.negativeButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.negativeAccentHex(context),
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val posRipple = UiStyleHelper.positiveRippleHex(context)
            applyPunchButtonStyle(
                mode = "DONE",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = posRipple,
                strokeHex = posBorder,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    posRipple,
                    posBorder
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else if (isUnscheduledIn) {
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            val neutRipple = UiStyleHelper.neutralRippleHex(context)
            applyPunchButtonStyle(
                mode = "UNSCHEDULED_IN",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = neutRipple,
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    neutRipple,
                    borderHex
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else {
            val (inStart, inEnd) = UiStyleHelper.positiveButtonGradient(context)
            applyPunchButtonStyle(
                mode = "IN",
                startColor = UiStyleHelper.parseColorCached(inStart),
                endColor = UiStyleHelper.parseColorCached(inEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.positiveButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.positiveAccentHex(context),
                strong = true
            )
        }""",
            ),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
        ]),
        ("QuickStampActivity.kt", [
            ('UiStyleHelper.rippleGradientRoundedBg(this@QuickStampActivity, "#D97706", "#B45309", 12f)', 'UiStyleHelper.warningButtonBg(this@QuickStampActivity, 12f)'),
            (
                """        val barColorHex = when (style) {
            ResultStyle.SUCCESS -> if (UiStyleHelper.isLight(this)) "#16A34A" else "#22C55E"
            ResultStyle.INFO -> UiStyleHelper.accentHex(this)
            ResultStyle.WARNING -> "#F59E0B"
            ResultStyle.ERROR -> "#C95B5B"
        }""",
                """        val barColorHex = when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.positiveAccentHex(this)
            ResultStyle.INFO -> UiStyleHelper.accentHex(this)
            ResultStyle.WARNING -> UiStyleHelper.warningAccentHex(this)
            ResultStyle.ERROR -> UiStyleHelper.negativeAccentHex(this)
        }""",
            ),
            ('cardContainer.animateAccentColor(UiStyleHelper.parseColorCached("#F59E0B"), durationMs = 260L)', 'cardContainer.animateAccentColor(UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(this)), durationMs = 260L)'),
        ]),
        ("QuickStampOverlayViews.kt", [
            (
                """    private var resultFillColor: Int = UiStyleHelper.parseColorCached("#102C24")
    private var resultStrokeColor: Int = UiStyleHelper.parseColorCached("#22C55E")
    private var resultIconColor: Int = UiStyleHelper.parseColorCached("#4ADE80")""",
                """    private var resultFillColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveColors(context).first)
    private var resultStrokeColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
    private var resultIconColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))""",
            ),
        ]),
        ("ScheduleShareHelper.kt", [
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('val otherLocStrokeColor = UiStyleHelper.parseColorCached("#F59E0B")', 'val otherLocStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherLocationStrokeHex(context))'),
            ('val darkBadgeTextColor = UiStyleHelper.parseColorCached("#0B111A")', 'val darkBadgeTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.darkBadgeTextHex())'),
            ('val vacBgColor = UiStyleHelper.parseColorCached("#15803D")', 'val vacBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))'),
            ('val sickBgColor = UiStyleHelper.parseColorCached("#993A3A")', 'val sickBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))'),
            ('val otherAbsBgColor = UiStyleHelper.parseColorCached("#334155")', 'val otherAbsBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))'),
        ]),
        ("SettingsCalendarTabBuilder.kt", [
            ('ui.styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")', 'val (sBg, sBd, sFg) = UiStyleHelper.syncActionButtonColors(context)\n            ui.styleButton(this, sBg, sBd, sFg)'),
        ]),
        ("SettingsDialogComponents.kt", [
            ('UiStyleHelper.parseColorCached(if (isLight) "#FFFFFF" else "#94A3B8")', 'UiStyleHelper.parseColorCached(UiStyleHelper.switchThumbOffHex(context))'),
            ('UiStyleHelper.parseColorCached(if (isLight) "#BAE6FD" else "#1E3A5F"),', 'UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOnHex(context)),'),
            ('UiStyleHelper.parseColorCached(if (isLight) "#CBD5E1" else "#233040")', 'UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOffHex(context))'),
            ('val dotActiveStrokeColor = if (isLight) UiStyleHelper.parseColorCached("#0F172A") else Color.WHITE', 'val dotActiveStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.dotActiveStrokeHex(context))'),
            ('val dotIdleStrokeColor = UiStyleHelper.parseColorCached(if (isLight) "#330F172A" else "#33FFFFFF")', 'val dotIdleStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.dotIdleStrokeHex(context))'),
            ('val stroke = UiStyleHelper.parseColorCached(if (isLight) "#260F172A" else "#33FFFFFF")', 'val stroke = UiStyleHelper.parseColorCached(UiStyleHelper.calendarDotStrokeHex(context))'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleHairlineBg(context, themeNegBg, 12f, "#33F87171", themeNegBd)', 'UiStyleHelper.dangerOutlineButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)', 'UiStyleHelper.positiveButtonBg(context, 12f)'),
        ]),
        ("SettingsDialogHelper.kt", [
            ('ui.styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")', 'val (uBg, uBd, uFg) = UiStyleHelper.updateBannerButtonColors(context)\n            ui.styleButton(this, uBg, uBd, uFg)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
        ]),
        ("ShiftReminderReceiver.kt", [
            ('val accentColor = UiStyleHelper.parseColorCached(if (isEnding) "#EA580C" else "#16A34A")', 'val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.notificationStampAccentHex(isEnding))'),
        ]),
        ("ShiftSummaryCardsHelper.kt", [
            ('addRow(DemoModeHelper.str(context, R.string.ui_01a2b3ff), summary.eveningMinutes, "#F59E0B", euroEst?.eveningEuros)', 'addRow(DemoModeHelper.str(context, R.string.ui_01a2b3ff), summary.eveningMinutes, UiStyleHelper.allowanceEveningDotHex(context), euroEst?.eveningEuros)'),
            ('addRow(DemoModeHelper.str(context, R.string.ui_b9dc9dcb), summary.nightMinutes, "#A855F7", euroEst?.nightEuros)', 'addRow(DemoModeHelper.str(context, R.string.ui_b9dc9dcb), summary.nightMinutes, UiStyleHelper.allowanceNightDotHex(context), euroEst?.nightEuros)'),
            ('addRow(DemoModeHelper.str(context, R.string.ui_1ae30146), summary.saturdayMinutes, "#38BDF8", euroEst?.saturdayEuros)', 'addRow(DemoModeHelper.str(context, R.string.ui_1ae30146), summary.saturdayMinutes, UiStyleHelper.allowanceSaturdayDotHex(context), euroEst?.saturdayEuros)'),
            ('addRow(DemoModeHelper.str(context, R.string.ui_3faf5537), summary.sundayMinutes, "#F87171", euroEst?.sundayEuros)', 'addRow(DemoModeHelper.str(context, R.string.ui_3faf5537), summary.sundayMinutes, UiStyleHelper.allowanceSundayDotHex(context), euroEst?.sundayEuros)'),
            ('setColor(UiStyleHelper.parseColorCached("#10B981"))', 'setColor(UiStyleHelper.parseColorCached(UiStyleHelper.compensationDotHex(context)))'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)', 'UiStyleHelper.primaryButtonBg(context, 12f)'),
            ('UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)', 'UiStyleHelper.primaryButtonBg(context, 10f)'),
        ]),
    ]

    for fname, reps in kt_specs:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if apply_replacements(p, reps, fname):
            changed += 1

    xml_specs: list[tuple[str, list[tuple[str, str]]]] = [
        ("drawable/bg_notif_btn_in.xml", [('"#16A34A"', '"#2D6F56"')]),
        ("drawable/bg_notif_btn_out.xml", [('"#B84A4A"', '"#9E4B4B"')]),
        ("drawable/nav_btn_active.xml", [('"#3338BDF8"', '"#335CA4D6"'), ('"#2638BDF8"', '"#265CA4D6"')]),
        ("drawable/nav_btn_active_light.xml", [('"#260284C7"', '"#26256B9A"'), ('"#1E0284C7"', '"#1E256B9A"')]),
        ("drawable/nav_btn_inactive.xml", [('"#2238BDF8"', '"#225CA4D6"')]),
        ("layout/activity_main.xml", [
            ('android:background="#D97706"', 'android:background="#8E6225"'),
            ('android:background="#1982C4"', 'android:background="#26658E"'),
            ('android:drawableTint="#38BDF8"', 'android:drawableTint="#5CA4D6"'),
        ]),
        ("layout/widget_shift_info.xml", [
            ('android:background="#38BDF8"', 'android:background="#5CA4D6"'),
            ('android:textColor="#38BDF8"', 'android:textColor="#5CA4D6"'),
        ]),
    ]

    for rel, reps in xml_specs:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] XML-tiedostoa ei löytynyt: {rel}")
            return 1
        if apply_replacements(p, reps, rel):
            changed += 1

    removed_keys = ["yearly_csv_shifts_header", "yearly_pdf_shifts_header"]
    if patch_strings_xml(
        res / "values/strings.xml",
        {
            "yearly_menu_action": "Yearly &amp; commute report",
            "yearly_units_header": "Work units",
        },
        removed_keys,
        "values/strings.xml",
    ):
        changed += 1

    if patch_strings_xml(
        res / "values-fi/strings.xml",
        {
            "yearly_menu_action": "Vuosi- ja työmatkakooste",
            "yearly_units_header": "Toimipisteet",
        },
        removed_keys,
        "values-fi/strings.xml",
    ):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
