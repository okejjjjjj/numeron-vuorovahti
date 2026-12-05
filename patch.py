#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 2: Ison UI-koodin pilkkominen & kaksikielisten tekstien siirto strings.xml:ään (patch.py)
#
# 1. Kolmen suurimman UI-tiedoston pilkkominen:
#    - NativeShiftsGridRenderer.kt (erotettu NativeShiftsView.kt:sta, ~980 riviä)
#    - NativeStampShiftLogic.kt (erotettu NativeStampView.kt:sta, ~500 riviä)
#    - SettingsAboutTabBuilder.kt (erotettu SettingsDialogHelper.kt:sta, ~150 riviä)
#
# 2. Kaksikielisten tekstien siirto Android-resursseihin (values/strings.xml & values-fi/strings.xml):
#    - Siirtää kaikkien keskeisten UI-luokkien staattiset `if (en) "..." else "..."` -tekstit
#      keskitettyihin `res/values/strings.xml` (EN) ja `res/values-fi/strings.xml` (FI) -tiedostoihin
#      ja kutsuu niitä `DemoModeHelper.str(context, R.string.ui_...)` -apurin kautta.
#    - Säilyttää kaikki Osa 1:n resurssiavaimet ja demotilan dynaamisen kielenvaihdon.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import hashlib
import re
import sys
from pathlib import Path

