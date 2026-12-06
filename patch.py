#!/usr/bin/env python3
# Numeron Vuorovahti - Asetusten ristiriitojen ja kombinaatioiden kokonaiskorjaus (patch.py)
#
# Korjaa kaikki havaitut asetusten riippuvuus- ja ristiriitaongelmat:
# 1. forgotten_stamp_guard_enabled mukaan taustasynkronointiin (ShiftReminderReceiver,
#    BackgroundSyncWorker, SettingsDialogHelper anyBackgroundEnabled & shouldTriggerSync)
# 2. Teeman vaihto (recreate()) ei enää ohita lupapyyntöjä samalla tallennuskerralla
#    (MainActivity tallentaa pending_perm_check-tilan yli recreate()-kutsun)
# 3. Demotilaan siirtyminen siivoaa tuotantohälytykset, aktiiviset ilmoitukset, välimuistin
#    ja WorkManager-synkan; demotilan manuaalisynkka ei koske oikeaan Google-kalenteriin
# 4. Kohdekalenterin (calendar_id) tai tunnisteen (calendar_user_tag) vaihto tarjoaa vanhojen
#    tulevien merkintöjen poiston ennen uutta synkkaa (estää tuplamerkinnät); synkan sammutus
#    käyttää alkuperäistä kalenteria ja tunnistetta (initialSelectedCalId / initialUserTag)
# 5. Live Pill -kytkin (Android 16+) siirretään omaksi osiokseen, joka näkyy aina kun joko
#    vuoromuistutukset TAI unohtuneen leimauksen vahti on päällä
# 6. PeriodBalanceManager.isEnabled() kunnioittaa show_shift_periods-asetusta ja jaksosaldokytkin
#    sidotaan asetuksissa show_shift_periods-kytkimen alle (säilyttäen käyttäjän alkuperäisen valinnan)
# 7. Google-kalenteriin vaikuttavien asetusten muutos (värit, tunniste, kalenteri, muun toimipisteen
#    korostus / kotiyksikkö) laukaisee välittömän taustasynkan kun synkka on päällä
# 8. Muun toimipisteen korostus näyttää reaaliaikaisen varoitusvihjeen kun kotiyksikkö on tyhjä (< 2 merkkiä)
# 9. Testi-ilmoitusnappi välittää myös tallentamattoman Live Pill -kytkimen tilan (overrideLivePill)
# 10. ShiftReminderScheduler ei enää lue Google-kalenterin varapolkua jos sync_calendar_enabled == false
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. strings.xml & values-fi/strings.xml
def patch_strings_xml(root: Path) -> int:
    new_strings = [
        (
            "settings_home_unit_missing_warn",
            "Enter your home unit name (at least 2 characters) to activate other-location highlighting.",
            "Syötä oman toimipisteesi nimi (väh. 2 merkkiä), jotta muun toimipisteen korostus aktivoituu.",
        ),
        (
            "settings_cal_changed_title",
            "Delete events from previous calendar?",
            "Poistetaanko merkinnät vanhasta kalenterista?",
        ),
        (
            "settings_cal_changed_msg",
            "Target Google Calendar was changed. Do you want to delete the upcoming events added by this app from the previous calendar (%1$d events)?",
            "Kohdekalenteri vaihdettiin. Haluatko poistaa sovelluksen aiempaan Google-kalenteriin lisäämät tulevat merkinnät (%1$d kpl)?",
        ),
        (
            "settings_tag_changed_title",
            "Delete events with previous user tag?",
            "Poistetaanko vanhan tunnisteen merkinnät?",
        ),
        (
            "settings_tag_changed_msg",
            "Calendar user tag was changed. Do you want to delete upcoming events synced with the previous tag (%1$d events) to avoid duplicates?",
            "Kalenterin käyttäjätunniste muutettiin. Haluatko poistaa vanhalla tunnisteella synkronoidut tulevat merkinnät (%1$d kpl), jotta kalenteriin ei jää tuplamerkintöjä?",
        ),
        (
            "demo_sync_no_google_cal",
            "Demo shifts and reminders updated (%1$d shifts) — Google Calendar is not modified in demo mode",
            "Demovuorot ja muistutukset päivitetty (%1$d vuoroa) — Google-kalenteriin ei kirjoiteta demotilassa",
        ),
    ]

    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        add_lines = []
        for key, en_val, fi_val in new_strings:
            if f'name="{key}"' not in text:
                val = fi_val if is_fi else en_val
                add_lines.append(f'    <string name="{key}">{val}</string>')
        if add_lines and "</resources>" in text:
            insert_block = "\n".join(add_lines) + "\n"
            idx = text.rindex("</resources>")
            text = text[:idx] + insert_block + text[idx:]
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: lisätty {len(add_lines)} asetusmerkkijonoa")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


