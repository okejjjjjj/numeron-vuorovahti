#!/usr/bin/env python3
# Numeron Vuorovahti - Muistutusajan (reminder_minutes) ja hälytysajastuksen korjaus (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - Tarkistaa ACTION_SHIFT_REMINDER-vastaanotossa nykyisen shift_reminders_enabled- ja
#      reminder_minutes-asetuksen ENNEN vuoron merkitsemistä ilmoitetuksi (markShiftReminderNotified)
#    - Jos muistutukset on kytketty pois tai vanha hälytys laukeaa yli (reminder_minutes + 2) min
#      ennen vuoron alkua/loppua, hälytys hylätään näyttämättä ja ajastus päivitetään
# 2. ShiftReminderScheduler.kt:
#    - Lisää synchronized(scheduleLock) -lukon cancelAllShiftReminders()- ja scheduleShiftReminders()-
#      metodeihin, jotta rinnakkaiset kutsut eivät hukkaa vanhojen hälytysten reqCode-tunnisteita
#    - Korjaa puuttuvat aaltosulut kalenterihaun varapolussa:
#      "%$CalendarSyncHelper.EVENT_DESCRIPTION_TAG%" -> "%${CalendarSyncHelper.EVENT_DESCRIPTION_TAG}%"
# 3. DemoModeHelper.kt:
#    - clearDemoDataOnExit() kutsuu CalendarSyncHelper.cancelAllShiftReminders(appCtx) ennen
#      scheduled_alarm_req_codes-avaimen poistoa, ettei hälytyksiä jää orvoiksi AlarmManageriin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


# 1. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """            val appCtx = context.applicationContext
            val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)

            markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs"""

    new_block = """            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("shift_reminders_enabled", true)) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs

            // Hylätään vanhan reminder_minutes-asetuksen mukaiset liian aikaiset hälytykset
            // (esim. vanha 30 min hälytys kun asetukseksi on vaihdettu 15 min) merkitsemättä vuoroa ilmoitetuksi.
            val currentReminderMins = prefs.getInt("reminder_minutes", 30).coerceIn(1, 240)
            val maxAllowedLeadMs = (currentReminderMins + 2L) * 60_000L
            if (targetTimeMs > 0L && (targetTimeMs - System.currentTimeMillis()) > maxAllowedLeadMs) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }"""

    if "val maxAllowedLeadMs =" not in text and old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: tarkistaa shift_reminders_enabled & reminder_minutes ennen ilmoitusta")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. ShiftReminderScheduler.kt
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_header = """    private const val PREFS_NAME = "NumeronPrefs"
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME"""
    new_header = """    private const val PREFS_NAME = "NumeronPrefs"
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
    private val scheduleLock = Any()"""
    if "private val scheduleLock = Any()" not in text and old_header in text:
        text = text.replace(old_header, new_header, 1)

    old_cancel_sig = """    fun cancelAllShiftReminders(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""
    new_cancel_sig = """    fun cancelAllShiftReminders(context: Context) = synchronized(scheduleLock) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""
    if "fun cancelAllShiftReminders(context: Context) = synchronized(scheduleLock)" not in text and old_cancel_sig in text:
        text = text.replace(old_cancel_sig, new_cancel_sig, 1)

    old_sched_sig = """    fun scheduleShiftReminders(context: Context, calendarId: Long? = CalendarSyncHelper.getTargetCalendarId(context)) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val remindersEnabled = prefs.getBoolean("shift_reminders_enabled", true)
        val guardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        if (!remindersEnabled && !guardEnabled) {
            cancelAllShiftReminders(context)
            return
        }"""
    new_sched_sig = """    fun scheduleShiftReminders(context: Context, calendarId: Long? = CalendarSyncHelper.getTargetCalendarId(context)) = synchronized(scheduleLock) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val remindersEnabled = prefs.getBoolean("shift_reminders_enabled", true)
        val guardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        if (!remindersEnabled && !guardEnabled) {
            cancelAllShiftReminders(context)
            return@synchronized
        }"""
    if "fun scheduleShiftReminders(context: Context, calendarId: Long? = CalendarSyncHelper.getTargetCalendarId(context)) = synchronized(scheduleLock)" not in text and old_sched_sig in text:
        text = text.replace(old_sched_sig, new_sched_sig, 1)

    old_tag_bug = '"%$CalendarSyncHelper.EVENT_DESCRIPTION_TAG%"'
    new_tag_fix = '"%${CalendarSyncHelper.EVENT_DESCRIPTION_TAG}%"'
    if old_tag_bug in text:
        text = text.replace(old_tag_bug, new_tag_fix, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: synchronized(scheduleLock) & kalenterihaun tagi-interpolaatio")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 3. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_demo_exit = """    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        CalendarSyncHelper.clearCachedShifts(appCtx)"""
    new_demo_exit = """    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        CalendarSyncHelper.cancelAllShiftReminders(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)"""
    if "CalendarSyncHelper.cancelAllShiftReminders(appCtx)" not in text and old_demo_exit in text:
        text = text.replace(old_demo_exit, new_demo_exit, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: peruuttaa hälytykset ennen demotilasta poistumista")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    for fname, fn in [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
