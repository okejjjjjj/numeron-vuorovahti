#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 2: Kalenteritekstien siivous, migraatiolippu &
# CalendarSyncHelperin muistutus-wrapperien poisto (patch.py)
#
# 1. SettingsSystemHelper.kt:
#    - Siistii CalendarOption.toString()-muotoilun: jättää tyhjän tai kalenterin nimeä
#      toistavan accountName-kentän pois ("$name [$typeTag]" ilman tyhjiä sulkeita)
#    - Ohjaa cancelAllShiftReminders-kutsun suoraan ShiftReminderScheduler-objektiin
# 2. CalendarSyncHelper.kt:
#    - Lisää @Volatile legacyShiftsMigrated -lipun, jottei loadCachedShifts(),
#      hasCachedShifts() ja saveCachedShifts() tee toistuvia SharedPreferences-hakuja
#      vanhalle cached_work_shifts_json-avaimelle
#    - Poistaa 3 yksirivistä välitysmetodia (canScheduleExactAlarms,
#      cancelAllShiftReminders, scheduleShiftReminders) ja päivittää sisäisen kutsun
# 3. Kutsupaikat (CalendarChangeTracker.kt, DemoModeHelper.kt, MainActivity.kt,
#    NativeShiftsView.kt, SettingsDialogHelper.kt, ShiftReminderReceiver.kt):
#    - Ohjaa kaikki canScheduleExactAlarms-, cancelAllShiftReminders- ja
#      scheduleShiftReminders-kutsut suoraan ShiftReminderScheduler-objektiin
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


# 1. SettingsSystemHelper.kt
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_to_string = """    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else localTag
        return "$name ($accountName) [$typeTag]"
    }"""

    new_to_string = """    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else localTag
        val acct = accountName.trim()
        return if (acct.isEmpty() || acct.equals(name.trim(), ignoreCase = true)) {
            "$name [$typeTag]"
        } else {
            "$name ($acct) [$typeTag]"
        }
    }"""

    if old_to_string in text:
        text = text.replace(old_to_string, new_to_string, 1)

    text = text.replace(
        "CalendarSyncHelper.cancelAllShiftReminders(",
        "ShiftReminderScheduler.cancelAllShiftReminders(",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: CalendarOption.toString() & ShiftReminderScheduler")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 2. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fields = """    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null"""
    new_fields = """    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null
    @Volatile
    private var legacyShiftsMigrated: Boolean = false"""
    if "legacyShiftsMigrated" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_clear_legacy = """        try {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("cached_work_shifts_json")
                .apply()
        } catch (_: Exception) {
        }"""
    new_clear_legacy = """        if (!legacyShiftsMigrated) {
            try {
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove("cached_work_shifts_json")
                    .apply()
            } catch (_: Exception) {
            }
            legacyShiftsMigrated = true
        }"""
    if old_clear_legacy in text:
        text = text.replace(old_clear_legacy, new_clear_legacy, 1)

    old_save_legacy = """        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("cached_work_shifts_json")) {
            prefs.edit().remove("cached_work_shifts_json").apply()
        }"""
    new_save_legacy = """        if (!legacyShiftsMigrated) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains("cached_work_shifts_json")) {
                prefs.edit().remove("cached_work_shifts_json").apply()
            }
            legacyShiftsMigrated = true
        }"""
    if old_save_legacy in text:
        text = text.replace(old_save_legacy, new_save_legacy, 1)

    old_has_legacy = """        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !legacyRaw.isNullOrBlank()"""
    new_has_legacy = """        if (legacyShiftsMigrated) return false
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        if (legacyRaw.isNullOrBlank()) {
            legacyShiftsMigrated = true
            return false
        }
        return true"""
    if old_has_legacy in text:
        text = text.replace(old_has_legacy, new_has_legacy, 1)

    old_load_legacy = """            } else {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            }"""
    new_load_legacy = """            } else if (!legacyShiftsMigrated) {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                legacyShiftsMigrated = true
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            } else {
                cachedShiftsModMs = -1L
                cachedShiftsFileLen = -1L
                cachedShiftsRawJson = null
                cachedShiftsList = null
                null
            }"""
    if old_load_legacy in text:
        text = text.replace(old_load_legacy, new_load_legacy, 1)

    old_internal_call = """        if (deletedCount > 0) {
            CalendarChangeTracker.clearChanges(context)
            scheduleShiftReminders(context, calendarId)
        }"""
    new_internal_call = """        if (deletedCount > 0) {
            CalendarChangeTracker.clearChanges(context)
            ShiftReminderScheduler.scheduleShiftReminders(context, calendarId)
        }"""
    if old_internal_call in text:
        text = text.replace(old_internal_call, new_internal_call, 1)

    old_wrappers = """    fun canScheduleExactAlarms(context: Context): Boolean =
        ShiftReminderScheduler.canScheduleExactAlarms(context)

    fun cancelAllShiftReminders(context: Context) =
        ShiftReminderScheduler.cancelAllShiftReminders(context)

    fun scheduleShiftReminders(context: Context, calendarId: Long? = getTargetCalendarId(context)) =
        ShiftReminderScheduler.scheduleShiftReminders(context, calendarId)

"""
    if old_wrappers in text:
        text = text.replace(old_wrappers, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: legacyShiftsMigrated-lippu & 3 välitysmetodia poistettu")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 3. Kutsupaikat -> suoraan ShiftReminderScheduler
CALLER_FILES = [
    "CalendarChangeTracker.kt",
    "DemoModeHelper.kt",
    "MainActivity.kt",
    "NativeShiftsView.kt",
    "SettingsDialogHelper.kt",
    "ShiftReminderReceiver.kt",
]

REMINDER_REPLACEMENTS = [
    ("CalendarSyncHelper.canScheduleExactAlarms(", "ShiftReminderScheduler.canScheduleExactAlarms("),
    ("CalendarSyncHelper.cancelAllShiftReminders(", "ShiftReminderScheduler.cancelAllShiftReminders("),
    ("CalendarSyncHelper.scheduleShiftReminders(", "ShiftReminderScheduler.scheduleShiftReminders("),
]


def patch_caller_file(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old_s, new_s in REMINDER_REPLACEMENTS:
        text = text.replace(old_s, new_s)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: ShiftReminderScheduler-suorakutsut")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for fname in CALLER_FILES:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if patch_caller_file(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
