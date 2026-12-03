#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Korjaa DemoModeHelper.kt:n `Unresolved reference: clearAllCaches` -käännösvirheen
# - Korjaa SettingsDialogHelper.kt:n `selectSettingsTab`-kutsun eteenpäinviittaukset (switchSyncCalendar / selected*Rgb)
# - Varmistaa oletusasetukset (Havunvihreä, Okra, Luumu, synkronointi oletuksena pois) ja demopoistumisen siivouksen
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NEW_MORNING_RGB = "Color.rgb(22, 101, 74)"   # Havunvihreä
NEW_EVENING_RGB = "Color.rgb(168, 124, 38)"  # Okra
NEW_NIGHT_RGB = "Color.rgb(106, 58, 128)"    # Luumu

BAD_SEL_BLOCK = """        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                persistTabChangesOnSwitch(
                    context = context,
                    syncCalendarEnabled = switchSyncCalendar.isChecked,
                    morningRgb = selectedMorningRgb,
                    eveningRgb = selectedEveningRgb,
                    nightRgb = selectedNightRgb
                )
            }"""

GOOD_SEL_BLOCK = """        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                persistTabChangesOnSwitch(context = context)
            }"""

DEMO_EXIT_HELPER = """
    fun clearDemoDataOnExit(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("cached_work_shifts_json")
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .apply()
        try {
            context.cacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
        try {
            CalendarChangeTracker.clearChanges(context)
        } catch (_: Exception) {
        }
        try {
            val calId = CalendarSyncHelper.getTargetCalendarId(context)
            if (calId != null) {
                CalendarSyncHelper.deleteFutureSyncedEvents(context, calId)
            }
        } catch (_: Exception) {
        }
        try {
            ShiftWidgetProvider.updateAllWidgets(context)
        } catch (_: Exception) {
        }
    }
"""


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if BAD_SEL_BLOCK in text:
        text = text.replace(BAD_SEL_BLOCK, GOOD_SEL_BLOCK, 1)

    text = re.sub(r"(val DEFAULT_MORNING_RGB\s*=\s*)Color\.rgb\([^)]+\)", r"\1" + NEW_MORNING_RGB, text)
    text = re.sub(r"(val DEFAULT_EVENING_RGB\s*=\s*)Color\.rgb\([^)]+\)", r"\1" + NEW_EVENING_RGB, text)
    text = re.sub(r"(val DEFAULT_NIGHT_RGB\s*=\s*)Color\.rgb\([^)]+\)", r"\1" + NEW_NIGHT_RGB, text)
    text = re.sub(r'(getInt\("color_morning_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_MORNING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_evening_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_EVENING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_night_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_NIGHT_RGB + r"\2", text)
    text = re.sub(r'(getBoolean\("sync_calendar_enabled",\s*)true(\))', r"\1false\2", text)

    if "fun persistTabChangesOnSwitch(" not in text:
        helper_fn = """
    fun persistTabChangesOnSwitch(
        context: Context,
        syncCalendarEnabled: Boolean? = null,
        morningRgb: Int? = null,
        eveningRgb: Int? = null,
        nightRgb: Int? = null
    ) {
        val editor = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).edit()
        if (syncCalendarEnabled != null) editor.putBoolean("sync_calendar_enabled", syncCalendarEnabled)
        if (morningRgb != null) editor.putInt("color_morning_rgb", morningRgb)
        if (eveningRgb != null) editor.putInt("color_evening_rgb", eveningRgb)
        if (nightRgb != null) editor.putInt("color_night_rgb", nightRgb)
        editor.apply()
    }
"""
        m_obj = re.search(r"\n\}\s*$", text)
        if m_obj:
            text = text[: m_obj.start()] + "\n" + helper_fn + "}\n"

    sel_target = "        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {"
    sel_replacement = (
        "        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {\n"
        "            if (activeTabIdx != idx) {\n"
        "                persistTabChangesOnSwitch(context = context)\n"
        "            }"
    )
    if "persistTabChangesOnSwitch(" in text and sel_target in text and "persistTabChangesOnSwitch(context = context)" not in text:
        text = text.replace(sel_target, sel_replacement, 1)

    save_anchor = "            if (authChanged) {"
    save_replacement = (
        "            if (isDemoActive && !isDemo) {\n"
        "                DemoModeHelper.clearDemoDataOnExit(context)\n"
        "            }\n"
        "            if (authChanged) {"
    )
    if save_anchor in text and "if (isDemoActive && !isDemo) {\n                DemoModeHelper.clearDemoDataOnExit(context)" not in text:
        text = text.replace(save_anchor, save_replacement, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper: korjattu välilehtikutsut ja varmistettu oletusasetukset")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper")
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "NumeronApiClient.clearAllCaches(context)" in text:
        text = text.replace(
            "NumeronApiClient.clearAllCaches(context)",
            """context.cacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }""",
        )

    if "fun clearDemoDataOnExit(" not in text:
        m_obj = re.search(r"\n\}\s*$", text)
        if m_obj:
            text = text[: m_obj.start()] + "\n" + DEMO_EXIT_HELPER + "}\n"

    if "if (!demo) clearDemoDataOnExit(context)" not in text:
        text = re.sub(
            r'(prefs\.edit\(\)\.putBoolean\("demo_mode",\s*demo\)\.apply\(\))',
            r"\1\n        if (!demo) clearDemoDataOnExit(context)",
            text,
            count=1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper: korjattu välimuistin tyhjennys ilman puuttuvaa clearAllCaches-kutsua")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = re.sub(r'(getBoolean\("sync_calendar_enabled",\s*)true(\))', r"\1false\2", text)
    text = re.sub(r'(getInt\("color_morning_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_MORNING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_evening_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_EVENING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_night_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_NIGHT_RGB + r"\2", text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper: oletusvärit ja synkronoinnin oletustila")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = re.sub(r'(getBoolean\("sync_calendar_enabled",\s*)true(\))', r"\1false\2", text)
    text = re.sub(r'(getInt\("color_morning_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_MORNING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_evening_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_EVENING_RGB + r"\2", text)
    text = re.sub(r'(getInt\("color_night_rgb",\s*)Color\.rgb\([^)]+\)(\))', r"\1" + NEW_NIGHT_RGB + r"\2", text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView: oletusvärit ja synkronoinnin oletustila")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView")
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    for fname, fn in [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        p = find_file(fname)
        if p is not None:
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