# 2. PeriodBalanceManager.kt (show_shift_periods == false -> isEnabled() == false)
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_enabled = """    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_ENABLED, true)
    }"""

    new_enabled = """    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("show_shift_periods", true) &&
            prefs.getBoolean(PREF_ENABLED, true)
    }"""

    if 'prefs.getBoolean("show_shift_periods", true)' not in text and old_enabled in text:
        text = text.replace(old_enabled, new_enabled, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: isEnabled() kunnioittaa show_shift_periods-asetusta")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 3. ShiftReminderScheduler.kt (älä lue Google-kalenterin varapolkua jos sync_calendar_enabled == false)
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fallback = """        } else if (calendarId != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        ) {"""

    new_fallback = """        } else if (prefs.getBoolean("sync_calendar_enabled", false) &&
            calendarId != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        ) {"""

    if 'prefs.getBoolean("sync_calendar_enabled", false) &&' not in text and old_fallback in text:
        text = text.replace(old_fallback, new_fallback, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: Google-kalenterin varapolku vain kun sync_calendar_enabled == true")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 4. ShiftReminderReceiver.kt (forgottenGuard taustasynkkaan + overrideLivePill testi-ilmoitukselle)
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 4a. showReminderNotification + overrideLivePill
    old_pub_show = """    fun showReminderNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean,
        isTest: Boolean = false,
        rescheduleNext: Boolean = true,
        targetTimeMs: Long = 0L
    ) {
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs)
    }"""

    new_pub_show = """    fun showReminderNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean,
        isTest: Boolean = false,
        rescheduleNext: Boolean = true,
        targetTimeMs: Long = 0L,
        overrideLivePill: Boolean? = null
    ) {
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs, overrideLivePill)
    }"""

    if "overrideLivePill: Boolean? = null" not in text and old_pub_show in text:
        text = text.replace(old_pub_show, new_pub_show, 1)

    # 4b. postStampNotification + overrideLivePill
    old_post_sig = """        private fun postStampNotification(
            context: Context,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            shortButtonLabel: String,
            fullButtonLabel: String,
            fallbackChipText: String,
            isEnding: Boolean,
            isTest: Boolean,
            targetTimeMs: Long
        ) {
            if (Build.VERSION.SDK_INT >= 36 &&
                isLivePillEnabled(context) &&
                canPostPromotedNotifications(context)
            ) {"""

    new_post_sig = """        private fun postStampNotification(
            context: Context,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            shortButtonLabel: String,
            fullButtonLabel: String,
            fallbackChipText: String,
            isEnding: Boolean,
            isTest: Boolean,
            targetTimeMs: Long,
            overrideLivePill: Boolean? = null
        ) {
            val useLivePill = overrideLivePill ?: isLivePillEnabled(context)
            if (Build.VERSION.SDK_INT >= 36 &&
                useLivePill &&
                canPostPromotedNotifications(context)
            ) {"""

    if "val useLivePill = overrideLivePill ?: isLivePillEnabled(context)" not in text and old_post_sig in text:
        text = text.replace(old_post_sig, new_post_sig, 1)

    # 4c. showReminderNotificationInternal + overrideLivePill
    old_int_sig = """        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true,
            targetTimeMs: Long = 0L
        ) {"""

    new_int_sig = """        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true,
            targetTimeMs: Long = 0L,
            overrideLivePill: Boolean? = null
        ) {"""

    if old_int_sig in text:
        text = text.replace(old_int_sig, new_int_sig, 1)

    old_post_call = """                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs
            )"""
    new_post_call = """                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs,
                overrideLivePill = overrideLivePill
            )"""
    if "overrideLivePill = overrideLivePill" not in text and old_post_call in text:
        text = text.replace(old_post_call, new_post_call, 1)

    # 4d. ensureBackgroundSyncScheduled includes forgotten_stamp_guard_enabled
    old_bg_sched = """            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !trackRequests) {"""

    new_bg_sched = """            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests) {"""

    if old_bg_sched in text:
        text = text.replace(old_bg_sched, new_bg_sched, 1)

    # 4e. BackgroundSyncWorker.doWork includes forgotten_stamp_guard_enabled in guard & needShifts
    old_worker_prefs = """        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val trackRequests = prefs.getBoolean("track_requests", true)

        if (!syncCalendar && !shiftReminders && !trackRequests) {"""

    new_worker_prefs = """        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val trackRequests = prefs.getBoolean("track_requests", true)

        if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests) {"""

    if old_worker_prefs in text:
        text = text.replace(old_worker_prefs, new_worker_prefs, 1)

    old_need_shifts = "        val needShifts = syncCalendar || shiftReminders"
    new_need_shifts = "        val needShifts = syncCalendar || shiftReminders || forgottenGuard"
    if new_need_shifts not in text and old_need_shifts in text:
        text = text.replace(old_need_shifts, new_need_shifts, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: forgottenGuard taustasynkkaan & overrideLivePill")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 5. MainActivity.kt (lupapyyntö yli recreate()-kutsun, overrideLivePill & demotilan synkkasuojaus)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fields = """    private var pendingAction: Action = Action.NONE
    private var pendingTestNotifMinutes: Int? = null
    private var currentTab: Tab = Tab.STAMP"""

    new_fields = """    private var pendingAction: Action = Action.NONE
    private var pendingTestNotifMinutes: Int? = null
    private var pendingTestNotifLivePill: Boolean? = null
    private var pendingPermissionCheckAfterRecreate: Boolean = false
    private var currentTab: Tab = Tab.STAMP"""

    if "pendingPermissionCheckAfterRecreate" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_restore = """        savedInstanceState?.getString("current_tab")?.let { savedName ->
            try { currentTab = Tab.valueOf(savedName) } catch (_: Exception) {}
        }"""

    new_restore = """        savedInstanceState?.getString("current_tab")?.let { savedName ->
            try { currentTab = Tab.valueOf(savedName) } catch (_: Exception) {}
        }
        val shouldRequestPermsAfterRecreate = savedInstanceState?.getBoolean("pending_perm_check", false) == true"""

    if "shouldRequestPermsAfterRecreate" not in text and old_restore in text:
        text = text.replace(old_restore, new_restore, 1)

    old_after_nav = """        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)"""

    new_after_nav = """        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)
        if (shouldRequestPermsAfterRecreate) {
            window.decorView.post {
                if (!isFinishing && !isDestroyed) {
                    requestNeededPermissionsForSettings()
                }
            }
        }"""

    if "if (shouldRequestPermsAfterRecreate)" not in text and old_after_nav in text:
        text = text.replace(old_after_nav, new_after_nav, 1)

    old_test_cb = "onTestNotification = { mins -> triggerTestReminderNotification(mins) },"
    new_test_cb = "onTestNotification = { mins, livePill -> triggerTestReminderNotification(mins, livePill) },"
    if old_test_cb in text:
        text = text.replace(old_test_cb, new_test_cb, 1)

    old_on_saved = """                    if (applyAppThemeColors()) {
                        return@showSettingsDialog
                    }
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()"""

    new_on_saved = """                    pendingPermissionCheckAfterRecreate = true
                    if (applyAppThemeColors()) {
                        return@showSettingsDialog
                    }
                    pendingPermissionCheckAfterRecreate = false
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()"""

    if "pendingPermissionCheckAfterRecreate = true" not in text and old_on_saved in text:
        text = text.replace(old_on_saved, new_on_saved, 1)

    old_trig_test = """    private fun triggerTestReminderNotification(overrideMinutes: Int? = null) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reminderMins = (overrideMinutes ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTestNotifMinutes = reminderMins
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        pendingTestNotifMinutes = null
        val timeStr = LocalTime.now().plusMinutes(reminderMins.toLong()).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = DemoModeHelper.str(this@MainActivity, R.string.ui_f80c1cf5),
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + reminderMins * 60_000L
        )
    }"""

    new_trig_test = """    private fun triggerTestReminderNotification(overrideMinutes: Int? = null, overrideLivePill: Boolean? = null) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reminderMins = (overrideMinutes ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTestNotifMinutes = reminderMins
            pendingTestNotifLivePill = overrideLivePill
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        pendingTestNotifMinutes = null
        pendingTestNotifLivePill = null
        val timeStr = LocalTime.now().plusMinutes(reminderMins.toLong()).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = DemoModeHelper.str(this@MainActivity, R.string.ui_f80c1cf5),
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + reminderMins * 60_000L,
            overrideLivePill = overrideLivePill
        )
    }"""

    if "overrideLivePill: Boolean? = null" not in text and old_trig_test in text:
        text = text.replace(old_trig_test, new_trig_test, 1)

    old_demo_sync = """        if (allowPermissionPrompt && syncCalendar) {
            val missingCal = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
            if (missingCal) {
                requestPermissionsIfMissing(
                    needCalendar = true,
                    needNotifications = true,
                    requestCode = REQ_PERMS_MANUAL_SYNC
                )
                return
            }
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            scope.launch(Dispatchers.IO) {
                val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(this@MainActivity)
                CalendarSyncHelper.saveCachedShifts(this@MainActivity, demoShifts)
                val changes = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, demoShifts)
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    emptyList()
                }
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)

                withContext(Dispatchers.Main) {
                    showSyncCompletionFeedback(
                        syncCalendar = syncCalendar,
                        calId = calId,
                        changes = changes,
                        shiftCount = demoShifts.size,
                        isDemo = true
                    )
                }
            }
            return
        }"""

    new_demo_sync = """        if (DemoModeHelper.isDemoEnabled(this)) {
            scope.launch(Dispatchers.IO) {
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(this@MainActivity)
                CalendarSyncHelper.saveCachedShifts(this@MainActivity, demoShifts)
                prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, null)

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    if (syncCalendar) {
                        Toast.makeText(
                            this@MainActivity,
                            DemoModeHelper.str(this@MainActivity, R.string.demo_sync_no_google_cal, demoShifts.size),
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        showSyncCompletionFeedback(
                            syncCalendar = false,
                            calId = null,
                            changes = emptyList(),
                            shiftCount = demoShifts.size,
                            isDemo = true
                        )
                    }
                }
            }
            return
        }

        if (allowPermissionPrompt && syncCalendar) {
            val missingCal = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
            if (missingCal) {
                requestPermissionsIfMissing(
                    needCalendar = true,
                    needNotifications = true,
                    requestCode = REQ_PERMS_MANUAL_SYNC
                )
                return
            }
        }"""

    if "R.string.demo_sync_no_google_cal" not in text and old_demo_sync in text:
        text = text.replace(old_demo_sync, new_demo_sync, 1)

    old_perm_res = """            REQ_PERMS_TEST_NOTIF -> {
                val mins = pendingTestNotifMinutes
                pendingTestNotifMinutes = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification(mins)
                }
            }"""

    new_perm_res = """            REQ_PERMS_TEST_NOTIF -> {
                val mins = pendingTestNotifMinutes
                val livePill = pendingTestNotifLivePill
                pendingTestNotifMinutes = null
                pendingTestNotifLivePill = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification(mins, livePill)
                }
            }"""

    if "val livePill = pendingTestNotifLivePill" not in text and old_perm_res in text:
        text = text.replace(old_perm_res, new_perm_res, 1)

    old_save_inst = """    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("current_tab", currentTab.name)
    }"""

    new_save_inst = """    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("current_tab", currentTab.name)
        outState.putBoolean("pending_perm_check", pendingPermissionCheckAfterRecreate)
    }"""

    if 'outState.putBoolean("pending_perm_check"' not in text and old_save_inst in text:
        text = text.replace(old_save_inst, new_save_inst, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: lupapyyntö yli recreate(), overrideLivePill & demotilan synkkasuojaus")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 6. SettingsDialogHelper.kt (kaikki asetusten riippuvuudet, UI-kytkennät, demo-siivous & kalenterin siivous)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.text.Editable")
    text = ensure_import_exact(text, "import android.text.TextWatcher")

    # 6a. onTestNotification signature (works both before and after bulletins patch)
    old_sig_line = "        onTestNotification: (Int) -> Unit,"
    new_sig_line = "        onTestNotification: (Int, Boolean?) -> Unit,"
    if old_sig_line in text:
        text = text.replace(old_sig_line, new_sig_line, 1)

    # Also preserve onBulletinsChanged when demo language pill reopens dialog (if present)
    if "onBulletinsChanged: () -> Unit = {}" in text:
        old_reopen = "showSettingsDialog(context, onManualSync, onManageChanges, onTestNotification, onSaved)"
        new_reopen = "showSettingsDialog(context, onManualSync, onManageChanges, onTestNotification, onSaved, onBulletinsChanged)"
        if old_reopen in text:
            text = text.replace(old_reopen, new_reopen, 1)

    # 6b. anyBackgroundEnabled includes forgotten_stamp_guard_enabled
    old_bg_init = """        val initialSyncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val initialShiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialTrackRequests"""

    new_bg_init = """        val initialSyncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val initialShiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests"""

    if "initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests" not in text and old_bg_init in text:
        text = text.replace(old_bg_init, new_bg_init, 1)

    # 6c. Nest switchPeriodBalance under switchShowShiftPeriods + add home unit warning hint
    old_display_block = """        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val switchShowShiftPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initialShowShiftPeriods
        )

        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val switchPeriodBalance = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        )"""

    new_display_block = """        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val periodBalanceContainer = ui.createCollapsibleContainer(initialShowShiftPeriods)
        val switchShowShiftPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            ui.animateCollapsibleSection(periodBalanceContainer, enabled)
        }

        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val switchPeriodBalance = ui.createToggleRow(
            parent = periodBalanceContainer,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        )
        displayCard.addView(periodBalanceContainer)"""

    if "val periodBalanceContainer =" not in text and old_display_block in text:
        text = text.replace(old_display_block, new_display_block, 1)

    old_home_unit = """        val editHomeUnit = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_3bf6949d)
            setText(prefs.getString("home_unit_name", ""))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            ui.styleEditText(this)
        }
        otherDetailsContainer.addView(editHomeUnit)
        displayCard.addView(otherDetailsContainer)"""

    new_home_unit = """        val editHomeUnit = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_3bf6949d)
            setText(prefs.getString("home_unit_name", ""))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            ui.styleEditText(this)
        }
        otherDetailsContainer.addView(editHomeUnit)
        val tvHomeUnitWarn = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_home_unit_missing_warn)
            setTextColor(warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(6), dp(2), dp(2))
        }
        fun updateHomeUnitWarn() {
            val needWarn = editHomeUnit.text.toString().trim().length < 2
            tvHomeUnitWarn.visibility = if (needWarn) View.VISIBLE else View.GONE
        }
        updateHomeUnitWarn()
        editHomeUnit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateHomeUnitWarn()
            }
        })
        otherDetailsContainer.addView(tvHomeUnitWarn)
        displayCard.addView(otherDetailsContainer)"""

    if "val tvHomeUnitWarn =" not in text and old_home_unit in text:
        text = text.replace(old_home_unit, new_home_unit, 1)

    # 6d. Move switchLivePill into its own livePillContainer controlled by (reminders || guard)
    old_notif_block = """        val switchShiftReminders = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_fb1acf52),
            subtitle = DemoModeHelper.str(context, R.string.ui_f92cc78b),
            initialChecked = initialShiftReminders
        ) { enabled ->
            ui.animateCollapsibleSection(reminderDetailsContainer, enabled)
        }

        reminderDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_1ec9e937)))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)

        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            ui.createToggleRow(
                parent = reminderDetailsContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }
        actionCard.addView(reminderDetailsContainer)

        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val guardDetailsContainer = ui.createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_f4190378),
            subtitle = DemoModeHelper.str(context, R.string.ui_e5c4f8d9),
            initialChecked = initialGuardEnabled
        ) { enabled ->
            ui.animateCollapsibleSection(guardDetailsContainer, enabled)
        }
        guardDetailsContainer.addView(
            ui.createLabel(DemoModeHelper.str(context, R.string.ui_5e7f8755))
        )
        val editGuardMinutes = EditText(context).apply {
            setText(prefs.getInt("forgotten_stamp_guard_minutes", 15).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        guardDetailsContainer.addView(editGuardMinutes)
        actionCard.addView(guardDetailsContainer)"""

    new_notif_block = """        val livePillContainer = if (Build.VERSION.SDK_INT >= 36) {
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

        reminderDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_1ec9e937)))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)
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
        guardDetailsContainer.addView(
            ui.createLabel(DemoModeHelper.str(context, R.string.ui_5e7f8755))
        )
        val editGuardMinutes = EditText(context).apply {
            setText(prefs.getInt("forgotten_stamp_guard_minutes", 15).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        guardDetailsContainer.addView(editGuardMinutes)
        actionCard.addView(guardDetailsContainer)

        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ).also {
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }"""

    if "val livePillContainer =" not in text and old_notif_block in text:
        text = text.replace(old_notif_block, new_notif_block, 1)

    # 6e. btnTestNotif passes current unsaved switchLivePill state
    old_test_click = """        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins)
        }"""

    new_test_click = """        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins, switchLivePill?.isChecked)
        }"""

    if "onTestNotification(testMins, switchLivePill?.isChecked)" not in text and old_test_click in text:
        text = text.replace(old_test_click, new_test_click, 1)

    # 6f. Entering demo cleanup + comprehensive calendar sync trigger + old calendar/tag cleanup prompt
    old_save_logic = """                val exitingDemo = isDemoActive && !isDemo
                if (authChanged) {
                    SecureCredentialManager.saveCredentials(appCtxForSave, savedUser, savedPass)
                    BackgroundAuthHelper.clearSessionCache(appCtxForSave)
                }

                prefs.edit()
                    .putString("org_raw_input", rawOrg)
                    .putString("server_url", normalizedUrl)
                    .putBoolean("demo_mode", isDemo)
                    .putBoolean("sync_calendar_enabled", newSyncCalendar)
                    .putBoolean("shift_reminders_enabled", newShiftReminders)
                    .putBoolean("track_requests", newTrackRequests)
                    .putBoolean("show_shift_periods", newShowShiftPeriods)
                    .putBoolean(PeriodBalanceManager.PREF_ENABLED, newPeriodBalance)
                    .putBoolean("show_finnish_holidays", newShowHolidays)
                    .putBoolean("show_short_rest_warning", newShortRest)
                    .putBoolean("highlight_other_location_shifts", newHighlightOther)
                    .putString("home_unit_name", newHomeUnit)
                    .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)
                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                    .putBoolean("amoled_black_theme", newAmoledTheme)
                    .putBoolean("forgotten_stamp_guard_enabled", newGuardEnabled)
                    .putInt("forgotten_stamp_guard_minutes", guardMins)
                    .putString("calendar_user_tag", userTag)
                    .putInt("reminder_minutes", reminderMins)
                    .putInt("color_morning_rgb", selectedMorningRgb)
                    .putInt("color_evening_rgb", selectedEveningRgb)
                    .putInt("color_night_rgb", selectedNightRgb)
                    .also { if (newLivePillChecked != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, newLivePillChecked) }
                    .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                    .apply()

                val turnedOnSync = !initialSyncCalendar && newSyncCalendar
                val missingCacheForReminders = newShiftReminders && !CalendarSyncHelper.hasCachedShifts(appCtxForSave)
                val shouldTriggerSync = turnedOnSync || (!initialShiftReminders && missingCacheForReminders)"""

    new_save_logic = """                val exitingDemo = isDemoActive && !isDemo
                val enteringDemo = !isDemoActive && isDemo
                if (authChanged) {
                    SecureCredentialManager.saveCredentials(appCtxForSave, savedUser, savedPass)
                    BackgroundAuthHelper.clearSessionCache(appCtxForSave)
                }
                if (enteringDemo) {
                    try {
                        CalendarSyncHelper.cancelAllShiftReminders(appCtxForSave)
                        ShiftReminderReceiver.cancelActiveStampNotifications(appCtxForSave)
                        CalendarSyncHelper.clearCachedShifts(appCtxForSave)
                        NumeronCacheStore.clearMemoryCaches()
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiSync")
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiImmediateSync")
                    } catch (_: Exception) {
                    }
                }

                prefs.edit()
                    .putString("org_raw_input", rawOrg)
                    .putString("server_url", normalizedUrl)
                    .putBoolean("demo_mode", isDemo)
                    .putBoolean("sync_calendar_enabled", newSyncCalendar)
                    .putBoolean("shift_reminders_enabled", newShiftReminders)
                    .putBoolean("track_requests", newTrackRequests)
                    .putBoolean("show_shift_periods", newShowShiftPeriods)
                    .putBoolean(PeriodBalanceManager.PREF_ENABLED, newPeriodBalance)
                    .putBoolean("show_finnish_holidays", newShowHolidays)
                    .putBoolean("show_short_rest_warning", newShortRest)
                    .putBoolean("highlight_other_location_shifts", newHighlightOther)
                    .putString("home_unit_name", newHomeUnit)
                    .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)
                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                    .putBoolean("amoled_black_theme", newAmoledTheme)
                    .putBoolean("forgotten_stamp_guard_enabled", newGuardEnabled)
                    .putInt("forgotten_stamp_guard_minutes", guardMins)
                    .putString("calendar_user_tag", userTag)
                    .putInt("reminder_minutes", reminderMins)
                    .putInt("color_morning_rgb", selectedMorningRgb)
                    .putInt("color_evening_rgb", selectedEveningRgb)
                    .putInt("color_night_rgb", selectedNightRgb)
                    .also { if (newLivePillChecked != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, newLivePillChecked) }
                    .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                    .apply()

                val turnedOnSync = !initialSyncCalendar && newSyncCalendar
                val calTargetChanged = (initialSelectedCalId != null && selectedCal != null && selectedCal.id != initialSelectedCalId)
                val userTagChanged = (userTag != initialUserTag)
                val calContentSettingsChanged = userTagChanged ||
                    (selectedMorningRgb != initialMorningRgb) ||
                    (selectedEveningRgb != initialEveningRgb) ||
                    (selectedNightRgb != initialNightRgb) ||
                    (newHighlightOther != initialHighlightOther) ||
                    (newHomeUnit != initialHomeUnit)
                val missingCacheForAlarms = (newShiftReminders || newGuardEnabled) && !CalendarSyncHelper.hasCachedShifts(appCtxForSave)
                val turnedOnRemindersOrGuard = (!initialShiftReminders && newShiftReminders) || (!initialGuardEnabled && newGuardEnabled)
                val shouldTriggerSync = turnedOnSync ||
                    (newSyncCalendar && (calTargetChanged || calContentSettingsChanged)) ||
                    (turnedOnRemindersOrGuard && missingCacheForAlarms)"""

    if "val enteringDemo = !isDemoActive && isDemo" not in text and old_save_logic in text:
        text = text.replace(old_save_logic, new_save_logic, 1)

    old_disable_check = """            fun checkSyncDisableAndFinish() {
                if (initialSyncCalendar && !newSyncCalendar) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        val (targetCalId, futureCount) = try {
                            val calId = selectedCal?.id ?: CalendarSyncHelper.getTargetCalendarId(appCtx)
                            val count = if (calId != null) {
                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, calId)
                            } else {
                                0
                            }
                            calId to count
                        } catch (_: Exception) {
                            null to 0
                        }
                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext
                            if (targetCalId != null && futureCount > 0) {
                                ui.showConfirmSheet(
                                    header = DemoModeHelper.str(context, R.string.ui_e707b642),
                                    message = if (en) {
                                        "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    } else {
                                        "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?"
                                    },
                                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                                    negativeLabel = DemoModeHelper.str(context, R.string.ui_d172088f),
                                    positiveDanger = true,
                                    onPositive = {
                                        AppCoroutines.launchIo {
                                            try {
                                                CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)
                                            } catch (_: Exception) {
                                            }
                                            withContext(Dispatchers.Main) {
                                                val curAct = context as? Activity
                                                if (!isDialogDismissed && (curAct == null || (!curAct.isFinishing && !curAct.isDestroyed))) {
                                                    finishSave(forceSync = missingCacheForReminders)
                                                }
                                            }
                                        }
                                    },
                                    onNegative = { finishSave() }
                                )
                            } else {
                                finishSave()
                            }
                        }
                    }
                } else {
                    finishSave()
                }
            }"""

    new_disable_check = """            fun checkSyncDisableAndFinish() {
                val needDisableCleanup = initialSyncCalendar && !newSyncCalendar
                val needCalMigrateCleanup = !isDemo && initialSyncCalendar && newSyncCalendar && calTargetChanged
                val needTagMigrateCleanup = !isDemo && initialSyncCalendar && newSyncCalendar && !calTargetChanged && userTagChanged
                if (needDisableCleanup || needCalMigrateCleanup || needTagMigrateCleanup) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        val (targetCalId, futureCount) = try {
                            val calId = when {
                                needCalMigrateCleanup -> initialSelectedCalId
                                else -> initialSelectedCalId ?: selectedCal?.id ?: CalendarSyncHelper.getTargetCalendarId(appCtx)
                            }
                            val count = if (calId != null) {
                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, calId, userTagOverride = initialUserTag)
                            } else {
                                0
                            }
                            calId to count
                        } catch (_: Exception) {
                            null to 0
                        }
                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext
                            if (targetCalId != null && futureCount > 0) {
                                val confirmHeader = when {
                                    needCalMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_cal_changed_title)
                                    needTagMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_tag_changed_title)
                                    else -> DemoModeHelper.str(context, R.string.ui_e707b642)
                                }
                                val confirmMessage = when {
                                    needCalMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_cal_changed_msg, futureCount)
                                    needTagMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_tag_changed_msg, futureCount)
                                    en -> "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    else -> "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?"
                                }
                                ui.showConfirmSheet(
                                    header = confirmHeader,
                                    message = confirmMessage,
                                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                                    negativeLabel = DemoModeHelper.str(context, R.string.ui_d172088f),
                                    positiveDanger = true,
                                    onPositive = {
                                        AppCoroutines.launchIo {
                                            try {
                                                CalendarSyncHelper.deleteFutureSyncedEvents(
                                                    context = appCtx,
                                                    calendarId = targetCalId,
                                                    userTagOverride = initialUserTag
                                                )
                                            } catch (_: Exception) {
                                            }
                                            withContext(Dispatchers.Main) {
                                                val curAct = context as? Activity
                                                if (!isDialogDismissed && (curAct == null || (!curAct.isFinishing && !curAct.isDestroyed))) {
                                                    finishSave(forceSync = missingCacheForAlarms || newSyncCalendar)
                                                }
                                            }
                                        }
                                    },
                                    onNegative = { finishSave() }
                                )
                            } else {
                                finishSave()
                            }
                        }
                    }
                } else {
                    finishSave()
                }
            }"""

    if "val needCalMigrateCleanup =" not in text and old_disable_check in text:
        text = text.replace(old_disable_check, new_disable_check, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: kaikki asetuskombinaatiot, UI-riippuvuudet & siivoukset")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    changed += patch_strings_xml(root)

    for fname, fn in [
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("MainActivity.kt", patch_main_activity),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p.relative_to(root)}")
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
