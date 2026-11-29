#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Tarkat leimaushälytykset & ulosleimauksen luotettavuus (patch_exact_alarms.py):
1. AndroidManifest.xml:
   - Lisää SCHEDULE_EXACT_ALARM-käyttöoikeuden tarkan ajan leimausmuistutuksille
   - Lisää ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -vastaanoton ShiftReminderReceiverille
2. CalendarSyncHelper.kt:
   - Lisää canScheduleExactAlarms(context) -tarkistuksen (API 31+)
   - Muuttaa setExactAlarmSafe() ja setForgottenGuardAlarmSafe() käyttämään setExactAndAllowWhileIdle()
     kun tarkat hälytykset on sallittu (varapolkuna setAndAllowWhileIdle)
   - Korjaa juuri päättyneen vuoron suodatuksen (endMs <= now - guardWindowMs), jottei
     "Unohditko leimata ulos?" -turvavahti peruunnu jos synkka ajetaan vuoron lopun ja turvavahdin välissä
   - Lisää ulosleimausmuistutukselle myöhästymisen turvaverkon (notified_ongoing_end_ms)
3. ShiftReminderReceiver.kt:
   - Tallentaa notified_ongoing_end_ms ulosleimausmuistutuksen lauetessa (estää tuplalähetyksen)
   - Ajastaa hälytykset heti uudelleen tarkan hälytyksen luvan muuttuessa
4. SettingsDialogHelper.kt:
   - Lisää "Tarkat hälytykset" -tilarivin Tila ja aikataulut -korttiin suoralla pikavalinnalla järjestelmäasetuksiin
5. app/build.gradle.kts:
   - Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app/src/main") / filename,
        Path("src/main") / filename,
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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old not in content:
        print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
        return content
    print(f"  [PÄIVITETTY] {label}")
    return content.replace(old, new, 1)


