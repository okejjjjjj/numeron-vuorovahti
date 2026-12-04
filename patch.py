#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti korjaus- ja tehostuspatch (patch.py)
# - SettingsDialogHelper.kt:
#   * Välilehden vaihdon automaattitallennus kirjoittaa ja laukaisee onSaved():n vain oikeista muutoksista
#   * Jättää sync_calendar_enabled-kytkimen Tallenna-napille (kalenterin tyhjennysdialogi ja välitön synkka eivät ohitu)
#   * Siirtää focusListenerin scheduleShiftReminders-kutsun taustasäikeeseen
# - SessionCookieStore.kt & QuickStampActivity.kt:
#   * Korjaa WebView-evästeiden synkronoinnin race conditionin (loadUrl vasta removeAllCookies + writeCookiesToManager jälkeen)
# - CalendarSyncHelper.kt:
#   * Korjaa kuukausirajan yli ulottuvien koko päivän lomien sulautuksen osittaisessa synkronoinnissa
#   * Lisää muistivälimuistin loadCachedShifts-funktioon (poistaa toistuvan JSON-parsinnan)
#   * Lisää updateWidgets-parametrin saveCachedShifts/mergeAndSaveCachedShifts-funktioihin tuplapäivitysten välttämiseksi
# - MainActivity.kt & ShiftReminderReceiver.kt:
#   * Siirtää onSaved- ja BOOT_COMPLETED/MY_PACKAGE_REPLACED-hälytysajastukset taustasäikeeseen (goAsync + Dispatchers.IO)
#   * Poistaa SyncWorkerin kaksinkertaisen widget-päivityksen
# - NativeShiftsView.kt:
#   * Tallentaa vuorohaussa levyltä luetut kuukaudet memoryMonths-muistivälimuistiin
# - app/src/main/res/xml/data_extraction_rules.xml:
#   * Yhdenmukaistaa Android 12+ varmuuskopiosäännöt backup_rules.xml:n kanssa (vain NumeronPrefs.xml)
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen

import re
import sys
from pathlib import Path


DATA_EXTRACTION_RULES_XML = """<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup>
        <include domain="sharedpref" path="NumeronPrefs.xml" />
        <exclude domain="sharedpref" path="secure_numeron_prefs.xml" />
    </cloud-backup>
    <device-transfer>
        <include domain="sharedpref" path="NumeronPrefs.xml" />
        <exclude domain="sharedpref" path="secure_numeron_prefs.xml" />
    </device-transfer>
</data-extraction-rules>
"""


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app/src/main/res/xml") / filename,
        Path("src/main/res/xml") / filename,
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


