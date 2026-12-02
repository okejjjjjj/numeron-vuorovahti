#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
1) MainActivity.kt:
   - Välittää en-kieliparametrin CalendarChangeTracker.formatSummary-kutsulle
2) ShiftReminderReceiver.kt:
   - Välittää en-kieliparametrin CalendarChangeTracker.formatSummary- ja formatNotificationLine-kutsuille
   - Lokalisoi ilmoituskanavan nimen (ensureNotificationChannel)
3) UiStyleHelper.kt:
   - Poistaa SOFT_INPUT_ADJUST_RESIZE deprecation -varoituksen @Suppress("DEPRECATION")-merkinnällä
4) ShiftWidgetProvider.kt:
   - Lisää ↗-merkin kotiosaston ulkopuolisten työvuorojen widget-otsikkoon
5) app/build.gradle.kts:
   - Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

MA_OLD = '            changes.isNotEmpty() -> {\n                val summary = CalendarChangeTracker.formatSummary(changes)'
MA_NEW = '            changes.isNotEmpty() -> {\n                val summary = CalendarChangeTracker.formatSummary(changes, en)'

SRR_CH_OLD = '        private fun ensureNotificationChannel(nm: NotificationManager) {\n            nm.createNotificationChannel(\n                NotificationChannel(\n                    CHANNEL_ID,\n                    "Työvuoro- ja kalenteri-ilmoitukset",\n                    NotificationManager.IMPORTANCE_HIGH\n                )\n            )\n        }'
SRR_CH_NEW = '        private fun ensureNotificationChannel(nm: NotificationManager, en: Boolean = false) {\n            nm.createNotificationChannel(\n                NotificationChannel(\n                    CHANNEL_ID,\n                    if (en) "Shift and calendar notifications" else "Työvuoro- ja kalenteri-ilmoitukset",\n                    NotificationManager.IMPORTANCE_HIGH\n                )\n            )\n        }'
SRR_POST_OLD = '            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm)\n\n            val btnBgRes ='
SRR_POST_NEW = '            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm, DemoModeHelper.isEnglish(context))\n\n            val btnBgRes ='
SRR_CAL_OLD = '            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm)\n\n            val en = DemoModeHelper.isEnglish(context)\n            val summary = CalendarChangeTracker.formatSummary(changes)\n            val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(it) }.toMutableList()'
SRR_CAL_NEW = '            val en = DemoModeHelper.isEnglish(context)\n            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm, en)\n\n            val summary = CalendarChangeTracker.formatSummary(changes, en)\n            val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(it, en) }.toMutableList()'
SRR_REQ_OLD = '            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm)\n\n            val openIntent ='
SRR_REQ_NEW = '            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager\n            ensureNotificationChannel(nm, DemoModeHelper.isEnglish(context))\n\n            val openIntent ='

USH_OLD = '            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)\n            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)\n            setDimAmount(dimAmount)'
USH_NEW = '            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)\n            @Suppress("DEPRECATION")\n            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)\n            setDimAmount(dimAmount)'

SWP_HELPER_ANCHOR = '        private fun formatDurationShort(mins: Long, en: Boolean): String {'
SWP_HELPER_NEW = '        private fun normalizeWidgetUnitToken(raw: String): String {\n            val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")\n            return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")\n        }\n\n        private fun isOtherLocationWidgetShift(context: Context, shift: WorkShift): Boolean {\n            if (shift.isAllDayLeave || shift.location.isBlank()) return false\n            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)\n            if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false\n            val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()\n            val homeTokens = homeUnitRaw\n                .split(",", ";", "|")\n                .map { normalizeWidgetUnitToken(it) }\n                .filter { it.length >= 2 }\n            if (homeTokens.isEmpty()) return false\n\n            val candidates = listOf(shift.location, shift.title)\n                .map { normalizeWidgetUnitToken(it) }\n                .filter { it.isNotEmpty() }\n            if (candidates.isEmpty()) return false\n\n            val matchesHome = candidates.any { cand ->\n                homeTokens.any { h ->\n                    cand.contains(h) || (cand.length >= 3 && h.contains(cand))\n                }\n            }\n            return !matchesHome\n        }\n\n        private fun formatDurationShort(mins: Long, en: Boolean): String {'
SWP_LINE_OLD = '                val timePart = "${displayShift.start.format(FMT_TIME)}–${displayShift.end.format(FMT_TIME)}"\n                mainLine = "$dayPrefix $timePart"'
SWP_LINE_NEW = '                val timePart = "${displayShift.start.format(FMT_TIME)}–${displayShift.end.format(FMT_TIME)}"\n                val isOtherLoc = isOtherLocationWidgetShift(context, displayShift)\n                mainLine = if (isOtherLoc) "↗ $dayPrefix $timePart" else "$dayPrefix $timePart"'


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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = replace_once(text, MA_OLD, MA_NEW, "MainActivity: en-parametri CalendarChangeTracker.formatSummary-kutsulle")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = replace_once(text, SRR_CH_OLD, SRR_CH_NEW, "ShiftReminderReceiver: lokalisoitu ilmoituskanavan nimi")
    text = replace_once(text, SRR_POST_OLD, SRR_POST_NEW, "ShiftReminderReceiver: en-parametri postCustomStampNotification-kanavakutsuun")
    text = replace_once(text, SRR_CAL_OLD, SRR_CAL_NEW, "ShiftReminderReceiver: en-parametri kalenterimuutosilmoitukseen")
    text = replace_once(text, SRR_REQ_OLD, SRR_REQ_NEW, "ShiftReminderReceiver: en-parametri toiveilmoituksen kanavakutsuun")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = replace_once(text, USH_OLD, USH_NEW, "UiStyleHelper: @Suppress(\"DEPRECATION\") SOFT_INPUT_ADJUST_RESIZE-riville")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = replace_once(text, SWP_HELPER_ANCHOR, SWP_HELPER_NEW, "ShiftWidgetProvider: kotiosastovertailun apufunktiot")
    text = replace_once(text, SWP_LINE_OLD, SWP_LINE_NEW, "ShiftWidgetProvider: ↗-merkki kotiosaston ulkopuolisille vuoroille")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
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
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    for filename, fn in [
        ("MainActivity.kt", patch_main_activity),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
