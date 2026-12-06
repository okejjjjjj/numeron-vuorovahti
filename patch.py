#!/usr/bin/env python3
# Numeron Vuorovahti - Kaikkien löydettyjen bugien korjaus (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - ACTION_FORGOTTEN_STAMP_CHECK tarkistaa myös viimeisimmän leimauksen aikaleiman vuoroikkunassa
#      (havaitsee puuttuvan sisäänleimauksen vaikka edellinen vuoro olisi jäänyt leimaamatta ulos)
#    - ACTION_LIVE_PILL_UPDATE peruu pending-päivityshälytyksen (cancelLivePillUpdateAlarm) jos
#      Live Pill on kytketty pois asetuksista tai luvista
#    - Lisää showVerifiedReminderNotificationAsync()-apumetodin, joka tarkistaa leimaustilan
#      palvelimelta ennen varapolun ilmoituksen näyttämistä
# 2. ShiftReminderScheduler.kt:
#    - Varapolun välitön muistutus (muistutusikkunan sisällä) käyttää
#      ShiftReminderReceiver.showVerifiedReminderNotificationAsync()-kutsua, jolloin jo päätteellä
#      tai selaimessa leimatusta vuorosta ei tule turhaa ilmoitusta
# 3. NumeronRequestsApi.kt:
#    - Poistaa duplikaatit SeriesDateFrom- ja SeriesDateTo-avaimet toivelomakkeen POST-rungosta
# 4. NumeronCacheStore.kt, ShiftDomainUtils.kt, MainActivity.kt & NativeRequestsFormSheet.kt:
#    - Esilataa tiedote-deadlinet muistiin käynnistyksen IO-skoopissa ja poistaa pääsäikeen levyluvun
#      uuden toiveen lomaketta avattaessa (käyttää vain muistissa olevaa dataa pääsäikeessä)
# 5. NativeShiftsSearchSheet.kt:
#    - Tallentaa 7 kk hakukorutiinin Job-viitteen ja peruu sen dialogin sulkeutuessa
# 6. DemoModeHelper.kt:
#    - Tunnistaa järjestelmän konfiguraatiomuutokset (fontScale, densityDpi, uiMode, screenSize)
#      ja uusii välimuistitetun Resources-olion automaattisesti
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


