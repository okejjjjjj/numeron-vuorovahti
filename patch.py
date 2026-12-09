#!/usr/bin/env python3
# Numeron Vuorovahti - MainActivity.kt-korjaus & vuoromuutosilmoitukset ilman kalenterisynkronointia (patch.py)
#
# 1. MainActivity.kt:
#    - Korjaa maybeShowDemoWelcomeCard()-funktion:
#      * UiStyleHelper.createBottomSheetDialog(this, root) (contentView annetaan kutsussa, ei setContentView)
#      * UiStyleHelper.rippleHairlineBg(..., strokeHex = null) (poistaa virheellisen rippleRoundedBg-viittauksen)
#    - Huomioi notify_shift_changes_enabled ilmoituslupapyynnössä
# 2. ShiftReminderReceiver.kt:
#    - Lisää notify_shift_changes_enabled (oletus true) taustasynkronoinnin ehtoihin
#    - Kun kalenterisynkronointi on pois päältä, vertaa taustahaussa uusia vuoroja aiemmin välimuistiin
#      tallennettuihin vuoroihin, kirjaa muutokset CalendarChangeTracker.mergeChanges()-metodilla
#      (calendarId = 0L) ja lähettää normaalin muutosilmoituksen
# 3. CalendarChangeTracker.kt:
#    - Piilottaa Hallitse muutoksia -dialogissa Muokkaa/Kumoa-napit paikallisilta (calendarId == 0L)
#      muutoksilta, joilla ei ole tapahtumaa Androidin kalenterissa
# 4. SettingsNotifTabBuilder.kt & SettingsDialogHelper.kt:
#    - Lisää Ilmoitukset-välilehdelle kytkimen "Ilmoita uusista ja muuttuneista vuoroista"
#      (notify_shift_changes_enabled, oletus päällä)
# 5. values-fi/strings.xml & values/strings.xml:
#    - Lisää uuden asetuskytkimen tekstit suomeksi ja englanniksi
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


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if f"import {imp}" not in text]
    if not missing:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        ins = [f"import {imp}" for imp in missing]
        lines = lines[: last_imp_idx + 1] + ins + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def upsert_string(text: str, key: str, value: str) -> str:
    pattern = rf'(<string name="{re.escape(key)}">)[^<]*(</string>)'
    if re.search(pattern, text):
        return re.sub(pattern, lambda m: f"{m.group(1)}{value}{m.group(2)}", text, count=1)
    if "</resources>" in text:
        return text.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    return text


