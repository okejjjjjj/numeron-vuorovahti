#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 1: Bugikorjaukset, siivoukset, varmuusparannukset & strings.xml-perusta (patch.py)
#
# 1. Bugikorjaukset:
#    - ShiftReminderReceiver.kt: estää unohtuneen edellisen ulosleimauksen perumasta uuden vuoron
#      sisäänleimausmuistutusta (tarkistaa viimeisimmän IN-leimauksen aikaleiman vuoron ikkunassa)
#    - NativeShiftsView.kt: openDayFromRequest() laskee nyt myös dayBalance- ja shortRestMins-tiedot
#    - CalendarSyncHelper.kt:
#      * Kahden vuoron päivällä tulevaa vuoroa ei enää täsmäytetä jo alkaneeseen (käynnissä olevaan) tapahtumaan
#      * Tallentaa startLocal/endLocal (LocalDateTime) vv_cached_work_shifts.json-välimuistiin aikavyöhykemuutosten varalle
#    - SettingsDialogHelper.kt: siirtää SecureCredentialManager-luku/tallennuksen pois pääsäikeestä IO-säikeeseen
#
# 2. Siivoukset:
#    - Poistaa käyttämättömät drawable-resurssit nav_btn_close.xml & nav_btn_close_light.xml
#    - Poistaa käyttämättömät styleSpinner() & createDarkAdapter() (SettingsDialogComponents.kt)
#    - Poistaa käyttämättömän resolveAnchorMonday() (PeriodBalanceManager.kt)
#    - Poistaa käyttämättömän import java.util.Locale (NumeronApiClient.kt)
#
# 3. Varmuusparannukset:
#    - MainActivity.kt: kutsuu recreate() kun vaalea/tumma tila vaihtuu (säilyttää aktiivisen välilehden)
#    - ShiftReminderScheduler.kt: rajaa setExactAlarmSafe-funktion reqCode-maskin (and 0x1FFFF)
#
# 4. Monikielisyysresurssit (values/strings.xml + values-fi/strings.xml):
#    - Siirtää AndroidManifest.xml-, activity_main.xml-, widget_shift_info.xml- ja notification_stamp_*.xml-tekstit
#      @string/...-resursseihin
#    - Lisää DemoModeHelper.str(context, resId, vararg args) -apurin (tukee myös demotilan kielenvaihtoa)
#    - Siirtää MainActivity.kt-, QuickStampTileService.kt- ja SupportBillingHelper.kt-tekstit resursseihin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

STRINGS_EN_XML = '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="app_name">Numeron Vuorovahti</string>\n    <string name="qs_tile_label">Quick stamp</string>\n    <string name="qs_tile_clock_in">Clock in</string>\n    <string name="qs_tile_clock_out">Clock out</string>\n    <string name="qs_tile_status_in">Clocked in</string>\n    <string name="qs_tile_status_out">Clocked out</string>\n    <string name="widget_label">Vuorovahti</string>\n    <string name="widget_no_shifts">No upcoming shifts</string>\n    <string name="widget_open_to_sync">Open app to sync</string>\n    <string name="widget_stamp_in_short">IN</string>\n    <string name="notif_default_title">Shift starts at 07:00</string>\n    <string name="notif_default_subtitle">Morning shift</string>\n    <string name="notif_stamp_in_full">CLOCK IN</string>\n    <string name="demo_banner_text">DEMO MODE ACTIVE – Try stamping, shifts &amp; notifications</string>\n    <string name="nav_stamp">Stamp</string>\n    <string name="nav_requests">Requests</string>\n    <string name="nav_shifts">Shifts</string>\n    <string name="nav_settings">Settings</string>\n    <string name="billing_unavailable">Google Play Billing is not available in this installation.</string>\n    <string name="billing_no_products">Support options are not available on Google Play yet.</string>\n    <string name="billing_dialog_error">Could not open payment dialog.</string>\n    <string name="billing_connecting">Connecting to Google Play, please try again in a moment.</string>\n    <string name="billing_already_owned">Finalizing a previous tip – you can support again in a moment.</string>\n    <string name="billing_interrupted">Payment interrupted (code %1$d).</string>\n    <string name="billing_thanks">Thank you so much for your support! ☕</string>\n    <string name="billing_delayed">Support recorded, but acknowledgement was delayed (code %1$d).</string>\n    <string name="billing_pending">Payment is waiting for Google Play confirmation…</string>\n</resources>\n'