# 1. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_live_guard = """                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid <= 0 || !isLivePillEnabled(appCtx) || !canPostPromotedNotifications(appCtx)) return"""
    new_live_guard = """                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid <= 0) return
                if (!isLivePillEnabled(appCtx) || !canPostPromotedNotifications(appCtx)) {
                    cancelLivePillUpdateAlarm(appCtx, nid)
                    return
                }"""
    if old_live_guard in text:
        text = text.replace(old_live_guard, new_live_guard, 1)

    old_guard_check = """                        val missedIn = !isEnding && state.nextDirection.equals("IN", ignoreCase = true)
                        val missedOut = isEnding && state.nextDirection.equals("OUT", ignoreCase = true)
                        if (missedIn || missedOut) {"""
    new_guard_check = """                        val missedIn = if (!isEnding) {
                            if (shiftStartMs > 0L && state.latestStamps.isNotEmpty()) {
                                val inWindowStart = shiftStartMs - 3L * 60L * 60_000L
                                val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                                val hasInInWindow = state.latestStamps.any { row ->
                                    row.isIn && (parseStampRowEpochMs(row)?.let { it in inWindowStart..inWindowEnd } == true)
                                }
                                !hasInInWindow
                            } else {
                                state.nextDirection.equals("IN", ignoreCase = true)
                            }
                        } else {
                            false
                        }
                        val missedOut = isEnding && state.nextDirection.equals("OUT", ignoreCase = true)
                        if (missedIn || missedOut) {"""
    if "val hasInInWindow =" not in text and old_guard_check in text:
        text = text.replace(old_guard_check, new_guard_check, 1)

    old_cancel_fn = "        fun cancelActiveStampNotifications(context: Context) {"
    verified_helper = """        fun showVerifiedReminderNotificationAsync(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ) {
            val appCtx = context.applicationContext
            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            AppCoroutines.launchIo {
                var shouldNotify = true
                if (!DemoModeHelper.isDemoEnabled(appCtx) && !BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                    val freshState = withTimeoutOrNull(5_000L) {
                        NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                    }
                    if (freshState != null) {
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)
                        if (isEnding && freshState.nextDirection.equals("IN", ignoreCase = true)) {
                            recordLocalStampCompleted(appCtx, stampedIn = false, reschedule = false)
                            shouldNotify = false
                        } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                            val latestRow = freshState.latestStamps.firstOrNull()
                            val latestMs = latestRow?.takeIf { it.isIn }?.let { parseStampRowEpochMs(it) }
                            val inWindowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else System.currentTimeMillis() - 3L * 60L * 60_000L
                            val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                            if (latestMs != null && latestMs in inWindowStart..inWindowEnd) {
                                recordLocalStampCompleted(appCtx, stampedIn = true, stampTimeMs = latestMs, reschedule = false)
                                shouldNotify = false
                            }
                        }
                    }
                }
                if (shouldNotify) {
                    showReminderNotificationInternal(
                        context = appCtx,
                        shiftTitle = shiftTitle,
                        timeStr = timeStr,
                        isEnding = isEnding,
                        rescheduleNext = false,
                        targetTimeMs = targetTimeMs
                    )
                }
            }
        }

"""
    if "fun showVerifiedReminderNotificationAsync(" not in text and old_cancel_fn in text:
        text = text.replace(old_cancel_fn, verified_helper + old_cancel_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: vahtiaikaleima, Live Pill -peruutus & palvelinvarmistettu varapolku")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. ShiftReminderScheduler.kt
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_start_fb = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false,
                                targetTimeMs = current.startMs
                            )"""
    new_start_fb = """                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                shiftStartMs = current.startMs,
                                shiftEndMs = current.endMs
                            )"""
    if old_start_fb in text:
        text = text.replace(old_start_fb, new_start_fb, 1)

    old_end_fb = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false,
                                targetTimeMs = current.endMs
                            )"""
    new_end_fb = """                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                shiftStartMs = current.startMs,
                                shiftEndMs = current.endMs
                            )"""
    if old_end_fb in text:
        text = text.replace(old_end_fb, new_end_fb, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: varapolun muistutus varmistaa leimaustilan palvelimelta")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 3. NumeronRequestsApi.kt
def patch_numeron_requests_api(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_params_loop = """        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in effectiveHidden) {
            if (k == "FullDayStatusInView") {
                params.add(k to fullDayCapStr)
            } else {
                params.add(k to v)
            }
        }

        params.add("PersonRequestTypeId" to selectedTypeId.toString())
        params.add("VacationYearId" to "0")
        params.add("SeriesRequest" to "false")
        params.add("SeriesDateFrom" to (formState.hiddenFields["SeriesDateFrom"] ?: "01.01.0001"))
        params.add("SeriesDateTo" to (formState.hiddenFields["SeriesDateTo"] ?: "02.01.0001"))"""

    new_params_loop = """        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in effectiveHidden) {
            if (k == "FullDayStatusInView") {
                params.add(k to fullDayCapStr)
            } else if (k == "SeriesDateFrom" || k == "SeriesDateTo") {
                continue
            } else {
                params.add(k to v)
            }
        }

        params.add("PersonRequestTypeId" to selectedTypeId.toString())
        params.add("VacationYearId" to "0")
        params.add("SeriesRequest" to "false")
        params.add("SeriesDateFrom" to (effectiveHidden["SeriesDateFrom"] ?: "01.01.0001"))
        params.add("SeriesDateTo" to (effectiveHidden["SeriesDateTo"] ?: "02.01.0001"))"""

    if old_params_loop in text:
        text = text.replace(old_params_loop, new_params_loop, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: poistettu duplikaatit SeriesDateFrom/SeriesDateTo-kentät POST-rungosta")
        return True
    print("  [OK - jo sovellettu] NumeronRequestsApi.kt")
    return False


# 4a. NumeronCacheStore.kt (muistiluku deadlineille ilman levystattia pääsäikeessä)
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_clear = """        synchronized(deadlinesLock) {
            cachedDeadlinesSource = null
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }"""
    new_clear = """        synchronized(deadlinesLock) {
            cachedDeadlinesSource = null
            cachedDeadlinesList = emptyList()
            deadlinesPreloaded = false
            requestDeadlinesVersion++
        }"""
    if "deadlinesPreloaded = false" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    old_get_dl = """    fun getCurrentBulletinDeadlines(context: Context): List<PeriodRequestDeadline> {
        cleanupLegacyDeadlinesPrefIfNeeded(context)
        val bulletins = loadCachedBulletins(context) ?: return emptyList()
        synchronized(deadlinesLock) {
            if (cachedDeadlinesSource === bulletins) {
                return cachedDeadlinesList
            }
            val parsed = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(bulletins)
            cachedDeadlinesSource = bulletins
            cachedDeadlinesList = parsed
            return parsed
        }
    }"""

    new_get_dl = """    @Volatile
    private var deadlinesPreloaded: Boolean = false

    fun getMemoryCachedBulletinDeadlines(): List<PeriodRequestDeadline>? = synchronized(deadlinesLock) {
        if (deadlinesPreloaded) cachedDeadlinesList else null
    }

    fun getCurrentBulletinDeadlines(context: Context): List<PeriodRequestDeadline> {
        cleanupLegacyDeadlinesPrefIfNeeded(context)
        val bulletins = loadCachedBulletins(context)
        if (bulletins == null) {
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = null
                cachedDeadlinesList = emptyList()
                deadlinesPreloaded = true
            }
            return emptyList()
        }
        synchronized(deadlinesLock) {
            if (cachedDeadlinesSource === bulletins && deadlinesPreloaded) {
                return cachedDeadlinesList
            }
            val parsed = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(bulletins)
            cachedDeadlinesSource = bulletins
            cachedDeadlinesList = parsed
            deadlinesPreloaded = true
            return parsed
        }
    }"""

    if "fun getMemoryCachedBulletinDeadlines()" not in text and old_get_dl in text:
        text = text.replace(old_get_dl, new_get_dl, 1)

    old_save_dl = """            synchronized(deadlinesLock) {
                cachedDeadlinesSource = snapshot
                cachedDeadlinesList = parsedDeadlines
                requestDeadlinesVersion++
            }"""
    new_save_dl = """            synchronized(deadlinesLock) {
                cachedDeadlinesSource = snapshot
                cachedDeadlinesList = parsedDeadlines
                deadlinesPreloaded = true
                requestDeadlinesVersion++
            }"""
    if old_save_dl in text:
        text = text.replace(old_save_dl, new_save_dl, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: lisätty levytön getMemoryCachedBulletinDeadlines()")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 4b. ShiftDomainUtils.kt (resolveFirstAllowedNewRequestDateFromMemory)
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val currentRange = resolvePeriodRange(today, anchorMonday)
        val currentIdx = currentRange.index
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        var candidate = currentRange.end.plusDays(1L)
        if (!candidate.isAfter(today)) {
            candidate = today.plusDays(1L)
        }
        for (i in 0 until 366) {
            val targetIdx = resolvePeriodRange(candidate, anchorMonday).index
            if (targetIdx > currentIdx) {
                val dl = deadlines.firstOrNull { d ->
                    !candidate.isBefore(d.periodStart) && !candidate.isAfter(d.periodEnd)
                }
                val blocked = if (dl != null) {
                    today.isAfter(dl.deadlineDate)
                } else {
                    targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L
                }
                if (!blocked) {
                    return candidate
                }
            }
            candidate = candidate.plusDays(1L)
        }
        return currentRange.start.plusDays(3L * PERIOD_DAYS)
    }"""

    new_fn = """    private fun resolveFirstAllowedNewRequestDateWithDeadlines(
        context: Context,
        deadlines: List<PeriodRequestDeadline>
    ): LocalDate {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val currentRange = resolvePeriodRange(today, anchorMonday)
        val currentIdx = currentRange.index
        var candidate = currentRange.end.plusDays(1L)
        if (!candidate.isAfter(today)) {
            candidate = today.plusDays(1L)
        }
        for (i in 0 until 366) {
            val targetIdx = resolvePeriodRange(candidate, anchorMonday).index
            if (targetIdx > currentIdx) {
                val dl = deadlines.firstOrNull { d ->
                    !candidate.isBefore(d.periodStart) && !candidate.isAfter(d.periodEnd)
                }
                val blocked = if (dl != null) {
                    today.isAfter(dl.deadlineDate)
                } else {
                    targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L
                }
                if (!blocked) {
                    return candidate
                }
            }
            candidate = candidate.plusDays(1L)
        }
        return currentRange.start.plusDays(3L * PERIOD_DAYS)
    }

    fun resolveFirstAllowedNewRequestDateFromMemory(context: Context): LocalDate? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getMemoryCachedBulletinDeadlines() ?: return null
        }
        return resolveFirstAllowedNewRequestDateWithDeadlines(context, deadlines)
    }

    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        return resolveFirstAllowedNewRequestDateWithDeadlines(context, deadlines)
    }"""

    if "fun resolveFirstAllowedNewRequestDateFromMemory(" not in text and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: lisätty levytön resolveFirstAllowedNewRequestDateFromMemory()")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 4c. MainActivity.kt (esilataa deadlinet muistiin käynnistyksen IO-skoopissa)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    anchor = "            NumeronCacheStore.loadCachedBulletins(this@MainActivity)"
    if "NumeronCacheStore.getCurrentBulletinDeadlines(" not in text and anchor in text:
        text = text.replace(
            anchor,
            anchor + "\n            NumeronCacheStore.getCurrentBulletinDeadlines(this@MainActivity)",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: esilataa tiedote-deadlinet muistiin IO-säikeessä")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 4d. NativeRequestsFormSheet.kt (ei levylukua pääsäikeessä avauksessa)
def patch_native_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_open = """    val instantMinDate = if (!isEdit) ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context) else null
    val instantDate = when {
        isEdit -> preselectedDate
        preselectedDate != null && instantMinDate != null && preselectedDate.isBefore(instantMinDate) -> instantMinDate
        preselectedDate != null -> preselectedDate
        else -> instantMinDate
    }
    val memCachedNewForm = if (!isEdit) {
        NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
            context = context,
            preselectedDate = instantDate,
            preselectedTypeId = preselectedTypeId
        )
    } else {
        null
    }

    dialog.show()

    if (memCachedNewForm != null) {
        populateForm(memCachedNewForm, instantMinDate, instantDate)
        launchSilentTokenRefreshIfNeeded(instantDate, memCachedNewForm.selectedTypeId)
    } else {
        activeFormJob = scope.launch {
            if (!isEdit) {
                val diskCached = withContext(Dispatchers.IO) {
                    NumeronRequestsApi.getCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = instantDate,
                        preselectedTypeId = preselectedTypeId
                    )
                }
                if (!dialog.isShowing) return@launch
                if (diskCached != null) {
                    populateForm(diskCached, instantMinDate, instantDate)
                    launchSilentTokenRefreshIfNeeded(instantDate, diskCached.selectedTypeId)
                    return@launch
                }
            }
            val loaded = NumeronRequestsApi.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = instantDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded, instantMinDate, instantDate)
            } else {"""

    new_open = """    val instantMinDate = if (!isEdit) ShiftDomainUtils.resolveFirstAllowedNewRequestDateFromMemory(context) else null
    val instantDate = when {
        isEdit -> preselectedDate
        preselectedDate != null && instantMinDate != null && preselectedDate.isBefore(instantMinDate) -> instantMinDate
        preselectedDate != null -> preselectedDate
        else -> instantMinDate
    }
    val memCachedNewForm = if (!isEdit && instantMinDate != null) {
        NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
            context = context,
            preselectedDate = instantDate,
            preselectedTypeId = preselectedTypeId
        )
    } else {
        null
    }

    dialog.show()

    if (memCachedNewForm != null) {
        populateForm(memCachedNewForm, instantMinDate, instantDate)
        launchSilentTokenRefreshIfNeeded(instantDate, memCachedNewForm.selectedTypeId)
    } else {
        activeFormJob = scope.launch {
            val resolvedMinDate = if (!isEdit) {
                instantMinDate ?: withContext(Dispatchers.IO) {
                    ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context)
                }
            } else {
                null
            }
            if (!dialog.isShowing) return@launch
            val resolvedDate = when {
                isEdit -> preselectedDate
                preselectedDate != null && resolvedMinDate != null && preselectedDate.isBefore(resolvedMinDate) -> resolvedMinDate
                preselectedDate != null -> preselectedDate
                else -> resolvedMinDate
            }
            if (!isEdit) {
                val diskCached = withContext(Dispatchers.IO) {
                    NumeronRequestsApi.getCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = resolvedDate,
                        preselectedTypeId = preselectedTypeId
                    )
                }
                if (!dialog.isShowing) return@launch
                if (diskCached != null) {
                    populateForm(diskCached, resolvedMinDate, resolvedDate)
                    launchSilentTokenRefreshIfNeeded(resolvedDate, diskCached.selectedTypeId)
                    return@launch
                }
            }
            val loaded = NumeronRequestsApi.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = resolvedDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded, resolvedMinDate, resolvedDate)
            } else {"""

    if "resolveFirstAllowedNewRequestDateFromMemory(" not in text and old_open in text:
        text = text.replace(old_open, new_open, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: ei pääsäikeen deadline-levylukua avauksessa")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 5. NativeShiftsSearchSheet.kt (peru hakukorutiini dialogin sulkeutuessa)
def patch_native_shifts_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Job")

    old_dlg = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

    root.addView("""
    new_dlg = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
    var searchLoadJob: Job? = null
    dialog.setOnDismissListener {
        searchLoadJob?.cancel()
        searchLoadJob = null
    }

    root.addView("""
    if "var searchLoadJob: Job? = null" not in text and old_dlg in text:
        text = text.replace(old_dlg, new_dlg, 1)

    old_launch = """    dialog.show()

    scope.launch {"""
    new_launch = """    dialog.show()

    searchLoadJob = scope.launch {"""
    if "searchLoadJob = scope.launch {" not in text and old_launch in text:
        text = text.replace(old_launch, new_launch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt: peruu searchLoadJob-korutiinin dialogin sulkeutuessa")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


# 6. DemoModeHelper.kt (konfiguraatiomuutoksen tunnistava resurssivälimuisti)
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_res = """    @Volatile
    private var cachedEnResources: Resources? = null
    @Volatile
    private var cachedFiResources: Resources? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val locales = context.resources.configuration.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null) return cached
        val appCtx = context.applicationContext
        val cfg = Configuration(appCtx.resources.configuration)
        cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = created else cachedFiResources = created
        return created
    }"""

    new_res = """    @Volatile
    private var cachedEnResources: Pair<String, Resources>? = null
    @Volatile
    private var cachedFiResources: Pair<String, Resources>? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val ctxCfg = context.resources.configuration
        val locales = ctxCfg.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val appCtx = context.applicationContext
        val baseCfg = appCtx.resources.configuration
        val cfgKey = "${baseCfg.fontScale}|${baseCfg.densityDpi}|${baseCfg.uiMode}|${baseCfg.screenWidthDp}x${baseCfg.screenHeightDp}"
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null && cached.first == cfgKey) return cached.second
        val cfg = Configuration(baseCfg)
        cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = cfgKey to created else cachedFiResources = cfgKey to created
        return created
    }"""

    if "private var cachedEnResources: Pair<String, Resources>?" not in text and old_res in text:
        text = text.replace(old_res, new_res, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: resurssivälimuisti reagoi konfiguraatiomuutoksiin")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        ("NumeronRequestsApi.kt", patch_numeron_requests_api),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("MainActivity.kt", patch_main_activity),
        ("NativeRequestsFormSheet.kt", patch_native_requests_form_sheet),
        ("NativeShiftsSearchSheet.kt", patch_native_shifts_search_sheet),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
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