# 1. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1a. Fix createBottomSheetDialog(this) -> createBottomSheetDialog(this, root)
    old_dialog_init = """        fun dp(v: Int): Int = UiStyleHelper.dp(this, v)
        val dialog = UiStyleHelper.createBottomSheetDialog(this)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(this))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this))
        val accentHex = UiStyleHelper.accentHex(this)
        val altBg = UiStyleHelper.cardAltHex(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }"""

    new_dialog_init = """        fun dp(v: Int): Int = UiStyleHelper.dp(this, v)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(this))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this))
        val accentHex = UiStyleHelper.accentHex(this)
        val altBg = UiStyleHelper.cardAltHex(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        val dialog = UiStyleHelper.createBottomSheetDialog(this, root)"""

    if old_dialog_init in text:
        text = text.replace(old_dialog_init, new_dialog_init, 1)

    text = text.replace(
        "        dialog.setContentView(root)\n        dialog.show()",
        "        dialog.show()",
    )

    # 1b. Fix rippleRoundedBg -> rippleHairlineBg(..., rippleHex = "#44FFFFFF", strokeHex = null)
    text = text.replace(
        "UiStyleHelper.rippleRoundedBg(this@MainActivity, accentHex, 12f)",
        'UiStyleHelper.rippleHairlineBg(this@MainActivity, accentHex, 12f, rippleHex = "#44FFFFFF", strokeHex = null)',
    )

    # 1c. Include notify_shift_changes_enabled in requestNeededPermissionsForSettings
    old_need_notif = """        val needNotifications = prefs.getBoolean("shift_reminders_enabled", true) ||
            prefs.getBoolean("forgotten_stamp_guard_enabled", true) ||
            prefs.getBoolean("track_requests", true) ||
            needCalendar"""

    new_need_notif = """        val needNotifications = prefs.getBoolean("shift_reminders_enabled", true) ||
            prefs.getBoolean("forgotten_stamp_guard_enabled", true) ||
            prefs.getBoolean("track_requests", true) ||
            prefs.getBoolean("notify_shift_changes_enabled", true) ||
            needCalendar"""

    if "notify_shift_changes_enabled" not in text and old_need_notif in text:
        text = text.replace(old_need_notif, new_need_notif, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 2. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "java.time.YearMonth",
            "java.time.ZoneOffset",
            "java.util.UUID",
        ],
    )

    # 2a. ensureBackgroundSyncScheduled: include notify_shift_changes_enabled
    old_sched_flags = """            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests) {"""

    new_sched_flags = """            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)
            val notifyShiftChanges = prefs.getBoolean("notify_shift_changes_enabled", true)

            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {"""

    if old_sched_flags in text:
        text = text.replace(old_sched_flags, new_sched_flags, 1)

    # 2b. BackgroundSyncWorker: include notify_shift_changes_enabled & local diff when !syncCalendar
    old_worker_flags = """        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val trackRequests = prefs.getBoolean("track_requests", true)

        if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests) {"""

    new_worker_flags = """        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val trackRequests = prefs.getBoolean("track_requests", true)
        val notifyShiftChanges = prefs.getBoolean("notify_shift_changes_enabled", true)

        if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {"""

    if old_worker_flags in text:
        text = text.replace(old_worker_flags, new_worker_flags, 1)

    old_need_shifts = "        val needShifts = syncCalendar || shiftReminders || forgottenGuard"
    new_need_shifts = "        val needShifts = syncCalendar || shiftReminders || forgottenGuard || notifyShiftChanges"
    if new_need_shifts not in text and old_need_shifts in text:
        text = text.replace(old_need_shifts, new_need_shifts, 1)

    old_detect_block = """        if (syncResult != null) {
            val detectedChanges = if (needShifts) {
                val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                    appContext,
                    syncResult.fetchedMonths,
                    syncResult.shifts,
                    updateWidgets = false
                )
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(
                        appContext,
                        calId,
                        mergedShifts,
                        syncedMonths = syncResult.fetchedMonths
                    )
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    emptyList()
                }
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                calChanges
            } else {
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                emptyList()
            }

            if (detectedChanges.isNotEmpty()) {
                ShiftReminderReceiver.showCalendarChangesNotification(appContext, detectedChanges)
            }"""

    new_detect_block = """        if (syncResult != null) {
            val detectedChanges = if (needShifts) {
                val previousShifts = if (!syncCalendar && notifyShiftChanges) {
                    CalendarSyncHelper.loadCachedShifts(appContext)
                } else {
                    null
                }
                val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                    appContext,
                    syncResult.fetchedMonths,
                    syncResult.shifts,
                    updateWidgets = false
                )
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(
                        appContext,
                        calId,
                        mergedShifts,
                        syncedMonths = syncResult.fetchedMonths
                    )
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    if (previousShifts != null && notifyShiftChanges) {
                        val localDiff = detectLocalShiftChanges(
                            previousShifts = previousShifts,
                            newShifts = mergedShifts,
                            fetchedMonths = syncResult.fetchedMonths
                        )
                        if (localDiff.isNotEmpty()) {
                            CalendarChangeTracker.mergeChanges(appContext, localDiff)
                        }
                        localDiff
                    } else {
                        emptyList()
                    }
                }
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                calChanges
            } else {
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                emptyList()
            }

            if (detectedChanges.isNotEmpty() && notifyShiftChanges) {
                ShiftReminderReceiver.showCalendarChangesNotification(appContext, detectedChanges)
            }"""

    if "detectLocalShiftChanges(" not in text and old_detect_block in text:
        text = text.replace(old_detect_block, new_detect_block, 1)

    old_cleanup_anchor = "    private fun cleanupAppCaches(context: Context) {"
    new_diff_helper = """    private fun detectLocalShiftChanges(
        previousShifts: List<WorkShift>,
        newShifts: List<WorkShift>,
        fetchedMonths: Set<YearMonth>
    ): List<CalendarChangeItem> {
        if (fetchedMonths.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val today = java.time.LocalDate.now()

        fun shiftKey(ws: WorkShift): String =
            "${ws.start.toLocalDate()}|${if (ws.isAllDayLeave) "L" else "W"}"

        fun toEpochMs(ws: WorkShift): Pair<Long, Long> {
            return if (ws.isAllDayLeave) {
                val s = ws.start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                val e = ws.end.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                s to e
            } else {
                val s = ws.start.atZone(zone).toInstant().toEpochMilli()
                val e = ws.end.atZone(zone).toInstant().toEpochMilli()
                s to e
            }
        }

        fun inScope(ws: WorkShift): Boolean {
            val d = ws.start.toLocalDate()
            return !d.isBefore(today) && YearMonth.from(d) in fetchedMonths
        }

        val prevMap = previousShifts.filter(::inScope).groupBy(::shiftKey)
        val newMap = newShifts.filter(::inScope).groupBy(::shiftKey)
        val allKeys = (prevMap.keys + newMap.keys).sorted()
        val changes = mutableListOf<CalendarChangeItem>()

        for (key in allKeys) {
            val prevList = prevMap[key].orEmpty().sortedBy { it.start }
            val newList = newMap[key].orEmpty().sortedBy { it.start }
            val maxLen = maxOf(prevList.size, newList.size)
            for (i in 0 until maxLen) {
                val p = prevList.getOrNull(i)
                val n = newList.getOrNull(i)
                when {
                    p == null && n != null -> {
                        val (sMs, eMs) = toEpochMs(n)
                        changes.add(
                            CalendarChangeItem(
                                id = "local_${UUID.randomUUID()}",
                                type = ChangeType.ADDED,
                                calendarId = 0L,
                                eventId = null,
                                title = n.title,
                                startMs = sMs,
                                endMs = eMs,
                                isAllDay = n.isAllDayLeave,
                                location = n.location,
                                description = n.description
                            )
                        )
                    }
                    p != null && n == null -> {
                        val (sMs, eMs) = toEpochMs(p)
                        changes.add(
                            CalendarChangeItem(
                                id = "local_${UUID.randomUUID()}",
                                type = ChangeType.REMOVED,
                                calendarId = 0L,
                                eventId = null,
                                title = p.title,
                                startMs = sMs,
                                endMs = eMs,
                                isAllDay = p.isAllDayLeave,
                                location = p.location,
                                description = p.description,
                                prevTitle = p.title,
                                prevStartMs = sMs,
                                prevEndMs = eMs,
                                prevIsAllDay = p.isAllDayLeave,
                                prevLocation = p.location,
                                prevDescription = p.description
                            )
                        )
                    }
                    p != null && n != null -> {
                        val changed = p.start != n.start ||
                            p.end != n.end ||
                            p.title.trim() != n.title.trim() ||
                            p.location.trim() != n.location.trim()
                        if (changed) {
                            val (psMs, peMs) = toEpochMs(p)
                            val (nsMs, neMs) = toEpochMs(n)
                            changes.add(
                                CalendarChangeItem(
                                    id = "local_${UUID.randomUUID()}",
                                    type = ChangeType.MODIFIED,
                                    calendarId = 0L,
                                    eventId = null,
                                    title = n.title,
                                    startMs = nsMs,
                                    endMs = neMs,
                                    isAllDay = n.isAllDayLeave,
                                    location = n.location,
                                    description = n.description,
                                    prevTitle = p.title,
                                    prevStartMs = psMs,
                                    prevEndMs = peMs,
                                    prevIsAllDay = p.isAllDayLeave,
                                    prevLocation = p.location,
                                    prevDescription = p.description
                                )
                            )
                        }
                    }
                }
            }
        }
        return changes
    }

    private fun cleanupAppCaches(context: Context) {"""

    if "private fun detectLocalShiftChanges(" not in text and old_cleanup_anchor in text:
        text = text.replace(old_cleanup_anchor, new_diff_helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 3. CalendarChangeTracker.kt
def patch_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_btn_add = """                if (item.type != ChangeType.REMOVED) {
                    btnRow.addView(btnEdit)
                }
                btnRow.addView(btnRevert)
                card.addView(btnRow)"""

    new_btn_add = """                val isLocalOnly = item.calendarId == 0L
                if (!isLocalOnly) {
                    if (item.type != ChangeType.REMOVED && item.calendarId > 0L) {
                        btnRow.addView(btnEdit)
                    }
                    btnRow.addView(btnRevert)
                    card.addView(btnRow)
                }"""

    if "val isLocalOnly = item.calendarId == 0L" not in text and old_btn_add in text:
        text = text.replace(old_btn_add, new_btn_add, 1)

    old_revert_all_cond = "        if (changes.isNotEmpty()) {\n            val btnRevertAll = Button(context).apply {"
    new_revert_all_cond = "        if (changes.any { it.calendarId != 0L }) {\n            val btnRevertAll = Button(context).apply {"
    if old_revert_all_cond in text:
        text = text.replace(old_revert_all_cond, new_revert_all_cond, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# 4. SettingsNotifTabBuilder.kt
def patch_notif_tab_builder(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_res_field = "    val switchTrackRequests: Switch,"
    new_res_field = (
        "    val switchTrackRequests: Switch,\n"
        "    val switchNotifyShiftChanges: Switch,"
    )
    if "val switchNotifyShiftChanges: Switch," not in text and old_res_field in text:
        text = text.replace(old_res_field, new_res_field, 1)

    old_param = "        initialTrackRequests: Boolean\n    ): SettingsNotifTabResult {"
    new_param = (
        "        initialTrackRequests: Boolean,\n"
        "        initialNotifyShiftChanges: Boolean\n"
        "    ): SettingsNotifTabResult {"
    )
    if "initialNotifyShiftChanges: Boolean" not in text and old_param in text:
        text = text.replace(old_param, new_param, 1)

    old_toggle = """        val switchTrackRequests = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initialTrackRequests
        )"""

    new_toggle = """        val switchTrackRequests = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initialTrackRequests
        )

        val switchNotifyShiftChanges = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_title),
            subtitle = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_sub),
            initialChecked = initialNotifyShiftChanges
        )"""

    if "val switchNotifyShiftChanges = ui.createToggleRow(" not in text and old_toggle in text:
        text = text.replace(old_toggle, new_toggle, 1)

    old_ret = "            switchTrackRequests = switchTrackRequests,"
    new_ret = (
        "            switchTrackRequests = switchTrackRequests,\n"
        "            switchNotifyShiftChanges = switchNotifyShiftChanges,"
    )
    if "switchNotifyShiftChanges = switchNotifyShiftChanges," not in text and old_ret in text:
        text = text.replace(old_ret, new_ret, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsNotifTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsNotifTabBuilder.kt")
    return False


# 5. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_init = """        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests"""

    new_init = """        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val initialNotifyShiftChanges = prefs.getBoolean("notify_shift_changes_enabled", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests || initialNotifyShiftChanges"""

    if "initialNotifyShiftChanges" not in text and old_init in text:
        text = text.replace(old_init, new_init, 1)

    old_call = "            initialTrackRequests = initialTrackRequests\n        )"
    new_call = (
        "            initialTrackRequests = initialTrackRequests,\n"
        "            initialNotifyShiftChanges = initialNotifyShiftChanges\n"
        "        )"
    )
    if "initialNotifyShiftChanges = initialNotifyShiftChanges" not in text and old_call in text:
        text = text.replace(old_call, new_call, 1)

    old_extract = "        val switchTrackRequests = notifTab.switchTrackRequests"
    new_extract = (
        "        val switchTrackRequests = notifTab.switchTrackRequests\n"
        "        val switchNotifyShiftChanges = notifTab.switchNotifyShiftChanges"
    )
    if "val switchNotifyShiftChanges = notifTab.switchNotifyShiftChanges" not in text and old_extract in text:
        text = text.replace(old_extract, new_extract, 1)

    old_unsaved = "                switchTrackRequests.isChecked != initialTrackRequests ||"
    new_unsaved = (
        "                switchTrackRequests.isChecked != initialTrackRequests ||\n"
        "                switchNotifyShiftChanges.isChecked != initialNotifyShiftChanges ||"
    )
    if "switchNotifyShiftChanges.isChecked != initialNotifyShiftChanges" not in text and old_unsaved in text:
        text = text.replace(old_unsaved, new_unsaved, 1)

    old_new_val = "            val newTrackRequests = switchTrackRequests.isChecked"
    new_new_val = (
        "            val newTrackRequests = switchTrackRequests.isChecked\n"
        "            val newNotifyShiftChanges = switchNotifyShiftChanges.isChecked"
    )
    if "val newNotifyShiftChanges = switchNotifyShiftChanges.isChecked" not in text and old_new_val in text:
        text = text.replace(old_new_val, new_new_val, 1)

    old_put = '                    .putBoolean("track_requests", newTrackRequests)'
    new_put = (
        '                    .putBoolean("track_requests", newTrackRequests)\n'
        '                    .putBoolean("notify_shift_changes_enabled", newNotifyShiftChanges)'
    )
    if 'putBoolean("notify_shift_changes_enabled"' not in text and old_put in text:
        text = text.replace(old_put, new_put, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 6. strings.xml (FI & EN)
STRINGS_FI = [
    ("settings_notify_shift_changes_title", "Ilmoita uusista ja muuttuneista vuoroista"),
    ("settings_notify_shift_changes_sub", "Lähettää ilmoituksen uusista, muuttuneista tai poistuneista työvuoroista myös ilman kalenterisynkronointia."),
]

STRINGS_EN = [
    ("settings_notify_shift_changes_title", "Notify about new and changed shifts"),
    ("settings_notify_shift_changes_sub", "Sends a notification when shifts are added, modified, or removed — even without calendar sync."),
]


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    pairs = STRINGS_FI if is_fi else STRINGS_EN
    for key, val in pairs:
        text = upsert_string(text, key, val)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("MainActivity.kt", patch_main_activity),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("CalendarChangeTracker.kt", patch_change_tracker),
        ("SettingsNotifTabBuilder.kt", patch_notif_tab_builder),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
