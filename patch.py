#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti bugikorjauspatch (patch.py)
# - NativeShiftsView.kt:
#   * openTargetFromRequest kutsuu loadMonth() kuukauden vaihtuessa ja lataa puuttuvan
#     kuukausivälimuistin taustasäikeessä (ei tyhjää ruudukkoa eikä pääsäikeen levylukua)
# - NumeronApiClient.kt:
#   * fetchDayListEntries korvaa viikon välimuistimerkinnät tuoreella live-datalla
#     (poistetut vuorot ja poissaolot eivät enää palaa haamuina viikkoluetteloon)
# - NativeShiftsDialogs.kt & NativeShiftsWeekListSheet.kt:
#   * Muiden esittämien toiveiden napautus tarkistaa 3 viikon toiverajan ennen lomakkeen avausta
# - NativeStampView.kt:
#   * parseShiftBounds käsittelee keskiyön jälkeiset yövuoron sisäänleimaukset oikealle vuorokaudelle
# - DemoModeHelper.kt & SettingsDialogHelper.kt:
#   * clearDemoDataOnExit tukee onCleared-callbackia, jotta demosiivous ei kilpaile uuden synkan kanssa
#   * btnChanges ei enää ohita tarvittavaa kalenterisynkkaa Tallenna-valinnan yhteydessä
# - QuickStampActivity.kt:
#   * resetToLoadingUi nollaa currentGreetingExtendedRead-lipun ja piilottaa vanhan tervehdyksen
# - PeriodBalanceManager.kt:
#   * Lisää preload()-esilatauksen ja siirtää updateCachedOutcomeIfChanged-kirjoituksen taustasäikeeseen
# - MainActivity.kt:
#   * Esilataa PeriodBalanceManagerin onCreate-IO-lohkossa ja siirtää REQ_PERMS_ON_SAVE-hälytysajastuksen
#     taustasäikeeseen
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_open_target = """        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            renderCalendarGridIfChanged(forceRender = true)
        }
        val dayData = combinedMap[reqStart]
            ?: (getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
                ?: NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.days?.get(reqStart))
        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        showDayDetailsDialog(
            date = reqStart,
            dayData = dayData,
            holidayName = holidayName,
            shortRestMins = null,
            dayBalance = null,
            onDismissReturn = onReturnToParent
        )"""

    new_open_target = """        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        val inMemoryDay = combinedMap[reqStart] ?: getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
        if (inMemoryDay != null) {
            showDayDetailsDialog(
                date = reqStart,
                dayData = inMemoryDay,
                holidayName = holidayName,
                shortRestMins = null,
                dayBalance = null,
                onDismissReturn = onReturnToParent
            )
            return
        }
        scope.launch {
            val loadedDay = withContext(Dispatchers.IO) {
                NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.also { loaded ->
                    val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                    storeMemoryMonth(targetYm, loaded, savedAt)
                }?.days?.get(reqStart)
            }
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@launch
            }
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay,
                holidayName = holidayName,
                shortRestMins = null,
                dayBalance = null,
                onDismissReturn = onReturnToParent
            )
        }"""

    if "val inMemoryDay = combinedMap[reqStart]" not in text and old_open_target in text:
        text = text.replace(old_open_target, new_open_target, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: openTargetFromRequest lataa kohdekuukauden oikein ja lukee välimuistin taustalla")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 2. NumeronApiClient.kt
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_merge = """                for (entry in liveEntries) {
                    val prev = byDate[entry.date]
                    byDate[entry.date] = DayListEntry(
                        date = entry.date,
                        weekLabel = entry.weekLabel,
                        shifts = entry.shifts.ifEmpty { prev?.shifts.orEmpty() },
                        absences = entry.absences.ifEmpty { prev?.absences.orEmpty() },
                        comments = entry.comments,
                        otherDepartmentTitle = entry.otherDepartmentTitle,
                        otherRequests = entry.otherRequests
                    )
                }"""

    new_merge = """                if (liveEntries.isNotEmpty()) {
                    byDate.clear()
                    for (entry in liveEntries) {
                        byDate[entry.date] = entry
                    }
                }"""

    if old_merge in text:
        text = text.replace(old_merge, new_merge, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: viikkoluettelon live-data korvaa poistetut vuorot välimuistista")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 3. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_click = """                                setOnClickListener {
                                    UiStyleHelper.performTickHaptic(it)
                                    dialog.dismiss()
                                    onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)
                                }"""

    new_click = """                                setOnClickListener {
                                    val blockReason = getNewRequestBlockReason(date, en)
                                    if (blockReason != null) {
                                        Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
                                        return@setOnClickListener
                                    }
                                    UiStyleHelper.performTickHaptic(it)
                                    dialog.dismiss()
                                    onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)
                                }"""

    if "val blockReason = getNewRequestBlockReason(date, en)" not in text and old_click in text:
        text = text.replace(old_click, new_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: 3 viikon toiveraja muiden toiveiden klikkaukseen")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 4. NativeShiftsWeekListSheet.kt
def patch_native_shifts_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_click = """                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            dialog.dismiss()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                        }"""

    new_click = """                        setOnClickListener {
                            val blockReason = getNewRequestBlockReason(entry.date, en)
                            if (blockReason != null) {
                                Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            UiStyleHelper.performTickHaptic(it)
                            dialog.dismiss()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                        }"""

    if "val blockReason = getNewRequestBlockReason(entry.date, en)" not in text and old_click in text:
        text = ensure_import_exact(text, "import android.widget.Toast")
        text = text.replace(old_click, new_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: 3 viikon toiveraja muiden toiveiden klikkaukseen")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 5. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_bounds = """        val baseDate = referenceInDt?.toLocalDate() ?: LocalDate.now()
        var startDt = LocalDateTime.of(baseDate, sTime)
        var endDt = LocalDateTime.of(if (eTime.isBefore(sTime)) baseDate.plusDays(1) else baseDate, eTime)
        val now = LocalDateTime.now()
        if (referenceInDt == null && eTime.isBefore(sTime) && now.toLocalTime().isBefore(eTime.plusHours(2))) {
            startDt = startDt.minusDays(1)
            endDt = endDt.minusDays(1)
        }"""

    new_bounds = """        val baseDate = referenceInDt?.toLocalDate() ?: LocalDate.now()
        var startDt = LocalDateTime.of(baseDate, sTime)
        var endDt = LocalDateTime.of(if (eTime.isBefore(sTime)) baseDate.plusDays(1) else baseDate, eTime)
        if (eTime.isBefore(sTime)) {
            val refTime = referenceInDt?.toLocalTime() ?: LocalTime.now()
            val refMin = refTime.hour * 60 + refTime.minute
            val startMin = sTime.hour * 60 + sTime.minute
            val endPlus2Min = eTime.hour * 60 + eTime.minute + 120
            if (refMin < endPlus2Min && refMin < startMin - 60) {
                startDt = startDt.minusDays(1)
                endDt = endDt.minusDays(1)
            }
        }"""

    if "val refTime = referenceInDt?.toLocalTime()" not in text and old_bounds in text:
        text = text.replace(old_bounds, new_bounds, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: yövuoron etenemispalkki korjattu keskiyön jälkeiselle sisäänleimaukselle")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 6. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = "    fun clearDemoDataOnExit(context: Context) {"
    new_sig = "    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {"
    if "onCleared: (() -> Unit)? = null" not in text and old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    old_end = """            try {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
            } catch (_: Exception) {
            }
        }
    }"""

    new_end = """            try {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
            } catch (_: Exception) {
            }
            onCleared?.invoke()
        }
    }"""

    if "onCleared?.invoke()" not in text and old_end in text:
        text = text.replace(old_end, new_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: lisätty onCleared-callback clearDemoDataOnExit-metodiin")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 7. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_close_head = """        var unsavedConfirmShowing = false
        var pendingAfterSaveAction: (() -> Unit)? = null
        fun handleRequestClose(afterClose: (() -> Unit)? = null) {"""

    new_close_head = """        var unsavedConfirmShowing = false
        var pendingAfterSaveAction: (() -> Unit)? = null
        var pendingAfterSaveIsManualSync = false
        fun handleRequestClose(
            suppressAutoSyncOnSave: Boolean = false,
            afterClose: (() -> Unit)? = null
        ) {"""

    if "var pendingAfterSaveIsManualSync = false" not in text and old_close_head in text:
        text = text.replace(old_close_head, new_close_head, 1)

    old_save_click = """                setOnClickListener {
                    pendingAfterSaveAction = afterClose
                    sheet.dismiss()
                    btnSave.performClick()
                }"""
    new_save_click = """                setOnClickListener {
                    pendingAfterSaveAction = afterClose
                    pendingAfterSaveIsManualSync = suppressAutoSyncOnSave
                    sheet.dismiss()
                    btnSave.performClick()
                }"""
    if "pendingAfterSaveIsManualSync = suppressAutoSyncOnSave" not in text and old_save_click in text:
        text = text.replace(old_save_click, new_save_click, 1)

    old_btn_sync = """        btnSync.setOnClickListener {
            handleRequestClose { onManualSync() }
        }"""
    new_btn_sync = """        btnSync.setOnClickListener {
            handleRequestClose(suppressAutoSyncOnSave = true) { onManualSync() }
        }"""
    if old_btn_sync in text:
        text = text.replace(old_btn_sync, new_btn_sync, 1)

    old_demo_exit = """            if (isDemoActive && !isDemo) {
                DemoModeHelper.clearDemoDataOnExit(context)
            }"""
    new_demo_exit = """            val exitingDemo = isDemoActive && !isDemo"""
    if "val exitingDemo = isDemoActive && !isDemo" not in text and old_demo_exit in text:
        text = text.replace(old_demo_exit, new_demo_exit, 1)

    old_finish = """            fun finishSave(forceSync: Boolean = false) {
                val followUp = pendingAfterSaveAction
                pendingAfterSaveAction = null
                dialog.dismiss()
                onSaved()
                if (followUp != null) {
                    followUp.invoke()
                } else if ((shouldTriggerSync || forceSync) && !isDemo && savedUser.isNotEmpty() && savedPass.isNotEmpty() && normalizedUrl.isNotEmpty()) {
                    ShiftReminderReceiver.triggerImmediateSync(context)
                }
            }"""

    new_finish = """            fun finishSave(forceSync: Boolean = false) {
                val followUp = pendingAfterSaveAction
                val suppressAutoSync = pendingAfterSaveIsManualSync
                pendingAfterSaveAction = null
                pendingAfterSaveIsManualSync = false
                dialog.dismiss()
                val appCtx = context.applicationContext
                val canAutoSync = !suppressAutoSync &&
                    (shouldTriggerSync || forceSync) &&
                    !isDemo &&
                    savedUser.isNotEmpty() &&
                    savedPass.isNotEmpty() &&
                    normalizedUrl.isNotEmpty()
                if (exitingDemo) {
                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        if (canAutoSync) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                    onSaved()
                    followUp?.invoke()
                } else {
                    onSaved()
                    followUp?.invoke()
                    if (canAutoSync) {
                        ShiftReminderReceiver.triggerImmediateSync(appCtx)
                    }
                }
            }"""

    if "val suppressAutoSync = pendingAfterSaveIsManualSync" not in text and old_finish in text:
        text = text.replace(old_finish, new_finish, 1)

    old_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            pendingAfterSaveAction = null"""
    new_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            pendingAfterSaveAction = null
            pendingAfterSaveIsManualSync = false"""
    if "pendingAfterSaveAction = null\n            pendingAfterSaveIsManualSync = false" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: synkkapolku btnChanges-tilanteessa ja turvallinen demosta poistuminen")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 8. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_reset = """    private fun resetToLoadingUi() {
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(accentColor)
        indicatorView.startLoading(accentColor)
        greetingText.animate().cancel()
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.VISIBLE
    }"""

    new_reset = """    private fun resetToLoadingUi() {
        currentGreetingExtendedRead = false
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(accentColor)
        indicatorView.startLoading(accentColor)
        greetingText.animate().cancel()
        greetingText.text = ""
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.GONE
    }"""

    if 'greetingText.text = ""' not in text and old_reset in text:
        text = text.replace(old_reset, new_reset, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: resetToLoadingUi nollaa tervehdyksen tilan ja välähdyksen")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


# 9. PeriodBalanceManager.kt
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.os.Looper")

    old_maint = """    fun runMaintenance(context: Context) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (applyRetentionPoliciesLocked()) {
                version++
                persistLocked(context)
            }
        }
    }"""

    new_maint = """    fun preload(context: Context) {
        if (!isEnabled(context) || DemoModeHelper.isDemoEnabled(context)) return
        synchronized(lock) {
            ensureLoadedLocked(context)
        }
    }

    fun runMaintenance(context: Context) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (applyRetentionPoliciesLocked()) {
                version++
                persistLocked(context)
            }
        }
    }"""

    if "fun preload(context: Context)" not in text and old_maint in text:
        text = text.replace(old_maint, new_maint, 1)

    old_update = """                if (shouldFreezeNow) version++
                persistLocked(context)
            }
        }
    }"""

    new_update = """                if (shouldFreezeNow) version++
                val appCtx = context.applicationContext
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    AppCoroutines.launchIo {
                        synchronized(lock) {
                            persistLocked(appCtx)
                        }
                    }
                } else {
                    persistLocked(appCtx)
                }
            }
        }
    }"""

    if "Looper.myLooper() == Looper.getMainLooper()" not in text and old_update in text:
        text = text.replace(old_update, new_update, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: preload() ja taustasäikeen persistLocked pääsäikeestä")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 10. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_init_io = """        scope.launch(Dispatchers.IO) {
            SecureCredentialManager.getUsername(this@MainActivity)
            delay(1500L)"""
    new_init_io = """        scope.launch(Dispatchers.IO) {
            SecureCredentialManager.getUsername(this@MainActivity)
            PeriodBalanceManager.preload(this@MainActivity)
            delay(1500L)"""
    if "PeriodBalanceManager.preload(this@MainActivity)" not in text and old_init_io in text:
        text = text.replace(old_init_io, new_init_io, 1)

    old_perm = """            REQ_PERMS_ON_SAVE -> {
                if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                    CalendarSyncHelper.scheduleShiftReminders(this)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
                    val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val syncEnabled = prefs.getBoolean("sync_calendar_enabled", false)
                    val calGranted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.READ_CALENDAR
                    ) == PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.WRITE_CALENDAR
                        ) == PackageManager.PERMISSION_GRANTED
                    val neverSyncedCal = prefs.getLong("last_calendar_sync_ms", 0L) <= 0L
                    if (calGranted &&
                        syncEnabled &&
                        !DemoModeHelper.isDemoEnabled(this) &&
                        (neverSyncedCal || !CalendarSyncHelper.hasCachedShifts(this)) &&
                        getBaseUrl().isNotEmpty()
                    ) {
                        ShiftReminderReceiver.triggerImmediateSync(this)
                    }
                }
            }"""

    new_perm = """            REQ_PERMS_ON_SAVE -> {
                if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                    val appCtx = applicationContext
                    val calGranted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.READ_CALENDAR
                    ) == PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.WRITE_CALENDAR
                        ) == PackageManager.PERMISSION_GRANTED
                    scope.launch(Dispatchers.IO) {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx)
                        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        val syncEnabled = prefs.getBoolean("sync_calendar_enabled", false)
                        val neverSyncedCal = prefs.getLong("last_calendar_sync_ms", 0L) <= 0L
                        if (calGranted &&
                            syncEnabled &&
                            !DemoModeHelper.isDemoEnabled(appCtx) &&
                            (neverSyncedCal || !CalendarSyncHelper.hasCachedShifts(appCtx)) &&
                            UrlNormalizer.getSavedBaseUrl(appCtx).isNotEmpty()
                        ) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                }
            }"""

    if old_perm in text:
        text = text.replace(old_perm, new_perm, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: PeriodBalanceManager.preload ja REQ_PERMS_ON_SAVE taustasäikeeseen")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("NativeShiftsWeekListSheet.kt", patch_native_shifts_week_list),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("MainActivity.kt", patch_main_activity),
    ]

    for fname, fn in tasks:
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
