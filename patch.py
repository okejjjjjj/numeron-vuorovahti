#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 1: Bugit, kilpatilanteet, elinkaarisuojat & UI-säikeen I/O (patch.py)
#
# 1. SessionCookieStore.kt:
#    - Korjaa 2-numeroisen Expires-vuoden tulkinnan RFC 6265 §5.1.1:n mukaiseksi
#      (70..99 -> 19xx, 00..69 -> 20xx), jotta esim. 01-Jan-70 vanhentaa evästeen eikä käänny 2070:ksi
#    - Nostaa inline Regex("\\bUTC$", ...) luokkatason vakioksi COOKIE_EXPIRES_UTC_REGEX
# 2. NativeStampFormSheet.kt:
#    - Tallentaa reloadReasonCodesForCurrentSelection()-korutiinin reasonCodesJob-kenttään,
#      peruu edellisen haun suunnan vaihtuessa ja dialogin sulkeutuessa, sekä varmistaa vastauksen
#      palatessa että selectedDir vastaa yhä pyydettyä suuntaa
# 3. NativeShiftsWeekListSheet.kt:
#    - Siirtää var activeJob: Job? = null ennen dialog.setOnDismissListener-lohkoa ja peruu
#      activeJobin sulkukäsittelijässä
#    - Esilataa ShiftRequestsHelper.loadDistinctUserRequests(context) IO-säikeessä loadWeek()-
#      korutiinissa ja välittää sen renderEntries()-metodille pois pääsäikeeltä
# 4. QuickStampActivity.kt:
#    - Peruu myös Live-pillerin päivityshälytyksen (cancelLivePillUpdateAlarm) processIntent()-metodissa
#    - Päivittää widgetin ja pika-asetusruudun myös StampSubmitResult.AlreadyInDirection-haarassa
# 5. QuickStampGreetingHelper.kt:
#    - Poistaa päättyvän arkipyhän virheellisesti laukaisevan todayHoliday-haaran
#      (joulu- ja juhannusaatto osuvat jo edeltävään tomorrowHoliday-tarkistukseen)
# 6. SettingsDialogHelper.kt:
#    - Siirtää onBulletinsChanged-callbackin NumeronCacheStore.loadCachedBulletins()-luvun
#      dialogScope.launch + Dispatchers.IO -säikeeseen pois pääsäikeeltä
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


# 1. SessionCookieStore.kt
def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """    private val COOKIE_EXPIRES_DASH_REGEX = Regex("(\\\\d{1,2})-([A-Za-z]{3})-(\\\\d{2,4})")

    private fun isCookieExpiredByExpires(rawExpiresValue: String, now: Instant): Boolean {
        val clean = rawExpiresValue.trim()
        if (clean.isEmpty()) return false
        val normalized = COOKIE_EXPIRES_DASH_REGEX.replace(clean) { m ->
            val yr = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
            "${m.groupValues[1]} ${m.groupValues[2]} $yr"
        }.replace(Regex("\\\\bUTC$", RegexOption.IGNORE_CASE), "GMT")"""

    new_block = """    private val COOKIE_EXPIRES_DASH_REGEX = Regex("(\\\\d{1,2})-([A-Za-z]{3})-(\\\\d{2,4})")
    private val COOKIE_EXPIRES_UTC_REGEX = Regex("\\\\bUTC$", RegexOption.IGNORE_CASE)

    private fun isCookieExpiredByExpires(rawExpiresValue: String, now: Instant): Boolean {
        val clean = rawExpiresValue.trim()
        if (clean.isEmpty()) return false
        val normalized = COOKIE_EXPIRES_DASH_REGEX.replace(clean) { m ->
            val rawYr = m.groupValues[3]
            val yr = if (rawYr.length == 2) {
                val n = rawYr.toIntOrNull()
                if (n != null && n >= 70) "19$rawYr" else "20$rawYr"
            } else {
                rawYr
            }
            "${m.groupValues[1]} ${m.groupValues[2]} $yr"
        }.replace(COOKIE_EXPIRES_UTC_REGEX, "GMT")"""

    if "COOKIE_EXPIRES_UTC_REGEX" not in text and old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: RFC 6265 -vuositulkinta & COOKIE_EXPIRES_UTC_REGEX")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


