#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe C: Suorituskyvyn ja rakenteen optimointi (patch.py)
#
# 1. Väriarvojen jäsentäminen välimuistin kautta (kaikki .kt-tiedostot):
#    - Korvaa kaikki suorat Color.parseColor(...)-kutsut (226 kpl) välimuistitetulla
#      UiStyleHelper.parseColorCached(...)-kutsulla (UiStyleHelper.kt:n sisällä parseColorCached(...))
#    - Säilyttää ainoastaan yhden Color.parseColor(hex)-kutsun parseColorCached()-metodin sisällä
#    - Siivoaa käyttämättömäksi jääneet import android.graphics.Color -rivit
# 2. PeriodBalanceManager.preload(context) taustasäikeeseen (NativeShiftsView.kt):
#    - Esilataa saldovertailut IO-säikeessä loadMonth()-latauksen yhteydessä ennen ruudukon piirtoa,
#      jolloin kylmäkäynnistyksessä pääsäie ei lue filesDir-JSON-tiedostoa
# 3. DateTimeFormatter-keskitys (ShiftDomainUtils.kt & NativeRequestsView.kt):
#    - Avaa ShiftDomainUtils.FMT_DAY_MONTH_PADDED-muotoilijan ja käyttää sitä myös NativeRequestsView.kt:ssä
# 4. SettingsNotifTabBuilder.kt-eriyttäminen (SettingsDialogHelper.kt -> SettingsNotifTabBuilder.kt):
#    - Erottaa Asetusten Osio 3:n (Ilmoitukset & toiminnot) omaan SettingsNotifTabBuilder.kt-tiedostoon
#      vastaavalla mallilla kuin SettingsAboutTabBuilder.kt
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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