SETTINGS_ABOUT_TAB_BUILDER_KT = 'package fi.numeron.vuorovahti\n\nimport android.content.Context\nimport android.content.pm.PackageManager\nimport android.os.Build\nimport android.view.View\nimport android.widget.Button\nimport android.widget.LinearLayout\nimport android.widget.TextView\nimport androidx.core.content.pm.PackageInfoCompat\n\ninternal data class SettingsAboutTabResult(\n    val billingHelper: SupportBillingHelper,\n    val versionSubTv: TextView,\n    val btnUpdateApp: Button\n)\n\n/**\n * Asetusten Osio 4: Tietoja, tietoturva ja Google Play -kehitystuki.\n * Erotettu SettingsDialogHelper.kt-tiedostosta.\n */\ninternal object SettingsAboutTabBuilder {\n\n    fun build(\n        context: Context,\n        secAbout: LinearLayout,\n        ui: SettingsUiKit,\n        en: Boolean\n    ): SettingsAboutTabResult {\n        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors\n        val supportCard = ui.createSectionCard(secAbout, if (en) "Support app development" else "Tue sovelluksen kehitystä")\n        supportCard.addView(TextView(context).apply {\n            text = if (en) {\n                "Vuorovahti is a free, independent hobby project. All features are always available to everyone. If you wish, you can support development with a voluntary one-time tip:"\n            } else {\n                "Vuorovahti on maksuton ja itsenäinen harrastusprojekti. Kaikki ominaisuudet ovat aina kaikkien käytössä. Halutessasi voit tukea kehitystä vapaaehtoisella kertamaksulla:"\n            }\n            textSize = 12.5f\n            setTextColor(ui.secondaryTextColor)\n            setPadding(0, 0, 0, ui.dp(8))\n        })\n\n        val tvSupportStatus = TextView(context).apply {\n            text = if (en) "Fetching support options from Google Play..." else "Haetaan tukivaihtoehtoja Google Playsta..."\n            textSize = 12f\n            setTextColor(ui.mutedTextColor)\n            setPadding(0, ui.dp(2), 0, ui.dp(4))\n        }\n        supportCard.addView(tvSupportStatus)\n\n        val tipButtonsContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }\n        supportCard.addView(tipButtonsContainer)\n\n        lateinit var billingHelper: SupportBillingHelper\n\n        val btnFallbackSupport = Button(context).apply {\n            text = if (en) "☕ Buy the developer a coffee" else "☕ Tarjoa kehittäjälle kahvit"\n            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)\n            setOnClickListener {\n                tvSupportStatus.setTextColor(ui.accentColor)\n                tvSupportStatus.text = if (en) "Connecting to Google Play..." else "Yhdistetään Google Playhin..."\n                billingHelper.startConnection()\n            }\n        }\n        tipButtonsContainer.addView(btnFallbackSupport)\n\n        billingHelper = SupportBillingHelper(\n            context = context,\n            onProductsLoaded = { products ->\n                tvSupportStatus.setTextColor(ui.mutedTextColor)\n                tvSupportStatus.text = if (en) "Choose a one-time tip (Google Play):" else "Valitse sopiva kertatuki (Google Play):"\n                tipButtonsContainer.removeAllViews()\n                val icons = listOf("☕", "🥐", "🍲")\n                products.forEachIndexed { index, product ->\n                    val price = product.oneTimePurchaseOfferDetails?.formattedPrice ?: ""\n                    val title = product.name.ifBlank { if (en) "Support development" else "Tue kehitystä" }\n                    val icon = icons.getOrElse(index) { "☕" }\n                    val btnTier = Button(context).apply {\n                        text = if (price.isNotEmpty()) "$icon $title — $price" else "$icon $title"\n                        ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)\n                        setOnClickListener { billingHelper.launchPurchase(product) }\n                    }\n                    tipButtonsContainer.addView(btnTier)\n                }\n            },\n            onStatusMessage = { msg, isSuccess ->\n                tvSupportStatus.setTextColor(if (isSuccess) ui.posTextColor else ui.mutedTextColor)\n                tvSupportStatus.text = msg\n            }\n        )\n        billingHelper.startConnection()\n\n        val aboutCard = ui.createSectionCard(secAbout, if (en) "About and privacy" else "Tietoja ja tietoturva")\n\n        val (installedVersionName, installedVersionCode) = try {\n            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {\n                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))\n            } else {\n                @Suppress("DEPRECATION")\n                context.packageManager.getPackageInfo(context.packageName, 0)\n            }\n            val vCode = PackageInfoCompat.getLongVersionCode(pInfo)\n            (pInfo.versionName ?: "?") to vCode\n        } catch (_: Exception) {\n            "?" to 0L\n        }\n\n        val (_, versionSubTv) = ui.addStatusRow(\n            aboutCard,\n            if (en) "App version" else "Sovelluksen versio",\n            "v$installedVersionName ($installedVersionCode)",\n            if (en) "Checking for updates..." else "Tarkistetaan päivityksiä..."\n        )\n        aboutCard.getChildAt(aboutCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }\n\n        val btnUpdateApp = Button(context).apply {\n            text = if (en) "Update to latest version (Google Play)" else "Päivitä uusimpaan versioon (Google Play)"\n            ui.styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")\n            visibility = View.GONE\n            setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }\n        }\n        aboutCard.addView(btnUpdateApp)\n\n        val btnPrivacyPolicy = Button(context).apply {\n            text = if (en) "Privacy policy" else "Tietoturvaseloste"\n            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)\n            setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context, en) }\n        }\n        aboutCard.addView(btnPrivacyPolicy)\n\n        aboutCard.addView(TextView(context).apply {\n            text = if (en) {\n                "This is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."\n            } else {\n                "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."\n            }\n            textSize = 11f\n            setTextColor(ui.mutedTextColor)\n            setPadding(0, ui.dp(10), 0, ui.dp(2))\n        })\n\n        return SettingsAboutTabResult(\n            billingHelper = billingHelper,\n            versionSubTv = versionSubTv,\n            btnUpdateApp = btnUpdateApp\n        )\n    }\n}\n'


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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, existing_nl = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
        nl = existing_nl
    path.parent.mkdir(parents=True, exist_ok=True)
    write_text_keep_nl(path, content, nl)
    return True


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# ==============================================================================
# 1. NativeShiftsView.kt -> NativeShiftsGridRenderer.kt
# ==============================================================================
def extract_shifts_grid_renderer(pkg: Path) -> int:
    changed = 0
    src_path = pkg / "NativeShiftsView.kt"
    out_path = pkg / "NativeShiftsGridRenderer.kt"
    text, nl = read_text_keep_nl(src_path)
    orig = text

    if "renderCalendarGridInternal()" in text and out_path.exists():
        print("  [OK - jo sovellettu] NativeShiftsView.kt -> NativeShiftsGridRenderer.kt")
        return 0

    vis_repls = [
        ("    private data class WeekAbsenceSpan(", "    internal data class WeekAbsenceSpan("),
        ("        private val MULTI_SPACE_REGEX =", "        internal val MULTI_SPACE_REGEX ="),
        ("        private val ABSENCE_TIME_PREFIX_REGEX =", "        internal val ABSENCE_TIME_PREFIX_REGEX ="),
        ("    private var adjacentLoadedMonths:", "    internal var adjacentLoadedMonths:"),
        ("    private var currentMonthLoaded:", "    internal var currentMonthLoaded:"),
        ("    private var lastMonthAllowance:", "    internal var lastMonthAllowance:"),
        ("    private val gridContainer:", "    internal val gridContainer:"),
        ("    private val monthSummaryCard:", "    internal val monthSummaryCard:"),
        ("    private val txtSummaryMain:", "    internal val txtSummaryMain:"),
        ("    private val txtSummarySub:", "    internal val txtSummarySub:"),
        ("    private val txtSummaryHint:", "    internal val txtSummaryHint:"),
        ("    private fun shiftDurationMinutes(", "    internal fun shiftDurationMinutes("),
        ("    private fun computePeriodStats(", "    internal fun computePeriodStats("),
    ]
    for old_v, new_v in vis_repls:
        text = text.replace(old_v, new_v, 1)

    start_marker = '    @SuppressLint("ClickableViewAccessibility")\n    private fun renderCalendarGrid() {'
    end_marker = "    internal fun buildAllowanceCardView("
    if start_marker in text and end_marker in text:
        s_idx = text.index(start_marker)
        e_idx = text.index(end_marker)
        raw_fn = text[s_idx:e_idx].rstrip()
        dedented = "\n".join(l[4:] if l.startswith("    ") else l for l in raw_fn.splitlines())
        dedented = dedented.replace(
            "private fun renderCalendarGrid() {",
            "internal fun NativeShiftsView.renderCalendarGridInternal() {",
            1,
        )
        for const_name in [
            "ABSENCE_TIME_PREFIX_REGEX",
            "MULTI_SPACE_REGEX",
            "FMT_SHORT_DATE",
            "FMT_DATE_PADDED",
            "FI_SHORT_MONTHS",
            "EN_SHORT_MONTHS",
        ]:
            dedented = re.sub(
                r"(?<![A-Za-z0-9_.])" + re.escape(const_name) + r"\b",
                f"NativeShiftsView.{const_name}",
                dedented,
            )

        renderer_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.annotation.SuppressLint\n"
            "import android.content.Context\n"
            "import android.graphics.Color\n"
            "import android.graphics.Paint\n"
            "import android.graphics.Typeface\n"
            "import android.graphics.drawable.GradientDrawable\n"
            "import android.text.TextUtils\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.MotionEvent\n"
            "import android.view.View\n"
            "import android.widget.FrameLayout\n"
            "import android.widget.ImageView\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.TextView\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.ShiftKind\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.WeekAbsenceSpan\n"
            "import java.time.DayOfWeek\n"
            "import java.time.Instant\n"
            "import java.time.LocalDate\n"
            "import java.time.ZoneId\n"
            "import java.time.ZoneOffset\n"
            "import java.time.temporal.WeekFields\n"
            "import kotlin.math.abs\n\n"
            "/**\n"
            " * Kuukausikalenterin 7-sarakkeisen ruudukon, 3 viikon jakso-otsikoiden ja yhtenäisten\n"
            " * poissaolopalkkien piirtologiikka (erotettu NativeShiftsView.kt-tiedostosta).\n"
            " */\n"
            + dedented
            + "\n"
        )
        if write_if_changed(out_path, renderer_kt, nl):
            print("  [LUOTU] NativeShiftsGridRenderer.kt")
            changed += 1

        text = (
            text[:s_idx]
            + "    private fun renderCalendarGrid() = renderCalendarGridInternal()\n\n"
            + text[e_idx:]
        )

    text = remove_unused_imports(
        text,
        [
            "import android.annotation.SuppressLint",
            "import android.graphics.Paint",
            "import android.text.TextUtils",
            "import java.time.DayOfWeek",
            "import java.time.Instant",
            "import java.time.ZoneOffset",
            "import java.time.temporal.WeekFields",
        ],
    )

    if text != orig:
        write_text_keep_nl(src_path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: ruudukon piirto erotettu NativeShiftsGridRenderer.kt:een")
        changed += 1
    return changed


# ==============================================================================
# 2. NativeStampView.kt -> NativeStampShiftLogic.kt
# ==============================================================================
def extract_stamp_shift_logic(pkg: Path) -> int:
    changed = 0
    src_path = pkg / "NativeStampView.kt"
    out_path = pkg / "NativeStampShiftLogic.kt"
    text, nl = read_text_keep_nl(src_path)
    orig = text

    if out_path.exists() and "private fun parseStampRowDateTime(" not in text:
        print("  [OK - jo sovellettu] NativeStampView.kt -> NativeStampShiftLogic.kt")
        return 0

    vis_repls = [
        ("        private val FMT_SHORT_DATE:", "        internal val FMT_SHORT_DATE:"),
        ("        private val TIME_REGEX =", "        internal val TIME_REGEX ="),
        ("        private val DATE_DMY_REGEX =", "        internal val DATE_DMY_REGEX ="),
        ("        private val SHIFT_BOUNDS_REGEX =", "        internal val SHIFT_BOUNDS_REGEX ="),
        ("    private data class CompletedShiftInfo(", "    internal data class CompletedShiftInfo("),
        ("    private var lastSuccessfulStampMs:", "    internal var lastSuccessfulStampMs:"),
        ("    private var cachedWorkShifts:", "    internal var cachedWorkShifts:"),
        ("    private val workingPillBox:", "    internal val workingPillBox:"),
        ("    private val workingPulseDot:", "    internal val workingPulseDot:"),
        ("    private val txtWorkingPill:", "    internal val txtWorkingPill:"),
        ("    private val shiftProgressContainer:", "    internal val shiftProgressContainer:"),
        ("    private val txtShiftRemaining:", "    internal val txtShiftRemaining:"),
        ("    private val shiftProgressTrack:", "    internal val shiftProgressTrack:"),
        ("    private val shiftProgressFill:", "    internal val shiftProgressFill:"),
        ("    private val shiftProgressRest:", "    internal val shiftProgressRest:"),
        ("    private val stampsListContainer:", "    internal val stampsListContainer:"),
        ("    private fun startWorkingDotPulse()", "    internal fun startWorkingDotPulse()"),
        ("    private fun stopWorkingDotPulse()", "    internal fun stopWorkingDotPulse()"),
    ]
    for old_v, new_v in vis_repls:
        text = text.replace(old_v, new_v, 1)

    start_marker = "    private fun parseStampRowDateTime("
    end_marker = "    private fun handlePunchClick()"
    if start_marker in text and end_marker in text:
        s_idx = text.index(start_marker)
        e_idx = text.index(end_marker)
        raw_block = text[s_idx:e_idx].rstrip()
        dedented = "\n".join(l[4:] if l.startswith("    ") else l for l in raw_block.splitlines())
        dedented = re.sub(
            r"^private fun ([A-Za-z_][A-Za-z0-9_]*)\(",
            r"internal fun NativeStampView.\1(",
            dedented,
            flags=re.MULTILINE,
        )
        for const_name in ["FMT_SHORT_DATE", "TIME_REGEX", "DATE_DMY_REGEX", "SHIFT_BOUNDS_REGEX", "FMT_TIME"]:
            dedented = re.sub(
                r"(?<![A-Za-z0-9_.])" + re.escape(const_name) + r"\b",
                f"NativeStampView.{const_name}",
                dedented,
            )

        logic_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.TextView\n"
            "import fi.numeron.vuorovahti.NativeStampView.CompletedShiftInfo\n"
            "import java.time.Duration\n"
            "import java.time.LocalDate\n"
            "import java.time.LocalDateTime\n"
            "import java.time.LocalTime\n\n"
            "/**\n"
            " * Leimausnäkymän vuoroaikalaskenta, edistymispalkki, tilapilleri, leimaushistoriataulukko\n"
            " * ja etuajassa ulosleimauksen tunnistus (erotettu NativeStampView.kt-tiedostosta).\n"
            " */\n"
            + dedented
            + "\n"
        )
        if write_if_changed(out_path, logic_kt, nl):
            print("  [LUOTU] NativeStampShiftLogic.kt")
            changed += 1

        text = text[:s_idx] + text[e_idx:]

    text = remove_unused_imports(
        text,
        [
            "import java.time.Duration",
            "import java.time.Instant",
            "import java.time.LocalDateTime",
            "import java.time.LocalTime",
            "import java.time.YearMonth",
            "import java.time.ZoneId",
            "import kotlin.math.abs",
        ],
    )

    if text != orig:
        write_text_keep_nl(src_path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: vuoro- ja historialaskenta erotettu NativeStampShiftLogic.kt:een")
        changed += 1
    return changed


# ==============================================================================
# 3. SettingsDialogHelper.kt -> SettingsAboutTabBuilder.kt
# ==============================================================================
def extract_settings_about_tab(pkg: Path) -> int:
    changed = 0
    src_path = pkg / "SettingsDialogHelper.kt"
    out_path = pkg / "SettingsAboutTabBuilder.kt"

    if not out_path.exists():
        write_if_changed(out_path, SETTINGS_ABOUT_TAB_BUILDER_KT)
        print("  [LUOTU] SettingsAboutTabBuilder.kt")
        changed += 1

    text, nl = read_text_keep_nl(src_path)
    orig = text

    start_m = "        // =====================================================================\n        // OSIO 4: TIETOJA & TUKI (secAbout)\n        // ====================================================================="
    end_m = "        // === ALAPALKKI ==="
    if "SettingsAboutTabBuilder.build(" not in text and start_m in text and end_m in text:
        s_idx = text.index(start_m)
        e_idx = text.index(end_m)
        replacement = (
            "        // =====================================================================\n"
            "        // OSIO 4: TIETOJA & TUKI (secAbout) -> SettingsAboutTabBuilder.kt\n"
            "        // =====================================================================\n"
            "        val aboutTab = SettingsAboutTabBuilder.build(context, secAbout, ui, en)\n"
            "        val billingHelper = aboutTab.billingHelper\n"
            "        val versionSubTv = aboutTab.versionSubTv\n"
            "        val btnUpdateApp = aboutTab.btnUpdateApp\n\n"
        )
        text = text[:s_idx] + replacement + text[e_idx:]

    text = remove_unused_imports(
        text,
        [
            "import androidx.core.content.pm.PackageInfoCompat",
        ],
    )

    if text != orig:
        write_text_keep_nl(src_path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: Osio 4 erotettu SettingsAboutTabBuilder.kt:een")
        changed += 1
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return changed


# ==============================================================================
# 4. Kaksikielisten tekstien siirto res/values/strings.xml & values-fi/strings.xml
# ==============================================================================
def xml_escape_android_string(s: str) -> tuple[str, bool]:
    raw = (
        s.replace("\\\\", "\x00BS\x00")
        .replace('\\"', '"')
        .replace("\\n", "\n")
        .replace("\\t", "\t")
    ).replace("\x00BS\x00", "\\")

    needs_formatted_false = "%" in raw

    esc = (
        raw.replace("\\", "\\\\")
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("'", "\\'")
        .replace('"', '\\"')
        .replace("\n", "\\n")
        .replace("\t", "\\t")
    )
    if esc.startswith("@") or esc.startswith("?"):
        esc = "\\" + esc
    if esc.startswith(" ") or esc.endswith(" "):
        esc = f'"{esc}"'
    return esc, needs_formatted_false


def parse_existing_strings(xml_path: Path) -> dict[str, tuple[str, bool]]:
    if not xml_path.exists():
        return {}
    text, _ = read_text_keep_nl(xml_path)
    out: dict[str, tuple[str, bool]] = {}
    for m in re.finditer(r'<string\s+name="([^"]+)"(\s+formatted="false")?>(.*?)</string>', text, flags=re.DOTALL):
        out[m.group(1)] = (m.group(3), m.group(2) is not None)
    return out


def write_strings_xml(xml_path: Path, entries: dict[str, tuple[str, bool]]) -> bool:
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for name, (val, fmt_false) in entries.items():
        attr = ' formatted="false"' if fmt_false else ""
        lines.append(f'    <string name="{name}"{attr}>{val}</string>')
    lines.append("</resources>")
    content = "\n".join(lines) + "\n"
    return write_if_changed(xml_path, content)


def migrate_bilingual_strings(root: Path) -> int:
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    en_xml_path = root / "app/src/main/res/values/strings.xml"
    fi_xml_path = root / "app/src/main/res/values-fi/strings.xml"

    en_entries = parse_existing_strings(en_xml_path)
    fi_entries = parse_existing_strings(fi_xml_path)

    # Strict balanced patterns: either BOTH branches are braced { "..." } or NEITHER is braced
    pat_braced = re.compile(
        r'if\s*\(\s*en\s*\)\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}\s*else\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}',
        flags=re.DOTALL,
    )
    pat_plain = re.compile(
        r'if\s*\(\s*en\s*\)\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*else\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"',
        flags=re.DOTALL,
    )

    target_files = [
        ("NativeStampView.kt", True),
        ("NativeStampShiftLogic.kt", True),
        ("NativeStampFormSheet.kt", True),
        ("NativeShiftsView.kt", True),
        ("NativeShiftsGridRenderer.kt", True),
        ("NativeShiftsDialogs.kt", True),
        ("NativeShiftsWeekListSheet.kt", True),
        ("NativeShiftsSearchSheet.kt", True),
        ("NativeRequestsView.kt", True),
        ("NativeRequestsFormSheet.kt", True),
        ("SettingsDialogHelper.kt", False),
        ("SettingsDialogComponents.kt", True),
        ("SettingsAboutTabBuilder.kt", False),
        ("SettingsSystemHelper.kt", False),
        ("NativeBulletinsSheet.kt", False),
        ("CalendarChangeTracker.kt", False),
        ("ScheduleShareHelper.kt", False),
        ("ShiftSummaryCardsHelper.kt", False),
    ]

    changed_files = 0
    migrated_count = 0

    for fname, always_has_ctx in target_files:
        fpath = pkg / fname
        if not fpath.exists():
            continue
        text, nl = read_text_keep_nl(fpath)
        orig = text

        def build_no_ctx_ranges(src: str) -> list[tuple[int, int]]:
            ranges: list[tuple[int, int]] = []
            if not always_has_ctx:
                for fm in re.finditer(
                    r"^\s{4}(?:(?:private|internal|public)\s+)?(?:suspend\s+)?fun\s+([A-Za-z0-9_<>]+\.)?[A-Za-z_][A-Za-z0-9_]*\s*\(([^)]*)\)",
                    src,
                    flags=re.MULTILINE,
                ):
                    params = fm.group(2)
                    if "context: Context" not in params:
                        start_pos = fm.start()
                        nxt = re.search(
                            r"^\s{4}(?:(?:private|internal|public)\s+)?(?:suspend\s+)?fun\s+",
                            src[fm.end():],
                            flags=re.MULTILINE,
                        )
                        end_pos = fm.end() + nxt.start() if nxt else len(src)
                        ranges.append((start_pos, end_pos))
            else:
                for fm in re.finditer(
                    r"^(?:(?:private|internal|public)\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)",
                    src,
                    flags=re.MULTILINE,
                ):
                    params = fm.group(2)
                    if "context: Context" not in params:
                        start_pos = fm.start()
                        nxt = re.search(
                            r"^(?:(?:private|internal|public)\s+)?fun\s+",
                            src[fm.end():],
                            flags=re.MULTILINE,
                        )
                        end_pos = fm.end() + nxt.start() if nxt else len(src)
                        ranges.append((start_pos, end_pos))
            return ranges

        for pat in (pat_braced, pat_plain):
            no_ctx_ranges = build_no_ctx_ranges(text)

            def repl(m: re.Match) -> str:
                nonlocal migrated_count
                if any(a <= m.start() < b for a, b in no_ctx_ranges):
                    return m.group(0)
                en_lit = m.group(1)
                fi_lit = m.group(2)
                if not en_lit.strip() or not fi_lit.strip():
                    return m.group(0)
                en_esc, en_fmt = xml_escape_android_string(en_lit)
                fi_esc, fi_fmt = xml_escape_android_string(fi_lit)
                fmt_false = en_fmt or fi_fmt
                digest = hashlib.sha1(f"{en_lit}\x1f{fi_lit}".encode("utf-8")).hexdigest()[:8]
                key = f"ui_{digest}"
                if key not in en_entries:
                    en_entries[key] = (en_esc, fmt_false)
                    fi_entries[key] = (fi_esc, fmt_false)
                migrated_count += 1
                return f"DemoModeHelper.str(context, R.string.{key})"

            text = pat.sub(repl, text)

        if text != orig:
            write_text_keep_nl(fpath, text, nl)
            print(f"  [PÄIVITETTY] {fname}: tekstit siirretty strings.xml-resursseihin")
            changed_files += 1

    # Clean up pre-existing unused Button import in ShiftSummaryCardsHelper.kt if present
    ssc_path = pkg / "ShiftSummaryCardsHelper.kt"
    if ssc_path.exists():
        ssc_t, ssc_nl = read_text_keep_nl(ssc_path)
        ssc_new = remove_unused_imports(ssc_t, ["import android.widget.Button"])
        if ssc_new != ssc_t:
            write_text_keep_nl(ssc_path, ssc_new, ssc_nl)
            changed_files += 1

    if write_strings_xml(en_xml_path, en_entries):
        print(f"  [PÄIVITETTY] res/values/strings.xml ({len(en_entries)} avainta)")
        changed_files += 1
    if write_strings_xml(fi_xml_path, fi_entries):
        print(f"  [PÄIVITETTY] res/values-fi/strings.xml ({len(fi_entries)} avainta)")
        changed_files += 1

    print(f"  [INFO] Siirretty {migrated_count} kaksikielistä merkkijonoa resursseihin.")
    return changed_files


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    changed += extract_shifts_grid_renderer(pkg)
    changed += extract_stamp_shift_logic(pkg)
    changed += extract_settings_about_tab(pkg)
    changed += migrate_bilingual_strings(root)

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
