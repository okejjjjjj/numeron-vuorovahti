#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti korjaus- ja siivousskripti (patch.py)
# - Korjaa auditoidut bugit, yhdenmukaistaa oletusasetukset ja demotilan sekä siivoaa kuolleen koodin
# - Jättää QuickStampActivityn WebView-varapolun ja StampingWebHelperin käyttöön
# - Ei korota versionCode/versionName-arvoja, koska .github/workflows/build.yml
#   suorittaa Bump versions -vaiheen heti patch.py:n jälkeen (vältetään tuplakorotus)

import re
import sys
from pathlib import Path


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

    text = text.replace("import java.time.DayOfWeek\n", "")
    text = text.replace("import java.time.LocalDate\n", "")

    old_sel = """        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                persistTabChangesOnSwitch(context = context)
            }
            activeTabIdx = idx"""

    new_sel = """        var activeTabIdx = 0
        var didAutoPersistOnTabSwitch = false
        var savedExplicitly = false
        var autoPersistCurrentTab: ((Int) -> Unit)? = null

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                autoPersistCurrentTab?.invoke(activeTabIdx)
            }
            activeTabIdx = idx"""

    if "var autoPersistCurrentTab:" not in text and old_sel in text:
        text = text.replace(old_sel, new_sel, 1)

    old_init_tab = "        selectSettingsTab(0, slideDirection = 0, animatePill = false)"
    new_init_tab = """        autoPersistCurrentTab = { prevTabIdx ->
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
        }

        selectSettingsTab(0, slideDirection = 0, animatePill = false)"""

    if "autoPersistCurrentTab = {" not in text and old_init_tab in text:
        text = text.replace(old_init_tab, new_init_tab, 1)

    old_finish_save = """            fun finishSave(forceSync: Boolean = false) {
                dialog.dismiss()"""
    new_finish_save = """            fun finishSave(forceSync: Boolean = false) {
                savedExplicitly = true
                dialog.dismiss()"""
    if "savedExplicitly = true" not in text and old_finish_save in text:
        text = text.replace(old_finish_save, new_finish_save, 1)

    old_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true"""
    new_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            if (didAutoPersistOnTabSwitch && !savedExplicitly) {
                onSaved()
            }"""
    if "if (didAutoPersistOnTabSwitch && !savedExplicitly)" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    text = re.sub(
        r"\n    fun persistTabChangesOnSwitch\([\s\S]*?\n    \}\n",
        "\n",
        text,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: välilehtien automaattitallennus ja siivous")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "import java.time.YearMonth")

    old_keys_cls = """    private data class ShiftColorKeys(
        val greenKey: String?,
        val orangeKey: String?,
        val purpleKey: String?
    )"""
    new_keys_cls = """    private data class ShiftColorKeys(
        val greenKey: String?,
        val orangeKey: String?,
        val purpleKey: String?,
        val basilGreenKey: String? = null
    )"""
    if "val basilGreenKey:" not in text and old_keys_cls in text:
        text = text.replace(old_keys_cls, new_keys_cls, 1)

    text = re.sub(r"\n{4,}", "\n\n", text)
    old_vac = """    private fun isVacationLeaveShift(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val lower = shift.title.trim().lowercase()
        return lower == "loma" ||
            lower.contains("vuosiloma") ||
            lower.contains("talviloma") ||
            lower.contains("kesäloma") ||
            lower.contains("säästövapaa") ||
            lower.contains("lomarahavapaa") ||
            lower.contains("loma")
    }"""
    new_vac = """    private fun isVacationLeaveShift(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val lower = shift.title.trim().lowercase()
        if (lower.contains("sairaus") || lower.contains("sairas") || lower.contains("sick")) return false
        return lower.contains("loma") ||
            lower.contains("säästövapaa") ||
            lower.contains("lomarahavapaa") ||
            lower.contains("leave")
    }"""
    if old_vac in text:
        text = text.replace(old_vac, new_vac, 1)

    old_keys_ret = """        return ShiftColorKeys(
            greenKey = findClosestKey(morningRgb),
            orangeKey = findClosestKey(eveningRgb),
            purpleKey = findClosestKey(nightRgb)
        )"""
    new_keys_ret = """        return ShiftColorKeys(
            greenKey = findClosestKey(morningRgb),
            orangeKey = findClosestKey(eveningRgb),
            purpleKey = findClosestKey(nightRgb),
            basilGreenKey = findClosestKey(Color.rgb(11, 128, 67))
        )"""
    if "basilGreenKey = findClosestKey(" not in text and old_keys_ret in text:
        text = text.replace(old_keys_ret, new_keys_ret, 1)

    old_pick = """        if (shift.isAllDayLeave) {
            return if (isVacationLeaveShift(shift)) keys.greenKey else null
        }"""
    new_pick = """        if (shift.isAllDayLeave) {
            return if (isVacationLeaveShift(shift)) (keys.basilGreenKey ?: keys.greenKey) else null
        }"""
    if old_pick in text:
        text = text.replace(old_pick, new_pick, 1)

    old_sync_sig = """    fun syncShiftsToCalendar(
        context: Context,
        calendarId: Long,
        shifts: List<WorkShift>
    ): List<CalendarChangeItem> = synchronized(syncLock) {"""
    new_sync_sig = """    fun syncShiftsToCalendar(
        context: Context,
        calendarId: Long,
        shifts: List<WorkShift>,
        syncedMonths: Set<YearMonth>? = null
    ): List<CalendarChangeItem> = synchronized(syncLock) {"""
    if "syncedMonths: Set<YearMonth>? = null" not in text and old_sync_sig in text:
        text = text.replace(old_sync_sig, new_sync_sig, 1)

    old_del_guard = """        for (removedEx in unmatchedOwned) {
            if (maxSyncedEndMs == null || removedEx.startMs >= maxSyncedEndMs) continue"""
    new_del_guard = """        for (removedEx in unmatchedOwned) {
            if (syncedMonths != null) {
                val exZone = if (removedEx.isAllDay) ZoneOffset.UTC else systemZone
                val exYm = YearMonth.from(Instant.ofEpochMilli(removedEx.startMs).atZone(exZone).toLocalDate())
                if (exYm !in syncedMonths) continue
            } else if (maxSyncedEndMs == null || removedEx.startMs >= maxSyncedEndMs) {
                continue
            }"""
    if "if (syncedMonths != null)" not in text and old_del_guard in text:
        text = text.replace(old_del_guard, new_del_guard, 1)

    merge_anchor = "    fun saveCachedShifts(context: Context, shifts: List<WorkShift>) {"
    merge_helper = """    fun mergeAndSaveCachedShifts(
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

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>) {"""
    if "fun mergeAndSaveCachedShifts(" not in text and merge_anchor in text:
        text = text.replace(merge_anchor, merge_helper, 1)

    demo_del_anchor = "    fun deleteFutureSyncedEvents(context: Context, calendarId: Long): Int {"
    demo_del_helper = """    fun deleteDemoSyncedEvents(context: Context, calendarId: Long): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return 0
        }
        val resolver = context.contentResolver
        val userTag = getUserTag(context)
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calendarId.toString())
        val demoIds = mutableListOf<Long>()

        resolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1) ?: ""
                val loc = c.getString(2) ?: ""
                val desc = c.getString(3) ?: ""
                if (belongsToAnotherUser(desc, userTag)) continue
                if (!belongsToCurrentUser(desc, title, userTag)) continue
                val isDemoEvent = title.contains("(Demo)", ignoreCase = true) ||
                    loc.equals("Keskusyksikkö Helmi", ignoreCase = true) ||
                    loc.equals("Central Care Unit Helmi", ignoreCase = true) ||
                    loc.equals("Demo-osasto A", ignoreCase = true) ||
                    loc.equals("Demo Ward A", ignoreCase = true) ||
                    desc.contains("Mennyt sairauslomapäivä", ignoreCase = true) ||
                    desc.contains("Past sick leave", ignoreCase = true)
                if (isDemoEvent) {
                    demoIds.add(id)
                }
            }
        }
        var deletedCount = 0
        for (id in demoIds) {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
            if (resolver.delete(uri, null, null) > 0) {
                deletedCount++
            }
        }
        return deletedCount
    }

    fun deleteFutureSyncedEvents(context: Context, calendarId: Long): Int {"""
    if "fun deleteDemoSyncedEvents(" not in text and demo_del_anchor in text:
        text = text.replace(demo_del_anchor, demo_del_helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: kiinteä basilika-lomaväri, sairausloma-esto, syncedMonths-suojaus ja demopoisto")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "import java.time.format.DateTimeFormatter")
    text = ensure_import(text, "import kotlinx.coroutines.CoroutineScope")
    text = ensure_import(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import(text, "import kotlinx.coroutines.launch")

    if "private const val MAX_DEMO_HISTORY_ROWS = 20" not in text:
        text = text.replace(
            '    private const val PREFS_NAME = "NumeronPrefs"',
            '    private const val PREFS_NAME = "NumeronPrefs"\n'
            '    private const val MAX_DEMO_HISTORY_ROWS = 20\n'
            '    private val FMT_FULL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")\n'
            '    private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")',
            1,
        )

    text = text.replace(
        '        prefs.edit().putBoolean("demo_mode", demo).apply()\n        if (!demo) clearDemoDataOnExit(context)\n',
        '        prefs.edit().putBoolean("demo_mode", demo).apply()\n',
    )

    new_demo_tail = """    fun defaultDemoStampHistory(context: Context): String {
        val today = LocalDate.now()
        val pastWork = generateDemoWorkShifts(context)
            .filter { !it.isAllDayLeave && it.start.toLocalDate().isBefore(today) }
            .maxByOrNull { it.start }
        return if (pastWork != null) {
            val dStr = pastWork.start.toLocalDate().format(FMT_FULL_DATE)
            val sStr = pastWork.start.toLocalTime().format(FMT_TIME)
            val eStr = pastWork.end.toLocalTime().format(FMT_TIME)
            "$dStr | $eStr | Ulos\\n$dStr | $sStr | Sisään"
        } else {
            val prev = today.minusDays(2).format(FMT_FULL_DATE)
            "$prev | 15:00 | Ulos\\n$prev | 07:00 | Sisään"
        }
    }

    fun recordDemoStamp(context: Context, wantIn: Boolean): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowDate = LocalDate.now().format(FMT_FULL_DATE)
        val nowTime = LocalTime.now().format(FMT_TIME)
        val defaultHistory = defaultDemoStampHistory(context)
        val oldHistory = prefs.getString("demo_stamp_history", defaultHistory) ?: defaultHistory
        val dirFi = if (wantIn) "Sisään" else "Ulos"
        val newHistory = ("$nowDate | $nowTime | $dirFi\\n$oldHistory")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_DEMO_HISTORY_ROWS)
            .joinToString("\\n")
        prefs.edit()
            .putBoolean("demo_stamped_in", wantIn)
            .putString("demo_stamp_history", newHistory)
            .apply()
        return nowTime
    }

    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val en = isEnglish(context)
        val today = LocalDate.now()
        return listOf(
            PersonRequestItem(
                id = 1,
                type = if (en) "Day off" else "Vapaapäivä",
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = if (en) "Family event" else "Perhejuhla",
                statusCode = 50,
                statusDescription = if (en) "Approved" else "Hyväksytty",
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = System.currentTimeMillis() - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = if (en) "Morning shift" else "Aamuvuoro",
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = if (en) "Pending" else "Odottaa käsittelyä",
                belongsToSeries = false,
                approvedBy = "",
                approvedDateMs = null
            )
        )
    }

    fun clearDemoDataOnExit(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("cached_work_shifts_json")
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_language")
            .remove("demo_shift_variant")
            .apply()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                appCtx.cacheDir?.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            }
            try {
                CalendarChangeTracker.clearChanges(appCtx)
            } catch (_: Exception) {
            }
            try {
                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                if (calId != null) {
                    CalendarSyncHelper.deleteDemoSyncedEvents(appCtx, calId)
                }
            } catch (_: Exception) {
            }
            try {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
            } catch (_: Exception) {
            }
        }
    }
}
"""

    m_clear = re.search(r"    fun clearDemoDataOnExit\(context: Context\) \{[\s\S]*$", text)
    if m_clear and "fun generateDemoRequests(" not in text:
        text = text[: m_clear.start()] + new_demo_tail

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: keskitetty demodata ja turvallinen taustasiivous")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ws = """                    shifts.add(
                        WorkShift(
                            title = nameText,
                            start = leaveStart,
                            end = leaveEnd,"""
    new_ws = """                    shifts.add(
                        WorkShift(
                            title = normalizedTitle,
                            start = leaveStart,
                            end = leaveEnd,"""
    if old_ws in text:
        text = text.replace(old_ws, new_ws, 1)

    text = text.replace(
        "    fun extractCircleDates(html: String): Set<LocalDate> = extractCircleDatesFromDoc(Jsoup.parse(html))\n\n",
        "",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: normalizedTitle käyttöön ja kuollut extractCircleDates poistettu")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_demo = "        if (DemoModeHelper.isDemoEnabled(context)) return emptyList()"
    new_demo = "        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.generateDemoRequests(context)"
    if old_demo in text:
        text = text.replace(old_demo, new_demo, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt: keskitetyt demotoiveet kaikkiin näkymiin")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_demo_req = re.compile(
        r"            val today = LocalDate\.now\(\)\n            val demoItems = listOf\([\s\S]*?\n            \)\n            renderRequestsIfChanged\(if \(filter == \"removed\"\) emptyList\(\) else demoItems\)"
    )
    new_demo_req = (
        "            val demoItems = DemoModeHelper.generateDemoRequests(context)\n"
        '            renderRequestsIfChanged(if (filter == "removed") emptyList() else demoItems)'
    )
    if "DemoModeHelper.generateDemoRequests(context)" not in text and old_demo_req.search(text):
        text = old_demo_req.sub(new_demo_req, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: käyttää DemoModeHelper.generateDemoRequests")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        """                val mergedReqBadges = (
                    ShiftRequestsHelper.mergeRequestsForDate(
                        date = date,
                        displayRequests = dayData?.requests.orEmpty(),
                        cachedRequests = cachedUserRequests
                    ) + getDemoUserRequestsForDate(date, en)
                ).distinctBy { it.first.lowercase() }""",
        """                val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(
                    date = date,
                    displayRequests = dayData?.requests.orEmpty(),
                    cachedRequests = cachedUserRequests
                )""",
    )
    text = text.replace(
        """        val mergedDayRequests = (
            ShiftRequestsHelper.mergeRequestsForDate(
                date = date,
                displayRequests = dayData?.requests.orEmpty(),
                cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
            ) + getDemoUserRequestsForDate(date, en)
        ).distinctBy { it.first.lowercase() }""",
        """        val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
            date = date,
            displayRequests = dayData?.requests.orEmpty(),
            cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
        )""",
    )
    text = text.replace(
        """                val mergedDayRequests = (
                    ShiftRequestsHelper.mergeRequestsForDate(
                        date = entry.date,
                        displayRequests = dayDisplayRequests,
                        cachedRequests = cachedUserRequests
                    ) + getDemoUserRequestsForDate(entry.date, en)
                ).distinctBy { it.first.lowercase() }""",
        """                val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
                    date = entry.date,
                    displayRequests = dayDisplayRequests,
                    cachedRequests = cachedUserRequests
                )""",
    )

    text = re.sub(
        r"    private fun getDemoUserRequestsForDate\([\s\S]*?\n    \}\n\n",
        "",
        text,
    )

    old_demo_week = """    private fun buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
        val en = DemoModeHelper.isEnglish(context)
        val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
        val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"
        val entries = ArrayList<DayListEntry>(7)
        for (off in 0L..6L) {
            val d = wkMon.plusDays(off)
            val monthData = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, d.year, d.monthValue)
            val dayData = monthData?.days?.get(d)"""

    new_demo_week = """    private fun buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
        val en = DemoModeHelper.isEnglish(context)
        val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
        val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"
        val monthCache = HashMap<YearMonth, MonthDisplayData?>()
        val entries = ArrayList<DayListEntry>(7)
        for (off in 0L..6L) {
            val d = wkMon.plusDays(off)
            val ym = YearMonth.from(d)
            val monthData = monthCache.getOrPut(ym) {
                NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
            }
            val dayData = monthData?.days?.get(d)"""

    if old_demo_week in text:
        text = text.replace(old_demo_week, new_demo_week, 1)

    old_nsv_sync = """                                    val existingCached = CalendarSyncHelper.loadCachedShifts(context).orEmpty()
                                    val mergedMonths = existingCached.filterNot { sh ->
                                        YearMonth.from(sh.start) == monthYearMonth ||
                                            (!sh.isAllDayLeave && YearMonth.from(sh.end) == monthYearMonth)
                                    } + enriched
                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(mergedMonths)
                                    CalendarSyncHelper.saveCachedShifts(context, allShifts)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)
                                    val detected = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts)
                                    } else {"""

    new_nsv_sync = """                                    val fetchedMonthSet = setOf(monthYearMonth)
                                    val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(context, fetchedMonthSet, enriched)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)
                                    val detected = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts, syncedMonths = fetchedMonthSet)
                                    } else {"""

    if old_nsv_sync in text:
        text = text.replace(old_nsv_sync, new_nsv_sync, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: optimoitu demoviikko, keskitetyt demotoiveet ja syncedMonths")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("        private const val MAX_DEMO_HISTORY_ROWS = 20\n", "")

    if "private var lastRenderedClockInReady: Boolean? = null" not in text:
        text = text.replace(
            "    private var lastRenderedCompletedKey: String? = null",
            "    private var lastRenderedCompletedKey: String? = null\n    private var lastRenderedClockInReady: Boolean? = null",
            1,
        )

    old_rs_check = """        val compKey = if (comp != null) {
            "${comp.inDt}|${comp.outDt}|${comp.deltaMinutes}|${comp.displayedShiftIsUpcomingLater}"
        } else {
            "NONE"
        }
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey
        ) {
            updateWorkingStatusPill(comp)
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey"""

    new_rs_check = """        val compKey = if (comp != null) {
            "${comp.inDt}|${comp.outDt}|${comp.deltaMinutes}|${comp.displayedShiftIsUpcomingLater}"
        } else {
            "NONE"
        }
        val clockInReady = isDemo || !state.nextDirection.equals("IN", ignoreCase = true) || isClockInReadyWindow(state)
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady
        ) {
            updateWorkingStatusPill(comp)
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady"""

    if "val clockInReady =" not in text and old_rs_check in text:
        text = text.replace(old_rs_check, new_rs_check, 1)

    if "lastRenderedClockInReady = null" not in text:
        text = text.replace(
            "            lastRenderedCompletedKey = null\n",
            "            lastRenderedCompletedKey = null\n            lastRenderedClockInReady = null\n",
            1,
        )

    text = re.sub(
        r"\n    private fun hasScheduledShiftForClockIn\(state: StampingPageState\): Boolean \{[\s\S]*?\n    \}\n",
        "\n",
        text,
    )

    old_demo_block = re.compile(
        r"    private fun defaultDemoHistory\(\): String \{[\s\S]*?    private fun dp\(value: Int\): Int"
    )
    new_demo_block = """    private fun buildDemoState(): StampingPageState {
        val en = DemoModeHelper.isEnglish(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isIn = prefs.getBoolean("demo_stamped_in", false)
        val defaultHist = DemoModeHelper.defaultDemoStampHistory(context)
        val rawHist = prefs.getString("demo_stamp_history", defaultHist) ?: defaultHist
        val today = LocalDate.now()
        val todayStr = today.format(FMT_FULL_DATE)

        val rows = rawHist.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|").map { it.trim() }
                if (parts.size < 3) return@mapNotNull null
                val dayDisplay = if (parts[0] == todayStr) (if (en) "Today" else "Tänään") else parts[0]
                val isRowIn = parts[2].equals("Sisään", true) || parts[2].equals("In", true)
                val dirLabel = if (en) (if (isRowIn) "In" else "Out") else (if (isRowIn) "Sisään" else "Ulos")
                StampHistoryRow("", dayDisplay, parts[1], dirLabel, isRowIn, "")
            }
            .toList()

        val todayDemoShift = (cachedWorkShifts ?: DemoModeHelper.generateDemoWorkShifts(context))
            .firstOrNull { !it.isAllDayLeave && it.start.toLocalDate() == today }
        val shiftTimesText = if (todayDemoShift != null) {
            "${todayDemoShift.start.toLocalTime().format(FMT_TIME)} - ${todayDemoShift.end.toLocalTime().format(FMT_TIME)}"
        } else {
            "07:00 - 15:00"
        }
        val workplaceText = todayDemoShift?.location?.takeIf { it.isNotBlank() }
            ?: if (en) "Central Care Unit Helmi" else "Keskusyksikkö Helmi"
        val detailsText = todayDemoShift?.description?.takeIf { it.isNotBlank() }
            ?: if (en) "Morning • Nurse" else "Aamu • Hoitaja"

        return StampingPageState(
            shiftTimes = shiftTimesText,
            shiftWorkplace = workplaceText,
            shiftDetails = detailsText,
            nextDirection = if (isIn) "OUT" else "IN",
            punchButtonText = if (en) {
                if (isIn) "Clock Out" else "Clock In"
            } else {
                if (isIn) "Leimaa Ulos" else "Leimaa Sisään"
            },
            defaultReasonCode = 0,
            reasonCodes = listOf(
                StampReasonCode(0, if (en) "Normal working time" else "Normaali työaika"),
                StampReasonCode(7, if (en) "Work matter" else "Työasia")
            ),
            latestStamps = rows,
            hasMoreStamps = false,
            currentTake = rows.size,
            verificationToken = "",
            saveStampUrl = "",
            validateStampSaveUrl = "",
            getMoreStampsUrl = "",
            fromCache = false
        )
    }

    private fun recordDemoStamp(wantIn: Boolean) {
        DemoModeHelper.recordDemoStamp(context, wantIn)
    }

    private fun dp(value: Int): Int"""

    if "DemoModeHelper.defaultDemoStampHistory(context)" not in text and old_demo_block.search(text):
        text = old_demo_block.sub(new_demo_block, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: 90 min live-päivitys, yhdenmukainen demotila ja kuolleen koodin poisto")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_demo_qs = """                val nowDate = LocalDate.now().format(FMT_FULL_DATE)
                val nowTime = LocalTime.now().format(FMT_TIME)
                val yest = LocalDate.now().minusDays(1).format(FMT_FULL_DATE)
                val defaultHistory = "$yest | 14:30 | Ulos\\n$yest | 07:00 | Sisään"
                val oldHistory = prefs.getString("demo_stamp_history", defaultHistory) ?: defaultHistory
                val dirFi = if (wantIn) "Sisään" else "Ulos"
                val newHistory = ("$nowDate | $nowTime | $dirFi\\n$oldHistory")
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(MAX_DEMO_HISTORY_ROWS)
                    .joinToString("\\n")
                prefs.edit()
                    .putBoolean("demo_stamped_in", wantIn)
                    .putString("demo_stamp_history", newHistory)
                    .apply()"""
    new_demo_qs = "                val nowTime = DemoModeHelper.recordDemoStamp(this@QuickStampActivity, wantIn)"

    if old_demo_qs in text:
        text = text.replace(old_demo_qs, new_demo_qs, 1)

    if "MAX_DEMO_HISTORY_ROWS" in text and ".take(MAX_DEMO_HISTORY_ROWS)" not in text:
        text = text.replace("        private const val MAX_DEMO_HISTORY_ROWS = 20\n", "")
    if "FMT_FULL_DATE" in text and "format(FMT_FULL_DATE)" not in text:
        text = text.replace('        private val FMT_FULL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")\n', "")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: keskitetty demoleimaus (WebView-varapolku säilytetty)")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "import java.time.YearMonth")
    text = re.sub(r'(getBoolean\("sync_calendar_enabled",\s*)true(\))', r"\1false\2", text)

    old_ma_sync = """            val allShifts = NumeronParser.mergeConsecutiveLeaves(rawShifts)
            CalendarSyncHelper.saveCachedShifts(this@MainActivity, allShifts)

            val changes = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, allShifts)
            } else {"""

    new_ma_sync = """            val nowYm = YearMonth.now()
            val fetchedMonthSet = setOf(nowYm, nowYm.plusMonths(1))
            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(this@MainActivity, fetchedMonthSet, rawShifts)

            val changes = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, allShifts, syncedMonths = fetchedMonthSet)
            } else {"""

    if old_ma_sync in text:
        text = text.replace(old_ma_sync, new_ma_sync, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: sync_calendar_enabled=false oletus ja välimuistin sulautus")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "import java.time.YearMonth")
    text = re.sub(r'(getBoolean\("sync_calendar_enabled",\s*)true(\))', r"\1false\2", text)

    old_srr_unused = """    fun showForgottenStampGuardNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean
    ) {
        showForgottenStampGuardNotificationInternal(context, shiftTitle, timeStr, isEnding)
    }

