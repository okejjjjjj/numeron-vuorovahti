#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan ensiavaus (5 min vuoro, 3 min toive, tervetulokortti) & demotilan auditointikorjaukset (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Ankkuroi demosession alun (demo_session_start_ms): tämän päivän demovuoro alkaa 5 min päästä
#      (kesto 8 h) ja kuluu oikeasti nollaan
#    - Ajastaa valmiin odottavan toiveen (id=2) hyväksyttäväksi varmasti 3 min kuluttua ilmoituksen
#      ja kalenterimuutoksen kera
#    - Pitää leimausmuistutukset oletuksena päällä demossa (erillisellä demo-avaimella) ja käynnistää
#      heti 5 min alkavan vuoron Live-ilmoituksen, kun ilmoituslupa on kunnossa
#    - Lisää getDemoRequestsRevision / bumpDemoRequestsRevision ja revertDemoCalendarChange
#    - Siivoaa kaikki uudet demo-avaimet, hälytykset ja demoilmoitukset clearDemoDataOnExit()-kutsussa
# 2. MainActivity.kt:
#    - Näyttää ensimmäisellä avauksella demotilassa tervetulokortin (5 min vuoro, 3 min toive,
#      valinnainen ilmoituslupapyyntö pikaleimauksen testaamiseen)
#    - Käynnistää alkavan demovuoron ilmoituksen heti kun ilmoituslupa myönnetään
# 3. ShiftReminderScheduler.kt:
#    - Käyttää demotilassa DemoModeHelper.generateDemoWorkShifts() ja isShiftRemindersEnabled()
# 4. ShiftSummaryCardsHelper.kt:
#    - Näyttää demotoiveet myös kuukausi- ja jaksokoosteissa
# 5. NativeShiftsWeekListSheet.kt:
#    - Sallii "+ Toive" -pikalisäyksen viikkoluettelossa myös demotilassa
# 6. ShiftRequestsHelper.kt:
#    - Palauttaa DemoModeHelper.getDemoRequestsRevision() demotilassa, jotta kalenteri päivittyy heti
# 7. CalendarChangeTracker.kt:
#    - Tukee demokalenterimuutosten kumoamista (calendarId == -1L) Hallitse muutoksia -dialogissa
# 8. values-fi/strings.xml & values/strings.xml:
#    - Lisää tervetulokortin tekstit suomeksi ja englanniksi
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