def ensure_import(text: str, import_line: str) -> str:
    if import_line in text:
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_auto = """        autoPersistCurrentTab = { prevTabIdx ->
            val editor = prefs.edit()
            when (prevTabIdx) {
                0 -> {
                    editor
                        .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                        .putBoolean("amoled_black_theme", selectedThemeMode == UiStyleHelper.THEME_AMOLED)
                }
                1 -> {
                    val selCal = spinnerCalendar.selectedItem as? CalendarOption
                    editor
                        .putBoolean("sync_calendar_enabled", switchSyncCalendar.isChecked)
                        .putString("calendar_user_tag", editUserTag.text.toString().trim())
                        .putInt("color_morning_rgb", selectedMorningRgb)
                        .putInt("color_evening_rgb", selectedEveningRgb)
                        .putInt("color_night_rgb", selectedNightRgb)
                        .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, switchTintedShifts.isChecked)
                        .putBoolean("show_shift_periods", switchShowShiftPeriods.isChecked)
                        .putBoolean(PeriodBalanceManager.PREF_ENABLED, switchPeriodBalance.isChecked)
                        .putBoolean("show_finnish_holidays", switchShowHolidays.isChecked)
                        .putBoolean("show_short_rest_warning", switchShortRest.isChecked)
                        .putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)
                        .putString("home_unit_name", editHomeUnit.text.toString().trim())
                    if (selCal != null) {
                        editor.putLong("calendar_id", selCal.id)
                    }
                }
                2 -> {
                    val remMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)
                    val grdMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
                    editor
                        .putBoolean("shift_reminders_enabled", switchShiftReminders.isChecked)
                        .putInt("reminder_minutes", remMins)
                        .putBoolean("forgotten_stamp_guard_enabled", switchForgottenGuard.isChecked)
                        .putInt("forgotten_stamp_guard_minutes", grdMins)
                        .putBoolean("track_requests", switchTrackRequests.isChecked)
                    if (switchLivePill != null) {
                        editor.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked)
                    }
                }
            }
            editor.apply()
            if (prevTabIdx in 0..2) {
                didAutoPersistOnTabSwitch = true
            }
        }"""

    new_auto = """        autoPersistCurrentTab = { prevTabIdx ->
            val editor = prefs.edit()
            var tabChanged = false
            when (prevTabIdx) {
                0 -> {
                    val curMode = UiStyleHelper.getThemeMode(context)
                    if (selectedThemeMode != curMode) {
                        editor
                            .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                            .putBoolean("amoled_black_theme", selectedThemeMode == UiStyleHelper.THEME_AMOLED)
                        tabChanged = true
                    }
                }
                1 -> {
                    // sync_calendar_enabled tallennetaan Tallenna-napilla, jotta synkronoinnin
                    // poisto-/käynnistysdialogit eivät ohitu välilehteä vaihdettaessa.
                    val newUserTag = editUserTag.text.toString().trim()
                    val newHomeUnit = editHomeUnit.text.toString().trim()
                    if (newUserTag != prefs.getString("calendar_user_tag", "").orEmpty()) {
                        editor.putString("calendar_user_tag", newUserTag)
                        tabChanged = true
                    }
                    if (selectedMorningRgb != prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)) {
                        editor.putInt("color_morning_rgb", selectedMorningRgb)
                        tabChanged = true
                    }
                    if (selectedEveningRgb != prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)) {
                        editor.putInt("color_evening_rgb", selectedEveningRgb)
                        tabChanged = true
                    }
                    if (selectedNightRgb != prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)) {
                        editor.putInt("color_night_rgb", selectedNightRgb)
                        tabChanged = true
                    }
                    if (switchTintedShifts.isChecked != prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)) {
                        editor.putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, switchTintedShifts.isChecked)
                        tabChanged = true
                    }
                    if (switchShowShiftPeriods.isChecked != prefs.getBoolean("show_shift_periods", true)) {
                        editor.putBoolean("show_shift_periods", switchShowShiftPeriods.isChecked)
                        tabChanged = true
                    }
                    if (switchPeriodBalance.isChecked != prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)) {
                        editor.putBoolean(PeriodBalanceManager.PREF_ENABLED, switchPeriodBalance.isChecked)
                        tabChanged = true
                    }
                    if (switchShowHolidays.isChecked != prefs.getBoolean("show_finnish_holidays", true)) {
                        editor.putBoolean("show_finnish_holidays", switchShowHolidays.isChecked)
                        tabChanged = true
                    }
                    if (switchShortRest.isChecked != prefs.getBoolean("show_short_rest_warning", true)) {
                        editor.putBoolean("show_short_rest_warning", switchShortRest.isChecked)
                        tabChanged = true
                    }
                    if (switchHighlightOther.isChecked != prefs.getBoolean("highlight_other_location_shifts", true)) {
                        editor.putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)
                        tabChanged = true
                    }
                    if (newHomeUnit != prefs.getString("home_unit_name", "").orEmpty()) {
                        editor.putString("home_unit_name", newHomeUnit)
                        tabChanged = true
                    }
                    val selCal = if (asyncInitCompleted) spinnerCalendar.selectedItem as? CalendarOption else null
                    if (selCal != null && selCal.id != prefs.getLong("calendar_id", -1L)) {
                        editor.putLong("calendar_id", selCal.id)
                        tabChanged = true
                    }
                }
                2 -> {
                    val remMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)
                    val grdMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
                    if (switchShiftReminders.isChecked != prefs.getBoolean("shift_reminders_enabled", true)) {
                        editor.putBoolean("shift_reminders_enabled", switchShiftReminders.isChecked)
                        tabChanged = true
                    }
                    if (remMins != prefs.getInt("reminder_minutes", 30)) {
                        editor.putInt("reminder_minutes", remMins)
                        tabChanged = true
                    }
                    if (switchForgottenGuard.isChecked != prefs.getBoolean("forgotten_stamp_guard_enabled", true)) {
                        editor.putBoolean("forgotten_stamp_guard_enabled", switchForgottenGuard.isChecked)
                        tabChanged = true
                    }
                    if (grdMins != prefs.getInt("forgotten_stamp_guard_minutes", 15)) {
                        editor.putInt("forgotten_stamp_guard_minutes", grdMins)
                        tabChanged = true
                    }
                    if (switchTrackRequests.isChecked != prefs.getBoolean("track_requests", true)) {
                        editor.putBoolean("track_requests", switchTrackRequests.isChecked)
                        tabChanged = true
                    }
                    if (switchLivePill != null && switchLivePill.isChecked != ShiftReminderReceiver.isLivePillEnabled(context)) {
                        editor.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked)
                        tabChanged = true
                    }
                }
            }
            if (tabChanged) {
                editor.apply()
                didAutoPersistOnTabSwitch = true
            }
        }"""

    if "var tabChanged = false" not in text and old_auto in text:
        text = text.replace(old_auto, new_auto, 1)

    old_focus_sched = """                if (!lastExactAllowed && nowExact) {
                    CalendarSyncHelper.scheduleShiftReminders(context)
                }"""
    new_focus_sched = """                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    CoroutineScope(Dispatchers.IO).launch {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    }
                }"""
    if old_focus_sched in text:
        text = text.replace(old_focus_sched, new_focus_sched, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: muutosperusteinen välilehtitallennus ja taustasäikeen hälytysajastus")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sync = """    fun syncToWebViewCookieManager(context: Context, baseUrl: String) {
        if (baseUrl.isBlank()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            val cookies = getCookieMap(context, baseUrl)
            if (prefs.getBoolean(PREF_WEBVIEW_CLEAR, false)) {
                prefs.edit().putBoolean(PREF_WEBVIEW_CLEAR, false).apply()
                cm.removeAllCookies {
                    try {
                        writeCookiesToManager(cm, baseUrl, cookies)
                    } catch (_: Exception) {
                    }
                }
            } else {
                writeCookiesToManager(cm, baseUrl, cookies)
            }
        } catch (_: Exception) {
        }
    }"""

    new_sync = """    fun syncToWebViewCookieManager(
        context: Context,
        baseUrl: String,
        onReady: (() -> Unit)? = null
    ) {
        if (baseUrl.isBlank()) {
            onReady?.invoke()
            return
        }
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            val cookies = getCookieMap(context, baseUrl)
            if (prefs.getBoolean(PREF_WEBVIEW_CLEAR, false)) {
                prefs.edit().putBoolean(PREF_WEBVIEW_CLEAR, false).apply()
                cm.removeAllCookies {
                    try {
                        writeCookiesToManager(cm, baseUrl, cookies)
                    } catch (_: Exception) {
                    } finally {
                        onReady?.invoke()
                    }
                }
            } else {
                writeCookiesToManager(cm, baseUrl, cookies)
                onReady?.invoke()
            }
        } catch (_: Exception) {
            onReady?.invoke()
        }
    }"""

    if "onReady: (() -> Unit)? = null" not in text and old_sync in text:
        text = text.replace(old_sync, new_sync, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: lisätty onReady-callback evästeiden synkronointiin")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wv_cookies = """        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)"""

    new_wv_cookies = """        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)"""

    old_wv_load = """        wv.loadUrl("$baseUrl/WorktimeStamping")
    }"""

    new_wv_load = """        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {
            wv.post {
                if (!isCompleted && hiddenWebView === wv) {
                    wv.loadUrl("$baseUrl/WorktimeStamping")
                }
            }
        }
    }"""

    if "SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {" not in text and old_wv_cookies in text and old_wv_load in text:
        text = text.replace(old_wv_cookies, new_wv_cookies, 1)
        text = text.replace(old_wv_load, new_wv_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: WebView odottaa evästeiden synkronoinnin ennen loadUrl-kutsua")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "import java.time.LocalDate")

    old_lock = "    private val syncLock = Any()"
    new_lock = """    private val syncLock = Any()
    private val cacheLock = Any()
    @Volatile
    private var cachedShiftsRawJson: String? = null
    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null"""
    if "private val cacheLock = Any()" not in text and old_lock in text:
        text = text.replace(old_lock, new_lock, 1)

    old_cache_block = """    fun mergeAndSaveCachedShifts(
        context: Context,
        fetchedMonths: Set<YearMonth>,
        newShifts: List<WorkShift>
    ): List<WorkShift> {
        val existingCached = loadCachedShifts(context).orEmpty()
        val kept = existingCached.filterNot { sh ->
            YearMonth.from(sh.start) in fetchedMonths ||
                (!sh.isAllDayLeave && YearMonth.from(sh.end) in fetchedMonths)
        }
        val merged = NumeronParser.mergeConsecutiveLeaves(kept + newShifts)
        saveCachedShifts(context, merged)
        return merged
    }

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>) {
        val zone = ZoneId.systemDefault()
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("cached_work_shifts_json", arr.toString())
            .apply()
        ShiftWidgetProvider.updateAllWidgets(context)
    }

    fun hasCachedShifts(context: Context): Boolean {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !raw.isNullOrBlank()
    }

    fun loadCachedShifts(context: Context): List<WorkShift>? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null) ?: return null
        return try {
            val zone = ZoneId.systemDefault()
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val startMs = obj.getLong("startMs")
                val endMs = obj.getLong("endMs")
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime(),
                        end = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime(),
                        isAllDayLeave = obj.optBoolean("isAllDayLeave", false),
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }"""

    new_cache_block = """    fun mergeAndSaveCachedShifts(
        context: Context,
        fetchedMonths: Set<YearMonth>,
        newShifts: List<WorkShift>,
        updateWidgets: Boolean = true
    ): List<WorkShift> {
        val existingCached = loadCachedShifts(context).orEmpty()
        val kept = mutableListOf<WorkShift>()
        for (sh in existingCached) {
            if (!sh.isAllDayLeave) {
                val touchesFetched = YearMonth.from(sh.start) in fetchedMonths ||
                    YearMonth.from(sh.end) in fetchedMonths
                if (!touchesFetched) kept.add(sh)
            } else {
                val startDate = sh.start.toLocalDate()
                val endExcl = sh.end.toLocalDate()
                if (!endExcl.isAfter(startDate)) continue
                var d = startDate
                var segStart: LocalDate? = null
                while (d.isBefore(endExcl)) {
                    val keepDay = YearMonth.from(d) !in fetchedMonths
                    if (keepDay) {
                        if (segStart == null) segStart = d
                    } else if (segStart != null) {
                        kept.add(sh.copy(start = segStart.atStartOfDay(), end = d.atStartOfDay()))
                        segStart = null
                    }
                    d = d.plusDays(1)
                }
                if (segStart != null) {
                    kept.add(sh.copy(start = segStart.atStartOfDay(), end = endExcl.atStartOfDay()))
                }
            }
        }
        val merged = NumeronParser.mergeConsecutiveLeaves(kept + newShifts)
        saveCachedShifts(context, merged, updateWidgets = updateWidgets)
        return merged
    }

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
        val zone = ZoneId.systemDefault()
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }
        val raw = arr.toString()
        val snapshot = shifts.toList()
        synchronized(cacheLock) {
            cachedShiftsRawJson = raw
            cachedShiftsList = snapshot
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("cached_work_shifts_json", raw)
            .apply()
        if (updateWidgets) {
            ShiftWidgetProvider.updateAllWidgets(context)
        }
    }

    fun hasCachedShifts(context: Context): Boolean {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !raw.isNullOrBlank()
    }

    fun loadCachedShifts(context: Context): List<WorkShift>? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        if (raw == null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = null
                cachedShiftsList = null
            }
            return null
        }
        synchronized(cacheLock) {
            if (raw == cachedShiftsRawJson && cachedShiftsList != null) {
                return cachedShiftsList
            }
        }
        val parsed = try {
            val zone = ZoneId.systemDefault()
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val startMs = obj.getLong("startMs")
                val endMs = obj.getLong("endMs")
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime(),
                        end = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime(),
                        isAllDayLeave = obj.optBoolean("isAllDayLeave", false),
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
            }
        }
        return parsed
    }"""

    if "val keepDay = YearMonth.from(d) !in fetchedMonths" not in text and old_cache_block in text:
        text = text.replace(old_cache_block, new_cache_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: muistivälimuisti, kuukausirajan lomien katkaisu ja updateWidgets-lippu")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_on_saved = """                onSaved = {
                    applyAppThemeColors()
                    CalendarSyncHelper.scheduleShiftReminders(this)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
                    ShiftWidgetProvider.updateAllWidgets(this)
                    QuickStampTileService.requestTileUpdate(this)
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                }"""

    new_on_saved = """                onSaved = {
                    applyAppThemeColors()
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                    scope.launch(Dispatchers.IO) {
                        CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                        ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
                        QuickStampTileService.requestTileUpdate(this@MainActivity)
                    }
                }"""

    if old_on_saved in text:
        text = text.replace(old_on_saved, new_on_saved, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: onSaved I/O-toiminnot siirretty taustasäikeeseen")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_boot = """        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED || exactAlarmChanged) {
            CalendarSyncHelper.scheduleShiftReminders(context)
            ensureBackgroundSyncScheduled(context)
        }"""

    new_boot = """        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED || exactAlarmChanged) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    ensureBackgroundSyncScheduled(appCtx)
                } finally {
                    pendingResult.finish()
                }
            }
        }"""

    if old_boot in text:
        text = text.replace(old_boot, new_boot, 1)

    old_worker_merge = "val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(appContext, fetchedMonthSet, parsedShifts)"
    new_worker_merge = "val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(appContext, fetchedMonthSet, parsedShifts, updateWidgets = false)"
    if old_worker_merge in text:
        text = text.replace(old_worker_merge, new_worker_merge, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: boot-ajastus taustasäikeeseen ja widgetin tuplapäivitys poistettu")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_search_disk = """                        val mem = getMemoryMonth(ym)?.first
                        val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)"""

    new_search_disk = """                        val mem = getMemoryMonth(ym)?.first
                        val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)?.also { loaded ->
                            val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, ym.year, ym.monthValue)
                            storeMemoryMonth(ym, loaded, savedAt)
                        }"""

    if "storeMemoryMonth(ym, loaded, savedAt)" not in text and old_search_disk in text:
        text = text.replace(old_search_disk, new_search_disk, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: vuorohaun levyluku hyödyntää memoryMonths-muistivälimuistia")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_data_extraction_rules(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if text.strip() != DATA_EXTRACTION_RULES_XML.strip():
        write_text_keep_nl(path, DATA_EXTRACTION_RULES_XML, nl)
        print("  [PÄIVITETTY] data_extraction_rules.xml: rajattu varmuuskopiointi vain NumeronPrefs.xml-tiedostoon")
        return True
    print("  [OK - jo sovellettu] data_extraction_rules.xml")
    return False


def main() -> int:
    changed = 0
    tasks = [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("MainActivity.kt", patch_main_activity),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("data_extraction_rules.xml", patch_data_extraction_rules),
    ]

    for fname, fn in tasks:
        p = find_file(fname)
        if p is not None:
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