# 2. NativeStampFormSheet.kt
def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_jobs = """    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
    }"""

    new_jobs = """    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    var reasonCodesJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
        reasonCodesJob?.cancel()
        reasonCodesJob = null
    }"""

    if "var reasonCodesJob: Job? = null" not in text and old_jobs in text:
        text = text.replace(old_jobs, new_jobs, 1)

    old_reload = """        fun reloadReasonCodesForCurrentSelection() {
            scope.launch {
                val updatedCodes = NumeronApiClient.fetchForgottenStampReasonCodes(
                    context = context,
                    date = selectedDate,
                    time = selectedTime,
                    direction = selectedDir,
                    stampId = panelState.stampId
                )
                if (dialog.isShowing && !updatedCodes.isNullOrEmpty()) {
                    reasonList = updatedCodes
                    refreshRcButton()
                }
            }
        }"""

    new_reload = """        fun reloadReasonCodesForCurrentSelection() {
            val reqDir = selectedDir
            reasonCodesJob?.cancel()
            reasonCodesJob = scope.launch {
                val updatedCodes = NumeronApiClient.fetchForgottenStampReasonCodes(
                    context = context,
                    date = selectedDate,
                    time = selectedTime,
                    direction = reqDir,
                    stampId = panelState.stampId
                )
                if (dialog.isShowing && selectedDir == reqDir && !updatedCodes.isNullOrEmpty()) {
                    reasonList = updatedCodes
                    refreshRcButton()
                }
            }
        }"""

    if old_reload in text:
        text = text.replace(old_reload, new_reload, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: reasonCodesJob-peruminen & suunnan kilpatilannesuoja")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 3. NativeShiftsWeekListSheet.kt
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.withContext")

    old_dismiss = """    var returnedToParent = false
    dialog.setOnDismissListener {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    root.addView(
        createDialogCloseButton {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    var activeAnchor = initialDate
    var activeJob: Job? = null
    val weekFields = WeekFields.ISO

    fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {
        itemsHost.removeAllViews()
        var targetView: View? = null
        val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)"""

    new_dismiss = """    var activeAnchor = initialDate
    var activeJob: Job? = null
    var returnedToParent = false
    dialog.setOnDismissListener {
        activeJob?.cancel()
        activeJob = null
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    root.addView(
        createDialogCloseButton {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    val weekFields = WeekFields.ISO

    fun renderEntries(
        entries: List<DayListEntry>,
        focusDate: LocalDate?,
        cachedUserRequests: List<PersonRequestItem>
    ) {
        itemsHost.removeAllViews()
        var targetView: View? = null
        val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
        val combinedMap = buildCombinedDayMap()"""

    if old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    old_load = """        activeJob = scope.launch {
            val list = if (DemoModeHelper.isDemoEnabled(context)) {
                buildDemoWeekEntries(wkMon)
            } else {
                NumeronApiClient.fetchDayListEntries(context, targetAnchor)
            }
            if (dialog.isShowing && activeAnchor == targetAnchor) {
                renderEntries(list, scrollToDate)
            }
        }"""

    new_load = """        activeJob = scope.launch {
            val list = if (DemoModeHelper.isDemoEnabled(context)) {
                buildDemoWeekEntries(wkMon)
            } else {
                NumeronApiClient.fetchDayListEntries(context, targetAnchor)
            }
            val cachedUserRequests = withContext(Dispatchers.IO) {
                ShiftRequestsHelper.loadDistinctUserRequests(context)
            }
            if (dialog.isShowing && activeAnchor == targetAnchor) {
                renderEntries(list, scrollToDate, cachedUserRequests)
            }
        }"""

    if old_load in text:
        text = text.replace(old_load, new_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: activeJob-peruminen & toiveiden IO-esilataus")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 4. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cancel = """        if (notifId > 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }"""

    new_cancel = """        if (notifId > 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)
        }"""

    if "ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)" not in text and old_cancel in text:
        text = text.replace(old_cancel, new_cancel, 1)

    old_already = """                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    showFinalState("""

    new_already = """                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    showFinalState("""

    if old_already in text:
        text = text.replace(old_already, new_already, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: Live-hälytyksen peruminen & widget/tile-päivitys AlreadyInDirection-tilassa")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


# 5. QuickStampGreetingHelper.kt
def patch_quick_stamp_greeting_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_holiday = """                // 4. Arkipyhävapaa tänään (aatto) tai huomenna
                val showHolidays = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("show_finnish_holidays", true)
                val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, today) else null
                val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, tomorrow) else null
                if (tomorrowHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to tomorrowHoliday
                }
                if (todayHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to todayHoliday
                }"""

    new_holiday = """                // 4. Arkipyhävapaa huomenna (kattaa myös joulu- ja juhannusaaton)
                val showHolidays = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("show_finnish_holidays", true)
                val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, tomorrow) else null
                if (tomorrowHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to tomorrowHoliday
                }"""

    if old_holiday in text:
        text = text.replace(old_holiday, new_holiday, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampGreetingHelper.kt: poistettu päättyvän pyhäpäivän virheellinen tervehdys")
        return True
    print("  [OK - jo sovellettu] QuickStampGreetingHelper.kt")
    return False


# 6. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_bul_cb = """                onBulletinsChanged = {
                    onBulletinsChanged()
                    if (!isDialogDismissed) {
                        val freshCached = if (DemoModeHelper.isDemoEnabled(context)) {
                            DemoModeHelper.generateDemoBulletins(context)
                        } else {
                            NumeronCacheStore.loadCachedBulletins(context)
                        }
                        updateBulletinsButtonLabel(freshCached)
                    }
                }"""

    new_bul_cb = """                onBulletinsChanged = {
                    onBulletinsChanged()
                    if (!isDialogDismissed) {
                        dialogScope.launch {
                            val freshCached = withContext(Dispatchers.IO) {
                                if (DemoModeHelper.isDemoEnabled(context)) {
                                    DemoModeHelper.generateDemoBulletins(context)
                                } else {
                                    NumeronCacheStore.loadCachedBulletins(context)
                                }
                            }
                            if (!isDialogDismissed) {
                                updateBulletinsButtonLabel(freshCached)
                            }
                        }
                    }
                }"""

    if old_bul_cb in text:
        text = text.replace(old_bul_cb, new_bul_cb, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: tiedotteiden välimuistiluku siirretty IO-säikeeseen")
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

    for fname, fn in [
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("QuickStampGreetingHelper.kt", patch_quick_stamp_greeting_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