# 1. SettingsNotifTabBuilder.kt-sisältö (Osio 3: Ilmoitukset & toiminnot)
SETTINGS_NOTIF_TAB_BUILDER_KT = """package fi.numeron.vuorovahti

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

internal data class SettingsNotifTabResult(
    val switchShiftReminders: Switch,
    val reminderSlider: MinutesControlHandle,
    val switchForgottenGuard: Switch,
    val guardSlider: MinutesControlHandle,
    val switchLivePill: Switch?,
    val updateLivePillPermCtaVisibility: (Boolean) -> Unit,
    val switchTrackRequests: Switch,
    val btnTestNotif: Button,
    val btnTestQuickStamp: Button,
    val exactAlarmValueTv: TextView,
    val exactAlarmSubTv: TextView,
    val notifPermValueTv: TextView,
    val notifPermSubTv: TextView,
    val livePillStatusPair: Pair<TextView, TextView>?
)

/**
 * Asetusten Osio 3: Ilmoitukset, muistutukset, turvavahti ja järjestelmälupien tila.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal object SettingsNotifTabBuilder {

    fun build(
        context: Context,
        secNotif: LinearLayout,
        ui: SettingsUiKit,
        prefs: SharedPreferences,
        en: Boolean,
        initialShiftReminders: Boolean,
        initialGuardEnabled: Boolean,
        initialTrackRequests: Boolean
    ): SettingsNotifTabResult {
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors

        val actionCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9de8ef69))

        val reminderDetailsContainer = ui.createCollapsibleContainer(initialShiftReminders)

        val livePillContainer = if (Build.VERSION.SDK_INT >= 36) {
            ui.createCollapsibleContainer(initialShiftReminders || initialGuardEnabled)
        } else {
            null
        }
        var currentRemindersOn = initialShiftReminders
        var currentGuardOn = initialGuardEnabled
        fun syncLivePillVisibility() {
            livePillContainer?.let { ui.animateCollapsibleSection(it, currentRemindersOn || currentGuardOn) }
        }

        val switchShiftReminders = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_fb1acf52),
            subtitle = DemoModeHelper.str(context, R.string.ui_f92cc78b),
            initialChecked = initialShiftReminders
        ) { enabled ->
            currentRemindersOn = enabled
            ui.animateCollapsibleSection(reminderDetailsContainer, enabled)
            syncLivePillVisibility()
        }

        val reminderSlider = ui.createMinutesSliderControl(
            parent = reminderDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_1ec9e937),
            initialMinutes = prefs.getInt("reminder_minutes", 15).coerceIn(1, 240),
            presets = listOf(5, 10, 15, 30, 45, 60),
            allowCustom = true,
            minVal = 1,
            maxVal = 240
        )
        actionCard.addView(reminderDetailsContainer)

        val guardDetailsContainer = ui.createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_f4190378),
            subtitle = DemoModeHelper.str(context, R.string.ui_e5c4f8d9),
            initialChecked = initialGuardEnabled
        ) { enabled ->
            currentGuardOn = enabled
            ui.animateCollapsibleSection(guardDetailsContainer, enabled)
            syncLivePillVisibility()
        }
        val guardSlider = ui.createMinutesSliderControl(
            parent = guardDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_5e7f8755),
            initialMinutes = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60),
            presets = listOf(5, 10, 15, 20, 30, 45, 60),
            allowCustom = false,
            minVal = 5,
            maxVal = 60
        )
        actionCard.addView(guardDetailsContainer)

        var btnLivePillPermCta: Button? = null
        val updateLivePillPermCtaVisibility: (Boolean) -> Unit = { checked ->
            btnLivePillPermCta?.visibility = if (
                Build.VERSION.SDK_INT >= 36 &&
                checked &&
                !ShiftReminderReceiver.canPostPromotedNotifications(context)
            ) View.VISIBLE else View.GONE
        }
        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ) { checked ->
                updateLivePillPermCtaVisibility(checked)
            }.also { sw ->
                val cta = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_live_pill_perm_cta)
                    ui.styleButton(this, themeWarnBg, ui.themeWarnIcon, themeWarnFg)
                    textSize = 12.5f
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        topMargin = ui.dp(4)
                        bottomMargin = ui.dp(4)
                    }
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        SettingsSystemHelper.openLiveUpdatesSettings(context)
                    }
                }
                btnLivePillPermCta = cta
                livePillContainer.addView(cta)
                updateLivePillPermCtaVisibility(sw.isChecked)
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }

        val switchTrackRequests = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initialTrackRequests
        )

        val btnTestNotif = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_fc160e5e)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)

        val btnTestQuickStamp = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_1b29ad65)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        actionCard.addView(btnTestQuickStamp)

        val notifStatusCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9435060a))
        val lastNotifMs = prefs.getLong("last_reminder_sent_ms", 0L)
        val lastNotifLabel = prefs.getString("last_reminder_sent_label", "") ?: ""
        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)
        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""

        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_69e2f68d),
            SettingsSystemHelper.formatTimestamp(lastNotifMs, DemoModeHelper.str(context, R.string.ui_e7e9b9dc), en),
            if (lastNotifMs > 0L) lastNotifLabel else null
        )
        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_15247d11),
            when {
                !initialShiftReminders -> DemoModeHelper.str(context, R.string.ui_9f86198f)
                nextNotifMs > System.currentTimeMillis() -> SettingsSystemHelper.formatTimestamp(nextNotifMs, "", en)
                else -> DemoModeHelper.str(context, R.string.ui_1a7f80cc)
            },
            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null
        )

        val (exactAlarmValueTv, exactAlarmSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_d2cd119a),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
            SettingsSystemHelper.openExactAlarmSettings(context)
        }

        val (notifPermValueTv, notifPermSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_11273b07),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
            SettingsSystemHelper.openNotificationSettings(context)
        }

        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {
            ui.addStatusRow(
                notifStatusCard,
                DemoModeHelper.str(context, R.string.ui_11fc582a),
                "",
                ""
            ).also {
                notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
                    SettingsSystemHelper.openLiveUpdatesSettings(context)
                }
            }
        } else {
            null
        }

        return SettingsNotifTabResult(
            switchShiftReminders = switchShiftReminders,
            reminderSlider = reminderSlider,
            switchForgottenGuard = switchForgottenGuard,
            guardSlider = guardSlider,
            switchLivePill = switchLivePill,
            updateLivePillPermCtaVisibility = updateLivePillPermCtaVisibility,
            switchTrackRequests = switchTrackRequests,
            btnTestNotif = btnTestNotif,
            btnTestQuickStamp = btnTestQuickStamp,
            exactAlarmValueTv = exactAlarmValueTv,
            exactAlarmSubTv = exactAlarmSubTv,
            notifPermValueTv = notifPermValueTv,
            notifPermSubTv = notifPermSubTv,
            livePillStatusPair = livePillStatusPair
        )
    }
}
"""