"""
    if old_srr_unused in text:
        text = text.replace(old_srr_unused, "", 1)

    old_srr_sync = """            val detectedChanges = if (needShifts) {
                CalendarSyncHelper.saveCachedShifts(appContext, parsedShifts)
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(appContext, calId, parsedShifts)
                } else {"""

    new_srr_sync = """            val detectedChanges = if (needShifts) {
                val fetchedMonthSet = setOf(YearMonth.from(now), YearMonth.from(nextMonth))
                val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(appContext, fetchedMonthSet, parsedShifts)
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(appContext, calId, mergedShifts, syncedMonths = fetchedMonthSet)
                } else {"""

    if old_srr_sync in text:
        text = text.replace(old_srr_sync, new_srr_sync, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: sync_calendar_enabled=false oletus, välimuistin sulautus ja siivous")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = re.sub(r"\n    fun getBlockedReason\(context: Context\): String \{[\s\S]*?\n    \}\n", "\n", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: poistettu käyttämätön getBlockedReason")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = re.sub(r"\n    fun hasAnyBaselines\(context: Context\): Boolean \{[\s\S]*?\n    \}\n", "\n", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: poistettu käyttämätön hasAnyBaselines")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = re.sub(r"\n    fun cellBg\([\s\S]*?\n    \}\n", "\n", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: poistettu käyttämätön cellBg")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_stamping_web_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace(
        " * Jaettu JS- ja tilantarkistuslogiikka MainActivitylle ja QuickStampActivitylle.",
        " * JS- ja tilantarkistuslogiikka QuickStampActivityn WebView-varapolulle.",
    )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] StampingWebHelper.kt: päivitetty kommentti")
        return True
    print("  [OK - jo sovellettu] StampingWebHelper.kt")
    return False


def patch_proguard_rules(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if text.count("@android.webkit.JavascriptInterface") > 1:
        idx = text.rfind("-keepclassmembers class * {")
        if idx != -1:
            end_idx = text.find("}", idx)
            if end_idx != -1:
                text = text[:idx].rstrip() + "\n" + text[end_idx + 1 :].lstrip()
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] proguard-rules.pro: poistettu päällekkäinen JavascriptInterface-sääntö")
        return True
    print("  [OK - jo sovellettu] proguard-rules.pro")
    return False


def remove_junk_files() -> int:
    removed = 0
    for junk in ["12366.jpg", "icon_source.jpg"]:
        p = Path(junk)
        if p.exists() and p.is_file():
            p.unlink()
            print(f"  [POISTETTU] Turha tiedosto: {junk}")
            removed += 1
    return removed


def main() -> int:
    changed = 0
    tasks = [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("NumeronParser.kt", patch_numeron_parser),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("MainActivity.kt", patch_main_activity),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("StampingWebHelper.kt", patch_stamping_web_helper),
        ("proguard-rules.pro", patch_proguard_rules),
    ]

    for fname, fn in tasks:
        p = find_file(fname)
        if p is not None:
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [OHITETTU - ei löytynyt] {fname}")

    changed += remove_junk_files()

    print(f"\nValmis! Muokattuja/poistettuja kohteita: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