STRINGS_FI_XML = '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="app_name">Numeron Vuorovahti</string>\n    <string name="qs_tile_label">Pikaleimaus</string>\n    <string name="qs_tile_clock_in">Leimaa sisään</string>\n    <string name="qs_tile_clock_out">Leimaa ulos</string>\n    <string name="qs_tile_status_in">Töissä</string>\n    <string name="qs_tile_status_out">Ulkona</string>\n    <string name="widget_label">Vuorovahti</string>\n    <string name="widget_no_shifts">Ei tulevia vuoroja</string>\n    <string name="widget_open_to_sync">Avaa sovellus synkronoidaksesi</string>\n    <string name="widget_stamp_in_short">SISÄÄN</string>\n    <string name="notif_default_title">Vuoro alkaa klo 07:00</string>\n    <string name="notif_default_subtitle">Aamuvuoro</string>\n    <string name="notif_stamp_in_full">LEIMAA SISÄÄN</string>\n    <string name="demo_banner_text">DEMOTILA AKTIIVINEN – Kokeile leimausta, vuoroja ja ilmoituksia</string>\n    <string name="nav_stamp">Leimaus</string>\n    <string name="nav_requests">Toiveet</string>\n    <string name="nav_shifts">Vuorot</string>\n    <string name="nav_settings">Asetukset</string>\n    <string name="billing_unavailable">Google Play -laskutus ei ole käytettävissä tässä asennuksessa.</string>\n    <string name="billing_no_products">Tukivaihtoehtoja ei löytynyt vielä Google Playsta.</string>\n    <string name="billing_dialog_error">Maksuikkunaa ei voitu avata.</string>\n    <string name="billing_connecting">Yhdistetään Google Playhin, yritä hetken kuluttua uudelleen.</string>\n    <string name="billing_already_owned">Keskeneräinen tuki vahvistetaan – voit tukea uudelleen hetken kuluttua.</string>\n    <string name="billing_interrupted">Maksutapahtuma keskeytyi (koodi %1$d).</string>\n    <string name="billing_thanks">Lämmin kiitos tuestasi! ☕</string>\n    <string name="billing_delayed">Tuki rekisteröitiin, mutta kuittaus viivästyi (koodi %1$d).</string>\n    <string name="billing_pending">Maksu odottaa Google Playn vahvistusta…</string>\n</resources>\n'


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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, existing_nl = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
        nl = existing_nl
    path.parent.mkdir(parents=True, exist_ok=True)
    write_text_keep_nl(path, content, nl)
    return True


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. ShiftReminderReceiver.kt (unohtuneen edellisen ulosleimauksen suojaus)
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_branch = """                            } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                                recordLocalStampCompleted(appCtx, stampedIn = true, reschedule = false)
                                shouldNotify = false
                            }"""

    new_branch = """                            } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                                val latestRow = freshState.latestStamps.firstOrNull()
                                val latestMs = latestRow?.takeIf { it.isIn }?.let { parseStampRowEpochMs(it) }
                                val inWindowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else System.currentTimeMillis() - 3L * 60L * 60_000L
                                val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                                if (latestMs != null && latestMs in inWindowStart..inWindowEnd) {
                                    recordLocalStampCompleted(appCtx, stampedIn = true, stampTimeMs = latestMs, reschedule = false)
                                    shouldNotify = false
                                }
                            }"""

    if "val latestMs = latestRow?.takeIf" not in text and old_branch in text:
        text = text.replace(old_branch, new_branch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: unohtuneen edellisen ulosleimauksen suojaus")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. NativeShiftsView.kt (openDayFromRequest laskee myös dayBalance & shortRestMins)
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_open_req = """        val inMemoryDay = combinedMap[reqStart] ?: getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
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

    new_open_req = """        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
        fun resolveDetailsMeta(dayMap: Map<LocalDate, CalendarDisplayDay>): Pair<Long?, DayBalanceInfo?> {
            val restMins = if (showShortRest) computeShortRestMinutes(reqStart, dayMap) else null
            val balInfo = if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
                val period = resolvePeriodRange(reqStart, resolvePeriodAnchorMonday())
                val availMonths = dayMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
                PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = period.start,
                    periodEnd = period.end,
                    combinedDayMap = dayMap,
                    availableMonths = availMonths
                )?.dayDetails?.get(reqStart)
            } else {
                null
            }
            return restMins to balInfo
        }
        val inMemoryDay = combinedMap[reqStart] ?: getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
        if (inMemoryDay != null) {
            val (restMins, balInfo) = resolveDetailsMeta(combinedMap)
            showDayDetailsDialog(
                date = reqStart,
                dayData = inMemoryDay,
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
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
            val freshCombined = buildCombinedDayMap()
            val (restMins, balInfo) = resolveDetailsMeta(freshCombined)
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay ?: freshCombined[reqStart],
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
        }"""

    if "fun resolveDetailsMeta(" not in text and old_open_req in text:
        text = text.replace(old_open_req, new_open_req, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: openDayFromRequest() välittää dayBalance & shortRestMins")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 3. CalendarSyncHelper.kt (käynnissä olevan vuoron suojaus + LocalDateTime-välimuisti)
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_match = """            val sameDayOwned = unmatchedOwned
                .filter { ex ->
                    ex.isAllDay == shift.isAllDayLeave &&
                        isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                        (!shift.isAllDayLeave || ex.title.equals(desiredTitle, ignoreCase = true) || ex.startMs == newStartMs)
                }
                .minByOrNull { abs(it.startMs - newStartMs) }
                ?: unmatchedOwned.firstOrNull { ex ->
                    shift.isAllDayLeave &&
                        ex.isAllDay &&
                        ex.title.equals(desiredTitle, ignoreCase = true) &&
                        ex.startMs < newStartMs &&
                        ex.endMs > newStartMs
                }
                ?: unmatchedOwned
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }

            val sameDayExternal = if (sameDayOwned == null) {
                unmatchedExternal
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                            looksLikeShiftOrLeave(ex.title, desiredTitle, userTag)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }
            } else {
                null
            }"""

    new_match = """            val sameDayOwned = unmatchedOwned
                .filter { ex ->
                    ex.isAllDay == shift.isAllDayLeave &&
                        (shift.isAllDayLeave || ex.startMs > nowMs) &&
                        isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                        (!shift.isAllDayLeave || ex.title.equals(desiredTitle, ignoreCase = true) || ex.startMs == newStartMs)
                }
                .minByOrNull { abs(it.startMs - newStartMs) }
                ?: unmatchedOwned.firstOrNull { ex ->
                    shift.isAllDayLeave &&
                        ex.isAllDay &&
                        ex.title.equals(desiredTitle, ignoreCase = true) &&
                        ex.startMs < newStartMs &&
                        ex.endMs > newStartMs
                }
                ?: unmatchedOwned
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            (shift.isAllDayLeave || ex.startMs > nowMs) &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }

            val sameDayExternal = if (sameDayOwned == null) {
                unmatchedExternal
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            (shift.isAllDayLeave || ex.startMs > nowMs) &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                            looksLikeShiftOrLeave(ex.title, desiredTitle, userTag)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }
            } else {
                null
            }"""

    if "(shift.isAllDayLeave || ex.startMs > nowMs)" not in text and old_match in text:
        text = text.replace(old_match, new_match, 1)

    old_save = """                } else {
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }"""
    new_save = """                } else {
                    put("startLocal", shift.start.toString())
                    put("endLocal", shift.end.toString())
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }"""
    if 'put("startLocal", shift.start.toString())' not in text and old_save in text:
        text = text.replace(old_save, new_save, 1)

    old_load = """                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startDt = if (isAllDay && startDateStr.isNotEmpty()) {
                    LocalDate.parse(startDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = if (isAllDay && endDateStr.isNotEmpty()) {
                    LocalDate.parse(endDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }"""
    new_load = """                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startLocalStr = obj.optString("startLocal", "")
                val endLocalStr = obj.optString("endLocal", "")
                val startDt = when {
                    isAllDay && startDateStr.isNotEmpty() -> LocalDate.parse(startDateStr).atStartOfDay()
                    !isAllDay && startLocalStr.isNotEmpty() -> LocalDateTime.parse(startLocalStr)
                    else -> Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = when {
                    isAllDay && endDateStr.isNotEmpty() -> LocalDate.parse(endDateStr).atStartOfDay()
                    !isAllDay && endLocalStr.isNotEmpty() -> LocalDateTime.parse(endLocalStr)
                    else -> Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }"""
    if 'val startLocalStr = obj.optString("startLocal", "")' not in text and old_load in text:
        text = text.replace(old_load, new_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: käynnissä olevan vuoron suojaus + LocalDateTime-välimuisti")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 4. SettingsDialogHelper.kt (SecureCredentialManager pois pääsäikeestä IO-säikeeseen)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_save_start = """            // Suojaa tilanne, jossa käyttäjä painaa Tallenna ennen asyncInitJob:n valmistumista
            val effectiveInitialUser = if (asyncInitCompleted) initialUser else SecureCredentialManager.getUsername(context).orEmpty()
            val effectiveExistingPass = if (asyncInitCompleted) existingPassword else SecureCredentialManager.getPassword(context).orEmpty()

            val savedUser = if (!asyncInitCompleted && typedUser.isEmpty()) effectiveInitialUser else typedUser
            val savedPass = when {
                savedUser.isEmpty() -> ""
                typedPass.isNotEmpty() -> typedPass
                else -> effectiveExistingPass
            }
            val newSyncCalendar = switchSyncCalendar.isChecked
            val newShiftReminders = switchShiftReminders.isChecked
            val newTrackRequests = switchTrackRequests.isChecked
            val newShowShiftPeriods = switchShowShiftPeriods.isChecked
            val newPeriodBalance = switchPeriodBalance.isChecked
            val newShowHolidays = switchShowHolidays.isChecked
            val newShortRest = switchShortRest.isChecked
            val newTintedShifts = switchTintedShifts.isChecked
            val newAmoledTheme = (selectedThemeMode == UiStyleHelper.THEME_AMOLED)
            val newGuardEnabled = switchForgottenGuard.isChecked
            val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
            val isDemo = savedUser.isEmpty() || savedPass.isEmpty() || rawOrg.isEmpty() ||
                UrlNormalizer.isDemoInput(rawOrg) ||
                DemoModeHelper.isDemoCredentials(rawOrg, savedUser, savedPass)

            val authChanged = (rawOrg != savedOrgPref) ||
                (normalizedUrl != savedServerUrlPref) ||
                (savedUser != effectiveInitialUser) ||
                (savedPass != effectiveExistingPass) ||
                (isDemo != isDemoActive) ||
                wasBlockedOnOpen

            val exitingDemo = isDemoActive && !isDemo
            if (authChanged) {
                SecureCredentialManager.saveCredentials(context, savedUser, savedPass)
                BackgroundAuthHelper.clearSessionCache(context)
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
                .putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)
                .putString("home_unit_name", editHomeUnit.text.toString().trim())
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
                .also { if (switchLivePill != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked) }
                .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                .apply()

            val turnedOnSync = !initialSyncCalendar && newSyncCalendar
            val missingCacheForReminders = newShiftReminders && !CalendarSyncHelper.hasCachedShifts(context)
            val shouldTriggerSync = turnedOnSync || (!initialShiftReminders && missingCacheForReminders)"""

    new_save_start = """            val newSyncCalendar = switchSyncCalendar.isChecked
            val newShiftReminders = switchShiftReminders.isChecked
            val newTrackRequests = switchTrackRequests.isChecked
            val newShowShiftPeriods = switchShowShiftPeriods.isChecked
            val newPeriodBalance = switchPeriodBalance.isChecked
            val newShowHolidays = switchShowHolidays.isChecked
            val newShortRest = switchShortRest.isChecked
            val newHighlightOther = switchHighlightOther.isChecked
            val newHomeUnit = editHomeUnit.text.toString().trim()
            val newTintedShifts = switchTintedShifts.isChecked
            val newAmoledTheme = (selectedThemeMode == UiStyleHelper.THEME_AMOLED)
            val newGuardEnabled = switchForgottenGuard.isChecked
            val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
            val newLivePillChecked = switchLivePill?.isChecked
            val appCtxForSave = context.applicationContext

            AppCoroutines.launchIo {
                // Suojaa tilanne, jossa käyttäjä painaa Tallenna ennen asyncInitJob:n valmistumista (IO-säikeessä)
                val effectiveInitialUser = if (asyncInitCompleted) initialUser else SecureCredentialManager.getUsername(appCtxForSave).orEmpty()
                val effectiveExistingPass = if (asyncInitCompleted) existingPassword else SecureCredentialManager.getPassword(appCtxForSave).orEmpty()

                val savedUser = if (!asyncInitCompleted && typedUser.isEmpty()) effectiveInitialUser else typedUser
                val savedPass = when {
                    savedUser.isEmpty() -> ""
                    typedPass.isNotEmpty() -> typedPass
                    else -> effectiveExistingPass
                }
                val isDemo = savedUser.isEmpty() || savedPass.isEmpty() || rawOrg.isEmpty() ||
                    UrlNormalizer.isDemoInput(rawOrg) ||
                    DemoModeHelper.isDemoCredentials(rawOrg, savedUser, savedPass)

                val authChanged = (rawOrg != savedOrgPref) ||
                    (normalizedUrl != savedServerUrlPref) ||
                    (savedUser != effectiveInitialUser) ||
                    (savedPass != effectiveExistingPass) ||
                    (isDemo != isDemoActive) ||
                    wasBlockedOnOpen

                val exitingDemo = isDemoActive && !isDemo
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
                val shouldTriggerSync = turnedOnSync || (!initialShiftReminders && missingCacheForReminders)

                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (isDialogDismissed || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                        return@withContext
                    }"""

    old_save_tail = """                checkSyncDisableAndFinish()
        }

        fun refreshSystemPermissionStates() {"""

    new_save_tail = """                    checkSyncDisableAndFinish()
                }
            }
        }

        fun refreshSystemPermissionStates() {"""

    if "val appCtxForSave = context.applicationContext" not in text and old_save_start in text and old_save_tail in text:
        text = text.replace(old_save_start, new_save_start, 1)
        text = text.replace(old_save_tail, new_save_tail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: tunnusluku/tallennus IO-säikeeseen")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 5. SettingsDialogComponents.kt (poista käyttämättömät styleSpinner & createDarkAdapter)
def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        """    fun styleSpinner(spinner: Spinner) {
        spinner.background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
        spinner.setPadding(dp(8), dp(6), dp(8), dp(6))
    }

""",
        "",
    )
    text = text.replace(
        """    fun createDarkAdapter(items: List<Any>): ArrayAdapter<Any> {
        return object : ArrayAdapter<Any>(context, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                tv.setTextColor(primaryTextColor)
                tv.textSize = 14f
                return tv
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getDropDownView(position, convertView, parent) as TextView
                tv.setBackgroundColor(cardColor)
                tv.setTextColor(primaryTextColor)
                tv.setPadding(dp(14), dp(12), dp(14), dp(12))
                tv.textSize = 14f
                return tv
            }
        }
    }

""",
        "",
    )
    text = remove_unused_imports(
        text,
        [
            "import android.widget.ArrayAdapter",
            "import android.widget.Spinner",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt: poistettu käyttämättömät styleSpinner & createDarkAdapter")
        return True
    print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
    return False


# 6. PeriodBalanceManager.kt (poista käyttämätön resolveAnchorMonday)
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        """    fun resolveAnchorMonday(context: Context): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

""",
        "",
    )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: poistettu käyttämätön resolveAnchorMonday()")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 7. NumeronApiClient.kt (poista käyttämätön Locale-import)
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = remove_unused_imports(text, ["import java.util.Locale"])
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: poistettu käyttämätön Locale-import")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 8. ShiftReminderScheduler.kt (selkeä reqCode-maski)
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_req = "val reqCode = ((triggerMs / 60_000L).toInt() * 2) + (if (isEnding) 1 else 0)"
    new_req = "val reqCode = (((triggerMs / 60_000L).toInt() and 0x1FFFF) * 2) + (if (isEnding) 1 else 0)"
    if old_req in text:
        text = text.replace(old_req, new_req, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: rajattu setExactAlarmSafe reqCode-bittimaski (0x1FFFF)")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 9. DemoModeHelper.kt (str()-resurssiapuri dynaamiselle EN/FI-kielituelle)
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.content.res.Configuration")
    text = ensure_import_exact(text, "import androidx.annotation.StringRes")

    old_set_lang = """    fun setDemoLanguage(context: Context, lang: String) {
        val normalized = if (lang.equals("en", ignoreCase = true)) "en" else "fi"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("demo_language", normalized)
            .apply()
    }"""

    new_set_lang = """    fun setDemoLanguage(context: Context, lang: String) {
        val normalized = if (lang.equals("en", ignoreCase = true)) "en" else "fi"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("demo_language", normalized)
            .apply()
    }

    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val targetLocale = if (isEnglish(context)) Locale.ENGLISH else Locale("fi")
        val cfg = Configuration(context.resources.configuration)
        cfg.setLocale(targetLocale)
        val localizedRes = context.createConfigurationContext(cfg).resources
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }"""

    if "fun str(context: Context, @StringRes resId: Int" not in text and old_set_lang in text:
        text = text.replace(old_set_lang, new_set_lang, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: lisätty lokalisoitu str()-resurssiapuri")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 10. MainActivity.kt (recreate vaalea/tumma-vaihdossa + strings.xml-käyttö)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = '    private var lastAppliedThemeKey: String = ""'
    new_field = (
        '    private var lastAppliedThemeKey: String = ""\n'
        "    private var appliedLightTheme: Boolean = false"
    )
    if "private var appliedLightTheme: Boolean" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    old_theme = """        setTheme(
            if (UiStyleHelper.isLight(this)) androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar
            else androidx.appcompat.R.style.Theme_AppCompat_NoActionBar
        )
        super.onCreate(savedInstanceState)"""
    new_theme = """        appliedLightTheme = UiStyleHelper.isLight(this)
        setTheme(
            if (appliedLightTheme) androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar
            else androidx.appcompat.R.style.Theme_AppCompat_NoActionBar
        )
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("current_tab")?.let { savedName ->
            try { currentTab = Tab.valueOf(savedName) } catch (_: Exception) {}
        }"""
    if "appliedLightTheme = UiStyleHelper.isLight(this)" not in text and old_theme in text:
        text = text.replace(old_theme, new_theme, 1)

    old_init_tab = "            isInitialLaunch -> navigateToTab(Tab.STAMP)"
    new_init_tab = "            isInitialLaunch -> navigateToTab(currentTab)"
    if old_init_tab in text:
        text = text.replace(old_init_tab, new_init_tab, 1)

    old_apply = """    private fun applyAppThemeColors() {
        val isLight = UiStyleHelper.isLight(this)"""
    new_apply = """    private fun applyAppThemeColors() {
        val isLight = UiStyleHelper.isLight(this)
        if (lastAppliedThemeKey.isNotEmpty() && isLight != appliedLightTheme) {
            recreate()
            return
        }"""
    if "if (lastAppliedThemeKey.isNotEmpty() && isLight != appliedLightTheme)" not in text and old_apply in text:
        text = text.replace(old_apply, new_apply, 1)

    old_banner = """    private fun updateDemoBanner() {
        val isDemo = DemoModeHelper.isDemoEnabled(this)
        val en = DemoModeHelper.isEnglish(this)
        bannerDemoMode.visibility = if (isDemo) View.VISIBLE else View.GONE
        bannerDemoMode.text = if (en) {
            "DEMO MODE ACTIVE – Try stamping, shifts & notifications"
        } else {
            "DEMOTILA AKTIIVINEN – Kokeile leimausta, vuoroja ja ilmoituksia"
        }
        btnNavStamp.text = if (en) "Stamp" else "Leimaus"
        btnNavRequests.text = if (en) "Requests" else "Toiveet"
        btnNavShifts.text = if (en) "Shifts" else "Vuorot"
        btnNavSettings.text = if (en) "Settings" else "Asetukset"
    }"""
    new_banner = """    private fun updateDemoBanner() {
        val isDemo = DemoModeHelper.isDemoEnabled(this)
        bannerDemoMode.visibility = if (isDemo) View.VISIBLE else View.GONE
        bannerDemoMode.text = DemoModeHelper.str(this, R.string.demo_banner_text)
        btnNavStamp.text = DemoModeHelper.str(this, R.string.nav_stamp)
        btnNavRequests.text = DemoModeHelper.str(this, R.string.nav_requests)
        btnNavShifts.text = DemoModeHelper.str(this, R.string.nav_shifts)
        btnNavSettings.text = DemoModeHelper.str(this, R.string.nav_settings)
    }"""
    if "DemoModeHelper.str(this, R.string.demo_banner_text)" not in text and old_banner in text:
        text = text.replace(old_banner, new_banner, 1)

    old_destroy = """    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }"""
    new_destroy = """    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("current_tab", currentTab.name)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }"""
    if "override fun onSaveInstanceState(outState: Bundle)" not in text and old_destroy in text:
        text = text.replace(old_destroy, new_destroy, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: teeman recreate()-vaihto + strings.xml")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 11. QuickStampTileService.kt (strings.xml-käyttö)
def patch_quick_stamp_tile_service(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_tile = """        tile.label = when {
            !hasKnownState -> if (en) "Quick stamp" else "Pikaleimaus"
            isOutNext -> if (en) "Clock out" else "Leimaa ulos"
            else -> if (en) "Clock in" else "Leimaa sisään"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasKnownState -> "Vuorovahti"
                isOutNext -> if (en) "Clocked in" else "Töissä"
                else -> if (en) "Clocked out" else "Ulkona"
            }
        }"""

    new_tile = """        tile.label = when {
            !hasKnownState -> DemoModeHelper.str(this, R.string.qs_tile_label)
            isOutNext -> DemoModeHelper.str(this, R.string.qs_tile_clock_out)
            else -> DemoModeHelper.str(this, R.string.qs_tile_clock_in)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasKnownState -> DemoModeHelper.str(this, R.string.widget_label)
                isOutNext -> DemoModeHelper.str(this, R.string.qs_tile_status_in)
                else -> DemoModeHelper.str(this, R.string.qs_tile_status_out)
            }
        }"""

    if "DemoModeHelper.str(this, R.string.qs_tile_label)" not in text and old_tile in text:
        text = text.replace(old_tile, new_tile, 1)
        text = text.replace("            val en = DemoModeHelper.isEnglish(appCtx)\n", "")
        text = text.replace("                applyTileAppearance(direction, en)", "                applyTileAppearance(direction)")
        text = text.replace("    private fun applyTileAppearance(direction: String?, en: Boolean) {", "    private fun applyTileAppearance(direction: String?) {")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampTileService.kt: käyttää strings.xml-resursseja")
        return True
    print("  [OK - jo sovellettu] QuickStampTileService.kt")
    return False


# 12. SupportBillingHelper.kt (strings.xml-käyttö)
def patch_support_billing_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    repls = [
        (
            'if (isEn()) "Google Play Billing is not available in this installation."\n                        else "Google Play -laskutus ei ole käytettävissä tässä asennuksessa."',
            "DemoModeHelper.str(appContext, R.string.billing_unavailable)",
        ),
        (
            'if (isEn()) "Support options are not available on Google Play yet."\n                    else "Tukivaihtoehtoja ei löytynyt vielä Google Playsta."',
            "DemoModeHelper.str(appContext, R.string.billing_no_products)",
        ),
        (
            'if (isEn()) "Could not open payment dialog." else "Maksuikkunaa ei voitu avata."',
            "DemoModeHelper.str(appContext, R.string.billing_dialog_error)",
        ),
        (
            'if (isEn()) "Connecting to Google Play, please try again in a moment."\n                else "Yhdistetään Google Playhin, yritä hetken kuluttua uudelleen."',
            "DemoModeHelper.str(appContext, R.string.billing_connecting)",
        ),
        (
            'if (isEn()) "Finalizing a previous tip – you can support again in a moment."\n                    else "Keskeneräinen tuki vahvistetaan – voit tukea uudelleen hetken kuluttua."',
            "DemoModeHelper.str(appContext, R.string.billing_already_owned)",
        ),
        (
            'if (isEn()) "Payment interrupted (code ${billingResult.responseCode})."\n                    else "Maksutapahtuma keskeytyi (koodi ${billingResult.responseCode})."',
            "DemoModeHelper.str(appContext, R.string.billing_interrupted, billingResult.responseCode)",
        ),
        (
            'if (isEn()) "Thank you so much for your support! ☕" else "Lämmin kiitos tuestasi! ☕"',
            "DemoModeHelper.str(appContext, R.string.billing_thanks)",
        ),
        (
            'if (isEn()) "Support recorded, but acknowledgement was delayed (code ${billingResult.responseCode})."\n                                else "Tuki rekisteröitiin, mutta kuittaus viivästyi (koodi ${billingResult.responseCode})."',
            "DemoModeHelper.str(appContext, R.string.billing_delayed, billingResult.responseCode)",
        ),
        (
            'if (isEn()) "Payment is waiting for Google Play confirmation..."\n                else "Maksu odottaa Google Playn vahvistusta..."',
            "DemoModeHelper.str(appContext, R.string.billing_pending)",
        ),
    ]
    for old_s, new_s in repls:
        if old_s in text:
            text = text.replace(old_s, new_s, 1)

    if "isEn()" not in text.replace("private fun isEn(): Boolean = DemoModeHelper.isEnglish(appContext)", ""):
        text = text.replace("    private fun isEn(): Boolean = DemoModeHelper.isEnglish(appContext)\n\n", "")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SupportBillingHelper.kt: käyttää strings.xml-resursseja")
        return True
    print("  [OK - jo sovellettu] SupportBillingHelper.kt")
    return False


# 13. XML-tiedostot (@string/...-viittaukset)
def patch_xml_strings(root: Path) -> int:
    changed = 0
    xml_patches = [
        (
            root / "app/src/main/AndroidManifest.xml",
            [
                ('android:label="Numeron Vuorovahti"', 'android:label="@string/app_name"'),
                ('android:label="Pikaleimaus"', 'android:label="@string/qs_tile_label"'),
                ('android:label="Vuorovahti"', 'android:label="@string/widget_label"'),
            ],
        ),
        (
            root / "app/src/main/res/layout/activity_main.xml",
            [
                ('android:text="DEMOTILA AKTIIVINEN – Kokeile leimausta, vuoroja ja ilmoituksia"', 'android:text="@string/demo_banner_text"'),
                ('android:text="Leimaus"', 'android:text="@string/nav_stamp"'),
                ('android:text="Toiveet"', 'android:text="@string/nav_requests"'),
                ('android:text="Vuorot"', 'android:text="@string/nav_shifts"'),
                ('android:text="Asetukset"', 'android:text="@string/nav_settings"'),
                ('android:contentDescription="Asetukset"', 'android:contentDescription="@string/nav_settings"'),
            ],
        ),
        (
            root / "app/src/main/res/layout/widget_shift_info.xml",
            [
                ('android:text="Vuorovahti"', 'android:text="@string/widget_label"'),
                ('android:text="Ei tulevia vuoroja"', 'android:text="@string/widget_no_shifts"'),
                ('android:text="Avaa sovellus synkronoidaksesi"', 'android:text="@string/widget_open_to_sync"'),
                ('android:text="SISÄÄN"', 'android:text="@string/widget_stamp_in_short"'),
            ],
        ),
        (
            root / "app/src/main/res/layout/notification_stamp_collapsed.xml",
            [
                ('android:text="Vuoro alkaa klo 07:00"', 'android:text="@string/notif_default_title"'),
                ('android:text="Aamuvuoro"', 'android:text="@string/notif_default_subtitle"'),
                ('android:text="SISÄÄN"', 'android:text="@string/widget_stamp_in_short"'),
            ],
        ),
        (
            root / "app/src/main/res/layout/notification_stamp_expanded.xml",
            [
                ('android:text="Vuoro alkaa klo 07:00"', 'android:text="@string/notif_default_title"'),
                ('android:text="Aamuvuoro"', 'android:text="@string/notif_default_subtitle"'),
                ('android:text="LEIMAA SISÄÄN"', 'android:text="@string/notif_stamp_in_full"'),
            ],
        ),
    ]
    for p, repls in xml_patches:
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in repls:
            if old_s in text:
                text = text.replace(old_s, new_s)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {p.relative_to(root)}: @string-resurssiviittaukset")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {p.relative_to(root)}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    # 1. Luo strings.xml (EN oletus) & values-fi/strings.xml (FI)
    for fpath, fcontent in [
        (root / "app/src/main/res/values/strings.xml", STRINGS_EN_XML),
        (root / "app/src/main/res/values-fi/strings.xml", STRINGS_FI_XML),
    ]:
        if write_if_changed(fpath, fcontent):
            print(f"  [LUOTU/PÄIVITETTY] {fpath.relative_to(root)}")
            changed += 1
        else:
            print(f"  [OK - jo ajantasalla] {fpath.relative_to(root)}")

    # 2. Poista käyttämättömät drawable-tiedostot
    for rel_del in [
        "app/src/main/res/drawable/nav_btn_close.xml",
        "app/src/main/res/drawable/nav_btn_close_light.xml",
    ]:
        dp = root / rel_del
        if dp.exists():
            dp.unlink()
            print(f"  [POISTETTU] {rel_del}")
            changed += 1
        else:
            print(f"  [OK - jo poistettu] {rel_del}")

    # 3. Päivitä XML-tiedostot
    changed += patch_xml_strings(root)

    # 4. Päivitä Kotlin-tiedostot
    tasks = [
        (pkg / "ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        (pkg / "NativeShiftsView.kt", patch_native_shifts_view),
        (pkg / "CalendarSyncHelper.kt", patch_calendar_sync_helper),
        (pkg / "SettingsDialogHelper.kt", patch_settings_dialog_helper),
        (pkg / "SettingsDialogComponents.kt", patch_settings_dialog_components),
        (pkg / "PeriodBalanceManager.kt", patch_period_balance_manager),
        (pkg / "NumeronApiClient.kt", patch_numeron_api_client),
        (pkg / "ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        (pkg / "DemoModeHelper.kt", patch_demo_mode_helper),
        (pkg / "MainActivity.kt", patch_main_activity),
        (pkg / "QuickStampTileService.kt", patch_quick_stamp_tile_service),
        (pkg / "SupportBillingHelper.kt", patch_support_billing_helper),
    ]
    for fpath, fn in tasks:
        if fpath.exists():
            print(f"Käsitellään: {fpath.relative_to(root)}")
            if fn(fpath):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fpath}")
            return 1

    print(f"\nValmis! Muokattuja, luotuja tai poistettuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