def patch_extract_notif_tab(pkg: Path) -> list[Path]:
    touched: list[Path] = []
    builder_path = pkg / "SettingsNotifTabBuilder.kt"
    sdh_path = pkg / "SettingsDialogHelper.kt"

    if not builder_path.exists() or builder_path.read_text(encoding="utf-8") != SETTINGS_NOTIF_TAB_BUILDER_KT:
        builder_path.write_bytes(SETTINGS_NOTIF_TAB_BUILDER_KT.encode("utf-8"))
        touched.append(builder_path)

    text, nl = read_text_keep_nl(sdh_path)
    orig = text

    start_marker = "        // =====================================================================\n        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif)\n        // =====================================================================\n"
    end_marker = "\n        // =====================================================================\n        // OSIO 4: TIETOJA & TUKI (secAbout) -> SettingsAboutTabBuilder.kt"

    replacement = """        // =====================================================================
        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif) -> SettingsNotifTabBuilder.kt
        // =====================================================================
        val notifTab = SettingsNotifTabBuilder.build(
            context = context,
            secNotif = secNotif,
            ui = ui,
            prefs = prefs,
            en = en,
            initialShiftReminders = initialShiftReminders,
            initialGuardEnabled = initialGuardEnabled,
            initialTrackRequests = initialTrackRequests
        )
        val switchShiftReminders = notifTab.switchShiftReminders
        val reminderSlider = notifTab.reminderSlider
        val switchForgottenGuard = notifTab.switchForgottenGuard
        val guardSlider = notifTab.guardSlider
        val switchLivePill = notifTab.switchLivePill
        val updateLivePillPermCtaVisibility = notifTab.updateLivePillPermCtaVisibility
        val switchTrackRequests = notifTab.switchTrackRequests
        val btnTestNotif = notifTab.btnTestNotif
        val btnTestQuickStamp = notifTab.btnTestQuickStamp
        val exactAlarmValueTv = notifTab.exactAlarmValueTv
        val exactAlarmSubTv = notifTab.exactAlarmSubTv
        val notifPermValueTv = notifTab.notifPermValueTv
        val notifPermSubTv = notifTab.notifPermSubTv
        val livePillStatusPair = notifTab.livePillStatusPair
"""

    if "SettingsNotifTabBuilder.build(" not in text and start_marker in text and end_marker in text:
        s_idx = text.index(start_marker)
        e_idx = text.index(end_marker)
        text = text[:s_idx] + replacement + text[e_idx:]

    if text != orig:
        write_text_keep_nl(sdh_path, text, nl)
        touched.append(sdh_path)

    return touched