def patch_android_manifest(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "android.permission.SCHEDULE_EXACT_ALARM" not in text:
        text = replace_once(
            text,
            '    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />',
            '    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />\n'
            '    <uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" />',
            "AndroidManifest: SCHEDULE_EXACT_ALARM-käyttöoikeus"
        )
    else:
        print("  [OK - jo sovellettu] AndroidManifest: SCHEDULE_EXACT_ALARM-käyttöoikeus")

    if "SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" not in text:
        text = replace_once(
            text,
            '                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />',
            '                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />\n'
            '                <action android:name="android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" />',
            "AndroidManifest: ShiftReminderReceiver kuuntelee exact alarm -luvan muutosta"
        )
    else:
        print("  [OK - jo sovellettu] AndroidManifest: exact alarm -intent-filter")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää canScheduleExactAlarms(context) apufunktio ennen cancelAllShiftReminders
    old_cancel_sig = "    fun cancelAllShiftReminders(context: Context) {"
    new_cancel_sig = """    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    fun cancelAllShiftReminders(context: Context) {"""
    text = replace_once(
        text,
        old_cancel_sig,
        new_cancel_sig,
        "CalendarSyncHelper: canScheduleExactAlarms()-apufunktio"
    )

    # 2. Säilytä juuri päättynyt vuoro guardWindowMs verran (jotta ulosleimauksen turvavahti ja myöhästynyt ulosleimaus toimivat)
    old_time_window = """        val now = System.currentTimeMillis()
        val twoWeeksAhead = now + 14L * 24 * 60 * 60 * 1000L"""
    new_time_window = """        val now = System.currentTimeMillis()
        val guardWindowMs = (guardDelayMins + 15L) * 60_000L
        val minEndMs = now - guardWindowMs
        val twoWeeksAhead = now + 14L * 24 * 60 * 60 * 1000L"""
    text = replace_once(
        text,
        old_time_window,
        new_time_window,
        "CalendarSyncHelper: guardWindowMs-liukuma juuri päättyneille vuoroille"
    )

    text = replace_once(
        text,
        "                if (endMs <= now || startMs >= twoWeeksAhead) continue",
        "                if (endMs <= minEndMs || startMs >= twoWeeksAhead) continue",
        "CalendarSyncHelper: välimuistivuorojen endMs <= minEndMs suodatus"
    )
    text = replace_once(
        text,
        '            val selectionArgs = arrayOf(calendarId.toString(), "%$EVENT_DESCRIPTION_TAG%", now.toString(), twoWeeksAhead.toString())',
        '            val selectionArgs = arrayOf(calendarId.toString(), "%$EVENT_DESCRIPTION_TAG%", minEndMs.toString(), twoWeeksAhead.toString())',
        "CalendarSyncHelper: kalenterikyselyn minEndMs suodatus"
    )

    # 3. Ulosleimauksen myöhästymisen turvaverkko + shiftEndMs-parametri
    old_end_block = """                if (remindersEnabled) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(context, alarmManager, endTrigger, current.displayTitle, endStr, isEnding = true)
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"
                        }
                    }
                }"""

    new_end_block = """                if (remindersEnabled) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"
                        }
                    } else if (now <= current.endMs + 10L * 60_000L && now >= current.startMs) {
                        // Vuoro on päättymässä tai juuri päättynyt eikä ulosleimausmuistutusta ole vielä lähetetty
                        val alreadyNotifiedEnd = prefs.getLong("notified_ongoing_end_ms", 0L)
                        if (alreadyNotifiedEnd != current.endMs) {
                            prefs.edit().putLong("notified_ongoing_end_ms", current.endMs).apply()
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false
                            )
                        }
                    }
                }"""

    text = replace_once(
        text,
        old_end_block,
        new_end_block,
        "CalendarSyncHelper: ulosleimausmuistutuksen myöhästymisen turvaverkko"
    )

    # 4. setExactAlarmSafe -> setExactAndAllowWhileIdle kun lupa sallittu + SHIFT_END_MS
    old_exact_fn = """    private fun setExactAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L
    ): Int {
        val reqCode = ((triggerMs / 60_000L).toInt() * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_SHIFT_REMINDER
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
        return reqCode
    }"""

    new_exact_fn = """    private fun setExactAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L,
        shiftEndMs: Long = 0L
    ): Int {
        val reqCode = ((triggerMs / 60_000L).toInt() * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_SHIFT_REMINDER
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
            if (shiftEndMs > 0L) {
                putExtra("SHIFT_END_MS", shiftEndMs)
            }
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (canScheduleExactAlarms(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
        return reqCode
    }"""

    text = replace_once(
        text,
        old_exact_fn,
        new_exact_fn,
        "CalendarSyncHelper: setExactAlarmSafe käyttää setExactAndAllowWhileIdle()"
    )

    # 5. setForgottenGuardAlarmSafe -> setExactAndAllowWhileIdle kun lupa sallittu
    old_guard_schedule = """        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
        return reqCode
    }
}"""

    new_guard_schedule = """        try {
            if (canScheduleExactAlarms(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
        return reqCode
    }
}"""

    text = replace_once(
        text,
        old_guard_schedule,
        new_guard_schedule,
        "CalendarSyncHelper: setForgottenGuardAlarmSafe käyttää setExactAndAllowWhileIdle()"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Kuuntele exact alarm -luvan muutosta ShiftReminderReceiver.onReceive:ssä
    old_on_receive = """        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CalendarSyncHelper.scheduleShiftReminders(context)
            ensureBackgroundSyncScheduled(context)
        }"""

    new_on_receive = """        val action = intent.action
        val exactAlarmChanged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            action == android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED || exactAlarmChanged) {
            CalendarSyncHelper.scheduleShiftReminders(context)
            ensureBackgroundSyncScheduled(context)
        }"""

    text = replace_once(
        text,
        old_on_receive,
        new_on_receive,
        "ShiftReminderReceiver: ajasta hälytykset uudelleen exact alarm -luvan muuttuessa"
    )

    # 2. Tallenna notified_ongoing_end_ms ulosleimausmuistutuksen lauetessa
    old_start_mark = """            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)

            if (!isEnding && shiftStartMs > 0L) {
                context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("notified_ongoing_start_ms", shiftStartMs)
                    .apply()
            }"""

    new_start_mark = """            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)

            if (!isEnding && shiftStartMs > 0L) {
                context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("notified_ongoing_start_ms", shiftStartMs)
                    .apply()
            } else if (isEnding && shiftEndMs > 0L) {
                context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("notified_ongoing_end_ms", shiftEndMs)
                    .apply()
            }"""

    text = replace_once(
        text,
        old_start_mark,
        new_start_mark,
        "ShiftReminderReceiver: tallenna notified_ongoing_end_ms ulosleimausmuistutukselle"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. openExactAlarmSettings()-apuri openNotificationSettings():n jälkeen
    old_notif_fn = """        fun openNotificationSettings() {
            val pkgUri = android.net.Uri.parse("package:${context.packageName}")
            val notifIntent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(notifIntent)) {
                launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }"""

    new_notif_fn = """        fun openNotificationSettings() {
            val pkgUri = android.net.Uri.parse("package:${context.packageName}")
            val notifIntent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(notifIntent)) {
                launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }

        fun openExactAlarmSettings() {
            val pkgUri = android.net.Uri.parse("package:${context.packageName}")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val exactIntent = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    pkgUri
                )
                if (!launchSystemSettingsIntent(exactIntent)) {
                    launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                }
            } else {
                launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }"""

    text = replace_once(
        text,
        old_notif_fn,
        new_notif_fn,
        "SettingsDialogHelper: openExactAlarmSettings()-apufunktio"
    )

    # 2. Lisää Tarkat hälytykset -tilarivi Tila ja aikataulut -korttiin
    old_status_rows = """        val (notifPermValueTv, notifPermSubTv) = addStatusRow(
            statusCard,
            if (en) "Notification permission" else "Ilmoitusten tila",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openNotificationSettings() }"""

    new_status_rows = """        val (exactAlarmValueTv, exactAlarmSubTv) = addStatusRow(
            statusCard,
            if (en) "Exact alarms" else "Tarkat leimaushälytykset",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openExactAlarmSettings() }

        val (notifPermValueTv, notifPermSubTv) = addStatusRow(
            statusCard,
            if (en) "Notification permission" else "Ilmoitusten tila",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openNotificationSettings() }"""

    text = replace_once(
        text,
        old_status_rows,
        new_status_rows,
        "SettingsDialogHelper: Tarkat leimaushälytykset -tilarivi"
    )

    # 3. Päivitä tarkkojen hälytysten tila refreshSystemPermissionStates()-funktiossa (ja uudelleenajasta jos lupa myönnettiin)
    old_refresh = """            val notifsAllowed = areAppNotificationsAllowed()
            if (notifsAllowed) {"""

    new_refresh = """            val exactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
            if (exactAllowed) {
                exactAlarmValueTv.text = if (en) "Allowed (on-time reminders)" else "Käytössä (ilmoitukset ajallaan)"
                exactAlarmValueTv.setTextColor(Color.parseColor("#34D399"))
                exactAlarmSubTv.text = if (en) "Tap to open alarm settings" else "Napauta avataksesi hälytysasetukset"
                exactAlarmSubTv.visibility = View.VISIBLE
            } else {
                exactAlarmValueTv.text = if (en) "Restricted – tap to allow exact alarms" else "Rajoitettu – napauta salliaksesi tarkat hälytykset"
                exactAlarmValueTv.setTextColor(Color.parseColor("#FBBF24"))
                exactAlarmSubTv.text = if (en) "Prevents Android from delaying clock-in/out reminders" else "Estää Androidia viivästyttämästä leimausilmoituksia"
                exactAlarmSubTv.visibility = View.VISIBLE
            }

            val notifsAllowed = areAppNotificationsAllowed()
            if (notifsAllowed) {"""

    text = replace_once(
        text,
        old_refresh,
        new_refresh,
        "SettingsDialogHelper: tarkkojen hälytysten tilan päivitys"
    )

    old_focus = """        val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) refreshSystemPermissionStates()
        }"""
    new_focus = """        var lastExactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
        val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = CalendarSyncHelper.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    CalendarSyncHelper.scheduleShiftReminders(context)
                }
                lastExactAllowed = nowExact
            }
        }"""

    text = replace_once(
        text,
        old_focus,
        new_focus,
        "SettingsDialogHelper: ajasta hälytykset heti kun lupa myönnetään palatessa"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    any_content_changed = False

    for filename, fn in [
        ("AndroidManifest.xml", patch_android_manifest),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = find_file(filename)
        if p is None:
            print(f"[EI LÖYTYNYT] {filename}")
            continue
        print(f"Käsitellään: {p}")
        if fn(p):
            changed += 1
            any_content_changed = True

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=any_content_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