# 1. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.app.NotificationManager",
            "java.time.Instant",
        ],
    )

    # 1a. Anchor todayShift to demo_session_start_ms + 5 min
    old_today_shift = """        val nowHour = LocalTime.now().hour
        val todayShift = when {
            nowHour < 13 -> demoShift(0, 7, 0, 15, morningDesc)
            nowHour < 21 -> demoShift(0, 13, 0, 21, eveningDesc)
            else -> demoShift(0, 21, 1, 7, nightDesc)
        }"""

    new_today_shift = """        val todayStart = getDemoTodayShiftStart(context)
        val todayDesc = when {
            todayStart.hour < 13 -> morningDesc
            todayStart.hour < 21 -> eveningDesc
            else -> nightDesc
        }
        val todayShift = WorkShift(
            title = shiftTitle,
            start = todayStart,
            end = todayStart.plusHours(8),
            isAllDayLeave = false,
            location = unitName,
            description = todayDesc
        )"""

    if "getDemoTodayShiftStart(context)" not in text and old_today_shift in text:
        text = text.replace(old_today_shift, new_today_shift, 1)

    # 1b. Add demo session & notification helpers right after KEY_DEMO_HOME_UNIT
    old_home_key = '    private const val KEY_DEMO_HOME_UNIT = "demo_home_unit_name"'
    new_session_helpers = """    private const val KEY_DEMO_HOME_UNIT = "demo_home_unit_name"
    private const val KEY_DEMO_SESSION_START_MS = "demo_session_start_ms"
    private const val KEY_DEMO_WELCOME_DISMISSED = "demo_welcome_dismissed"
    private const val KEY_DEMO_INITIAL_NOTIF_POSTED = "demo_initial_notif_posted"
    private const val KEY_DEMO_SHIFT_REMINDERS = "demo_shift_reminders_enabled"
    private const val KEY_DEMO_REQUESTS_REV = "demo_requests_rev"
    private const val DEMO_INITIAL_SHIFT_LEAD_MS = 5L * 60_000L
    private const val DEMO_INITIAL_REQUEST_DECISION_DELAY_MS = 3L * 60_000L

    fun isShiftRemindersEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (isDemoEnabled(context)) {
            prefs.getBoolean(KEY_DEMO_SHIFT_REMINDERS, true)
        } else {
            prefs.getBoolean("shift_reminders_enabled", true)
        }
    }

    fun getDemoRequestsRevision(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_DEMO_REQUESTS_REV, 1L)

    private fun bumpDemoRequestsRevision(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getLong(KEY_DEMO_REQUESTS_REV, 1L) + 1L
        prefs.edit().putLong(KEY_DEMO_REQUESTS_REV, next).apply()
    }

    fun ensureDemoSessionInitialized(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        var startMs = prefs.getLong(KEY_DEMO_SESSION_START_MS, 0L)
        val sameDay = startMs > 0L && Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate() == today
        if (!sameDay) {
            startMs = nowMs
            prefs.edit()
                .putLong(KEY_DEMO_SESSION_START_MS, startMs)
                .putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)
                .apply()
        }

        if (isDemoEnabled(context)) {
            val deletedIds = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet()).orEmpty()
            if ("2" !in deletedIds) {
                val arr = try {
                    JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
                } catch (_: Exception) {
                    JSONArray()
                }
                var hasDefaultPending = false
                for (i in 0 until arr.length()) {
                    if (arr.optJSONObject(i)?.optInt("id", 0) == 2) {
                        hasDefaultPending = true
                        break
                    }
                }
                if (!hasDefaultPending) {
                    val decisionAtMs = startMs + DEMO_INITIAL_REQUEST_DECISION_DELAY_MS
                    val reqDate = today.plusDays(14)
                    val pendingObj = JSONObject().apply {
                        put("id", 2)
                        put("typeId", 2)
                        put("dateFrom", reqDate.toString())
                        put("dateTo", reqDate.toString())
                        put("timeFrom", "")
                        put("timeTo", "")
                        put("info", "")
                        put("statusCode", 10)
                        put("targetStatusCode", 50)
                        put("decisionAtMs", decisionAtMs)
                        put("approvedDateMs", 0L)
                        put("notified", false)
                    }
                    arr.put(pendingObj)
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                    bumpDemoRequestsRevision(context)
                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
        }
        return startMs
    }

    fun getDemoTodayShiftStart(context: Context): LocalDateTime {
        val startMs = ensureDemoSessionInitialized(context)
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(startMs + DEMO_INITIAL_SHIFT_LEAD_MS)
            .atZone(zone)
            .toLocalDateTime()
            .withSecond(0)
            .withNano(0)
    }

    fun shouldShowDemoWelcome(context: Context): Boolean {
        if (!isDemoEnabled(context)) return false
        return !context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEMO_WELCOME_DISMISSED, false)
    }

    fun markDemoWelcomeDismissed(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEMO_WELCOME_DISMISSED, true)
            .apply()
    }

    fun triggerDemoUpcomingShiftNotificationIfReady(context: Context): Boolean {
        if (!isDemoEnabled(context)) return false
        if (!ShiftReminderReceiver.canPostNotifications(context)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)) return false
        if (prefs.getBoolean("demo_stamped_in", false)) return false

        val startDt = getDemoTodayShiftStart(context)
        val zone = ZoneId.systemDefault()
        val targetMs = startDt.atZone(zone).toInstant().toEpochMilli()
        val remainingMs = targetMs - System.currentTimeMillis()
        if (remainingMs !in 15_000L..(10L * 60_000L)) return false

        prefs.edit().putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, true).apply()
        ShiftReminderReceiver().showReminderNotification(
            context = context,
            shiftTitle = str(context, R.string.ui_121a8b54),
            timeStr = startDt.toLocalTime().format(FMT_TIME),
            isEnding = false,
            isTest = false,
            rescheduleNext = false,
            targetTimeMs = targetMs,
            overrideLivePill = true
        )
        return true
    }

    fun revertDemoCalendarChange(context: Context, item: CalendarChangeItem): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val overrides = try {
            JSONObject(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val zone = ZoneId.systemDefault()
        val dateKey = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDate().toString()
        when (item.type) {
            ChangeType.ADDED -> {
                overrides.remove(dateKey)
            }
            ChangeType.MODIFIED, ChangeType.REMOVED -> {
                val prevStart = item.prevStartMs
                val prevEnd = item.prevEndMs
                if (prevStart != null && prevEnd != null && prevStart > 0L && prevEnd > 0L) {
                    val ps = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()
                    val pe = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()
                    val endOff = if (pe.toLocalDate().isAfter(ps.toLocalDate())) 1 else 0
                    overrides.put(
                        dateKey,
                        JSONObject()
                            .put("startHour", ps.hour)
                            .put("endHour", pe.hour)
                            .put("endDayOffset", endOff)
                            .put("desc", item.prevDescription ?: item.description)
                            .put("loc", item.prevLocation ?: item.location)
                    )
                } else {
                    overrides.remove(dateKey)
                }
            }
        }
        prefs.edit().putString(KEY_DEMO_SHIFT_OVERRIDES, overrides.toString()).apply()
        return true
    }"""

    if "KEY_DEMO_SESSION_START_MS" not in text and old_home_key in text:
        text = text.replace(old_home_key, new_session_helpers, 1)

    # 1c. Ensure generateDemoRequests initializes demo session & bumps revision on mutation
    old_gen_req_start = """    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""

    new_gen_req_start = """    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        ensureDemoSessionInitialized(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""

    if "ensureDemoSessionInitialized(context)\n        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)" not in text and old_gen_req_start in text:
        text = text.replace(old_gen_req_start, new_gen_req_start, 1)

    old_gen_mutated = """                if (mutated) {
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                }"""

    new_gen_mutated = """                if (mutated) {
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                    bumpDemoRequestsRevision(context)
                }"""

    if "bumpDemoRequestsRevision(context)\n                }" not in text and old_gen_mutated in text:
        text = text.replace(old_gen_mutated, new_gen_mutated, 1)

    # 1d. Bump revision on saveDemoRequest, deleteDemoRequest, processPendingDemoRequestDecision
    old_save_alarm = "        ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, assignedId, decisionAtMs)"
    new_save_alarm = "        bumpDemoRequestsRevision(context)\n        ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, assignedId, decisionAtMs)"
    if "bumpDemoRequestsRevision(context)\n        ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm" not in text and old_save_alarm in text:
        text = text.replace(old_save_alarm, new_save_alarm, 1)

    old_del_alarm = "        ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(context, requestId)"
    new_del_alarm = "        bumpDemoRequestsRevision(context)\n        ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(context, requestId)"
    if "bumpDemoRequestsRevision(context)\n        ShiftReminderReceiver.cancelDemoRequestDecisionAlarm" not in text and old_del_alarm in text:
        text = text.replace(old_del_alarm, new_del_alarm, 1)

    old_proc_save = """            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            val item = demoRequestFromJson(context, obj)"""
    new_proc_save = """            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            bumpDemoRequestsRevision(context)
            val item = demoRequestFromJson(context, obj)"""
    if "bumpDemoRequestsRevision(context)\n            val item = demoRequestFromJson(context, obj)" not in text and old_proc_save in text:
        text = text.replace(old_proc_save, new_proc_save, 1)

    # 1e. Clear all new keys + cancel demo request alarms + dismiss demo notifications in clearDemoDataOnExit
    old_clear_block = """        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_shift_variant")
            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .remove(KEY_DEMO_SHIFT_OVERRIDES)
            .remove(KEY_DEMO_HIGHLIGHT_OTHER)
            .remove(KEY_DEMO_HOME_UNIT)
            .apply()"""

    new_clear_block = """        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        try {
            ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(appCtx, 2)
            val rawReqs = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null)
            if (!rawReqs.isNullOrBlank()) {
                val arr = JSONArray(rawReqs)
                for (i in 0 until arr.length()) {
                    val rid = arr.optJSONObject(i)?.optInt("id", 0) ?: 0
                    if (rid > 0) ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(appCtx, rid)
                }
            }
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(ShiftReminderReceiver.NOTIF_ID_REMINDER_IN)
            nm?.cancel(ShiftReminderReceiver.NOTIF_ID_REMINDER_OUT)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(appCtx, ShiftReminderReceiver.NOTIF_ID_REMINDER_IN)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(appCtx, ShiftReminderReceiver.NOTIF_ID_REMINDER_OUT)
        } catch (_: Exception) {
        }
        prefs.edit()
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_shift_variant")
            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .remove(KEY_DEMO_SHIFT_OVERRIDES)
            .remove(KEY_DEMO_HIGHLIGHT_OTHER)
            .remove(KEY_DEMO_HOME_UNIT)
            .remove(KEY_DEMO_SESSION_START_MS)
            .remove(KEY_DEMO_WELCOME_DISMISSED)
            .remove(KEY_DEMO_INITIAL_NOTIF_POSTED)
            .remove(KEY_DEMO_SHIFT_REMINDERS)
            .remove(KEY_DEMO_REQUESTS_REV)
            .apply()"""

    if "remove(KEY_DEMO_SESSION_START_MS)" not in text and old_clear_block in text:
        text = text.replace(old_clear_block, new_clear_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 2. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.util.TypedValue",
            "android.widget.LinearLayout",
        ],
    )

    old_req_const = "        private const val REQ_PERMS_MANUAL_SYNC = 103"
    new_req_const = (
        "        private const val REQ_PERMS_MANUAL_SYNC = 103\n"
        "        private const val REQ_PERMS_DEMO_WELCOME = 104"
    )
    if "REQ_PERMS_DEMO_WELCOME" not in text and old_req_const in text:
        text = text.replace(old_req_const, new_req_const, 1)

    old_oncreate_post = """        if (shouldRequestPermsAfterRecreate) {
            window.decorView.post {
                if (!isFinishing && !isDestroyed) {
                    requestNeededPermissionsForSettings()
                }
            }
        }"""

    new_oncreate_post = """        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                if (shouldRequestPermsAfterRecreate) {
                    requestNeededPermissionsForSettings()
                }
                maybeShowDemoWelcomeCard()
            }
        }"""

    if "maybeShowDemoWelcomeCard()" not in text and old_oncreate_post in text:
        text = text.replace(old_oncreate_post, new_oncreate_post, 1)

    old_onsaved = """                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()"""
    new_onsaved = """                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                    maybeShowDemoWelcomeCard()"""
    if "requestNeededPermissionsForSettings()\n                    maybeShowDemoWelcomeCard()" not in text and old_onsaved in text:
        text = text.replace(old_onsaved, new_onsaved, 1)

    old_perm_branch = """            REQ_PERMS_MANUAL_SYNC -> {
                startCalendarSync(allowPermissionPrompt = false)
            }"""

    new_perm_branch = """            REQ_PERMS_MANUAL_SYNC -> {
                startCalendarSync(allowPermissionPrompt = false)
            }
            REQ_PERMS_DEMO_WELCOME -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    DemoModeHelper.triggerDemoUpcomingShiftNotificationIfReady(this)
                    val appCtx = applicationContext
                    scope.launch(Dispatchers.IO) {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    }
                }
            }"""

    if "REQ_PERMS_DEMO_WELCOME ->" not in text and old_perm_branch in text:
        text = text.replace(old_perm_branch, new_perm_branch, 1)

    old_req_helper = "    private fun requestNeededPermissionsForSettings() {"
    new_welcome_fn = """    private fun maybeShowDemoWelcomeCard() {
        if (!DemoModeHelper.isDemoEnabled(this)) return
        DemoModeHelper.ensureDemoSessionInitialized(this)
        val hasNotifPerm = ShiftReminderReceiver.canPostNotifications(this)
        if (hasNotifPerm) {
            DemoModeHelper.triggerDemoUpcomingShiftNotificationIfReady(this)
        }
        if (!DemoModeHelper.shouldShowDemoWelcome(this)) return

        fun dp(v: Int): Int = UiStyleHelper.dp(this, v)
        val dialog = UiStyleHelper.createBottomSheetDialog(this)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(this))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this))
        val accentHex = UiStyleHelper.accentHex(this)
        val altBg = UiStyleHelper.cardAltHex(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }

        val titleTv = TextView(this).apply {
            text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_title)
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(titleTv)

        val bodyText = buildString {
            append(DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_body))
            if (!hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                append("\\n\\n")
                append(DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_perm_note))
            }
        }
        val bodyTv = TextView(this).apply {
            text = bodyText
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(0f, 1.25f)
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(bodyTv)

        if (!hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val btnAllow = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_allow_notif)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached("#FFFFFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleRoundedBg(this@MainActivity, accentHex, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                    requestPermissionsIfMissing(
                        needCalendar = false,
                        needNotifications = true,
                        requestCode = REQ_PERMS_DEMO_WELCOME
                    )
                }
            }
            root.addView(
                btnAllow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                )
            )

            val btnSkip = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_continue_no_notif)
                isAllCaps = false
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(this@MainActivity, altBg, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                }
            }
            root.addView(
                btnSkip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(44)
                ).apply { topMargin = dp(8) }
            )
        } else {
            val btnOk = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_ok)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached("#FFFFFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleRoundedBg(this@MainActivity, accentHex, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                }
            }
            root.addView(
                btnOk,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                )
            )
        }

        dialog.setOnCancelListener {
            DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun requestNeededPermissionsForSettings() {"""

    if "private fun maybeShowDemoWelcomeCard()" not in text and old_req_helper in text:
        text = text.replace(old_req_helper, new_welcome_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 3. ShiftReminderScheduler.kt
def patch_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_enabled = '        val remindersEnabled = prefs.getBoolean("shift_reminders_enabled", true)'
    new_enabled = '        val remindersEnabled = DemoModeHelper.isShiftRemindersEnabled(context)'
    if old_enabled in text:
        text = text.replace(old_enabled, new_enabled, 1)

    old_cached = "        val cachedShifts = CalendarSyncHelper.loadCachedShifts(context)"
    new_cached = """        val cachedShifts = if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }"""
    if "if (DemoModeHelper.isDemoEnabled(context)) {\n            DemoModeHelper.generateDemoWorkShifts(context)" not in text and old_cached in text:
        text = text.replace(old_cached, new_cached, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 4. ShiftSummaryCardsHelper.kt
def patch_summary_cards(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_line = "        if (DemoModeHelper.isDemoEnabled(context)) return emptyList()\n        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)"
    new_line = "        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)"
    if old_line in text:
        text = text.replace(old_line, new_line, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


# 5. NativeShiftsWeekListSheet.kt
def patch_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cond = """            if (!DemoModeHelper.isDemoEnabled(context) &&
                UrlNormalizer.getSavedBaseUrl(context).isNotBlank() &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {"""

    new_cond = """            if ((DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()) &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {"""

    if old_cond in text:
        text = text.replace(old_cond, new_cond, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 6. ShiftRequestsHelper.kt
def patch_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ts = "        if (DemoModeHelper.isDemoEnabled(context)) return 0L"
    new_ts = "        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.getDemoRequestsRevision(context)"
    if old_ts in text:
        text = text.replace(old_ts, new_ts, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


# 7. CalendarChangeTracker.kt
def patch_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_revert = """    fun revertSingleChange(context: Context, item: CalendarChangeItem): Boolean {
        return try {"""

    new_revert = """    fun revertSingleChange(context: Context, item: CalendarChangeItem): Boolean {
        if (item.calendarId == -1L || DemoModeHelper.isDemoEnabled(context)) {
            return DemoModeHelper.revertDemoCalendarChange(context, item)
        }
        return try {"""

    if "DemoModeHelper.revertDemoCalendarChange(context, item)" not in text and old_revert in text:
        text = text.replace(old_revert, new_revert, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# 8. strings.xml (FI & EN)
STRINGS_FI = [
    ("demo_welcome_title", "Tervetuloa demotilaan"),
    (
        "demo_welcome_body",
        "Demotilan työvuoro on alkamassa 5 minuutin päästä, joten pääset kokeilemaan ilmoitusta ja pikaleimausta heti. Lisäksi yksi valmiiksi esitetty työvuorotoive käsitellään noin 3 minuutin kuluttua.",
    ),
    (
        "demo_welcome_perm_note",
        "Jos haluat testata pikaleimausta ja ilmoituksia, salli ilmoitusoikeudet alta. Voit myös halutessasi kieltäytyä ja jatkaa sovelluksen kokeilua ilman ilmoituksia.",
    ),
    ("demo_welcome_allow_notif", "Salli ilmoitukset"),
    ("demo_welcome_continue_no_notif", "Jatka ilman ilmoituksia"),
    ("demo_welcome_ok", "Selvä"),
]

STRINGS_EN = [
    ("demo_welcome_title", "Welcome to demo mode"),
    (
        "demo_welcome_body",
        "Your demo work shift starts in 5 minutes so you can test the notification and quick stamping right away. In addition, a pre-submitted shift request will be processed in about 3 minutes.",
    ),
    (
        "demo_welcome_perm_note",
        "To test quick stamping and notifications, allow notification permissions below. Declining is completely fine — you can still explore the app without notifications.",
    ),
    ("demo_welcome_allow_notif", "Allow notifications"),
    ("demo_welcome_continue_no_notif", "Continue without notifications"),
    ("demo_welcome_ok", "Got it"),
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
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("MainActivity.kt", patch_main_activity),
        ("ShiftReminderScheduler.kt", patch_reminder_scheduler),
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards),
        ("NativeShiftsWeekListSheet.kt", patch_week_list),
        ("ShiftRequestsHelper.kt", patch_requests_helper),
        ("CalendarChangeTracker.kt", patch_change_tracker),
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