# 2. PeriodBalanceManager.preload(context) IO-säikeeseen NativeShiftsView.kt:ssä
def patch_native_shifts_preload(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_mem_io = "                    val adjPair = withContext(Dispatchers.IO) { loadAdjacentMonthsCacheSync(ym) }"
    new_mem_io = """                    val adjPair = withContext(Dispatchers.IO) {
                        PeriodBalanceManager.preload(context)
                        loadAdjacentMonthsCacheSync(ym)
                    }"""
    if old_mem_io in text:
        text = text.replace(old_mem_io, new_mem_io, 1)

    old_disk_io = """            val diskLoad = withContext(Dispatchers.IO) {
                val adjPair = loadAdjacentMonthsCacheSync(ym)"""
    new_disk_io = """            val diskLoad = withContext(Dispatchers.IO) {
                PeriodBalanceManager.preload(context)
                val adjPair = loadAdjacentMonthsCacheSync(ym)"""
    if old_disk_io in text:
        text = text.replace(old_disk_io, new_disk_io, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


# 3. DateTimeFormatter-jako: ShiftDomainUtils.FMT_DAY_MONTH_PADDED -> NativeRequestsView.kt
def patch_date_formatters(pkg: Path) -> list[Path]:
    touched: list[Path] = []

    sdu = pkg / "ShiftDomainUtils.kt"
    text, nl = read_text_keep_nl(sdu)
    orig = text
    old_f = '    private val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")'
    new_f = '    val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")'
    if old_f in text:
        text = text.replace(old_f, new_f, 1)
    if text != orig:
        write_text_keep_nl(sdu, text, nl)
        touched.append(sdu)

    nrv = pkg / "NativeRequestsView.kt"
    text, nl = read_text_keep_nl(nrv)
    orig = text
    old_nrv = '        private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")'
    new_nrv = "        private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DAY_MONTH_PADDED"
    if old_nrv in text:
        text = text.replace(old_nrv, new_nrv, 1)
    if text != orig:
        write_text_keep_nl(nrv, text, nl)
        touched.append(nrv)

    return touched


# 4. Color.parseColor(...) -> UiStyleHelper.parseColorCached(...) kaikissa .kt-tiedostoissa
def patch_color_parse_cached(pkg: Path) -> tuple[list[Path], int]:
    touched: list[Path] = []
    total_replaced = 0

    for kt_file in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(kt_file)
        if "Color.parseColor(" not in text:
            continue
        orig = text

        if kt_file.name == "UiStyleHelper.kt":
            # Säilytetään ainoastaan parseColorCached()-metodin sisäinen fallback-kutsu
            sentinel = "__KEEP_PARSE_COLOR_FALLBACK__"
            fallback_line = "colorParseCache[hex] ?: Color.parseColor(hex).also {"
            assert fallback_line in text, "UiStyleHelper.parseColorCached fallback not found!"
            text = text.replace(fallback_line, sentinel, 1)
            cnt = text.count("Color.parseColor(")
            text = text.replace("Color.parseColor(", "parseColorCached(")
            text = text.replace(sentinel, fallback_line, 1)
            total_replaced += cnt
        else:
            cnt = text.count("Color.parseColor(")
            text = text.replace("Color.parseColor(", "UiStyleHelper.parseColorCached(")
            total_replaced += cnt

        text = remove_unused_imports_in_text(text)

        if text != orig:
            write_text_keep_nl(kt_file, text, nl)
            touched.append(kt_file)

    return touched, total_replaced


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed_files: set[Path] = set()

    for p in patch_extract_notif_tab(pkg):
        changed_files.add(p)

    nsv = pkg / "NativeShiftsView.kt"
    if nsv.exists() and patch_native_shifts_preload(nsv):
        changed_files.add(nsv)

    for p in patch_date_formatters(pkg):
        changed_files.add(p)

    color_touched, color_count = patch_color_parse_cached(pkg)
    for p in color_touched:
        changed_files.add(p)

    # Siivoa mahdolliset käyttämättömät importit SettingsDialogHelper.kt:stä
    sdh = pkg / "SettingsDialogHelper.kt"
    if sdh.exists():
        text, nl = read_text_keep_nl(sdh)
        cleaned = remove_unused_imports_in_text(text)
        if cleaned != text:
            write_text_keep_nl(sdh, cleaned, nl)
            changed_files.add(sdh)

    for p in sorted(changed_files):
        print(f"  [PÄIVITETTY] {p.relative_to(root)}")

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {len(changed_files)}.")
    print(f"Välimuistitettuja Color.parseColor()-kutsuja: {color_count}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
