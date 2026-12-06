#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 2: Ilmoitus-, muistutus- ja taustalogiikka (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - Erottaa ACTION_SHIFT_REMINDER- ja showVerifiedReminderNotificationAsync()-metodien duplikoidun
#      verkkovarmistuksen yhteiseen verifyShouldNotifyFromServer()-apumetodiin
#    - Tarkistaa sisäänleimauksen koko latestStamps-listasta (any) pelkän firstOrNull()-rivin sijaan
#      sekä verkkovarmistuksessa että paikallisessa isShiftAlreadyClockedIn()-tarkistuksessa
#    - Siirtää markShiftReminderNotified()-kutsun vasta hetkeen, kun ilmoitus todella näytetään
#      tai leimaus on varmistettu jo tehdyksi
#    - Lisää preloadedCache / cachePreloaded -parametrit isShiftAlreadyClockedIn()- ja
#      isShiftAlreadyClockedOut()-metodeihin turhien levylukujen välttämiseksi silmukassa
#    - Siirtää BackgroundSyncWorker-luokan 12 h tiedotehaun ulos if (trackRequests) -haarasta,
#      jotta tiedotteet ja toiveiden jättöajat päivittyvät myös ilman toiveilmoituksia
# 2. ShiftReminderScheduler.kt:
#    - Lataa NumeronCacheStore.loadCachedStampingState() kerran ennen vuorosilmmukkaa ja välittää
#      sen isShiftAlreadyClockedIn()- ja isShiftAlreadyClockedOut()-kutsuille
# 3. ShiftSyncCoordinator.kt:
#    - Erottaa toistuvan kuukausidokumentin jäsennys-, välimuisti-, saldo- ja kommenttiympyrälogiikan
#      yhteiseen processMonthDoc()-apumetodiin
# 4. MainActivity.kt:
#    - Siirtää BackgroundAuthHelper.isCredentialBlocked()-tarkistuksen startCalendarSync()-metodissa
#      taustasäikeeseen (Dispatchers.IO), pois pääsäikeeltä
# 5. BackgroundAuthHelper.kt:
#    - Poistaa päällekkäisen isCredentialBlocked()-tarkistuksen ensureAuthenticatedSession()-metodista
#      ja välttää tunnusten uudelleenlukemisen SecureCredentialManagerista lukon sisällä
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


# 1. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1a. ACTION_SHIFT_REMINDER: markShiftReminderNotified vasta kun vahvistettu/näytetty + yhteinen verifyShouldNotifyFromServer
    old_action_block = """            markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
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
                        } else {
                            withTimeoutOrNull(5_000L) {
                                BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                            }
                        }
                    }
                    if (shouldNotify) {
                        showReminderNotificationInternal(
                            context = appCtx,
                            shiftTitle = title,
                            timeStr = timeStr,
                            isEnding = isEnding,
                            rescheduleNext = false,
                            targetTimeMs = targetTimeMs
                        )
                    }
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                } finally {
                    pendingResult.finish()
                }
            }"""

    new_action_block = """            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    val shouldNotify = verifyShouldNotifyFromServer(
                        appCtx = appCtx,
                        isEnding = isEnding,
                        shiftStartMs = shiftStartMs,
                        shiftEndMs = shiftEndMs,
                        warmSessionOnFailure = true
                    )
                    if (shouldNotify) {
                        showReminderNotificationInternal(
                            context = appCtx,
                            shiftTitle = title,
                            timeStr = timeStr,
                            isEnding = isEnding,
                            rescheduleNext = false,
                            targetTimeMs = targetTimeMs
                        )
                    }
                    markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                } finally {
                    pendingResult.finish()
                }
            }"""

    if old_action_block in text:
        text = text.replace(old_action_block, new_action_block, 1)

    # 1b. showVerifiedReminderNotificationAsync + uusi yhteinen verifyShouldNotifyFromServer()
    old_verified_fn = """        fun showVerifiedReminderNotificationAsync(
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
        }"""

    new_verified_fn = """        private suspend fun verifyShouldNotifyFromServer(
            appCtx: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long,
            warmSessionOnFailure: Boolean
        ): Boolean {
            if (DemoModeHelper.isDemoEnabled(appCtx) || BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                return true
            }
            val freshState = withTimeoutOrNull(5_000L) {
                NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
            }
            if (freshState != null) {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
                QuickStampTileService.requestTileUpdate(appCtx)
                if (isEnding && freshState.nextDirection.equals("IN", ignoreCase = true)) {
                    recordLocalStampCompleted(appCtx, stampedIn = false, reschedule = false)
                    return false
                } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                    val inWindowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else System.currentTimeMillis() - 3L * 60L * 60_000L
                    val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                    val matchedInMs = freshState.latestStamps
                        .asSequence()
                        .filter { it.isIn }
                        .mapNotNull { parseStampRowEpochMs(it) }
                        .firstOrNull { it in inWindowStart..inWindowEnd }
                    if (matchedInMs != null) {
                        recordLocalStampCompleted(appCtx, stampedIn = true, stampTimeMs = matchedInMs, reschedule = false)
                        return false
                    }
                }
            } else if (warmSessionOnFailure) {
                withTimeoutOrNull(5_000L) {
                    BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                }
            }
            return true
        }

        fun showVerifiedReminderNotificationAsync(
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
                val shouldNotify = verifyShouldNotifyFromServer(
                    appCtx = appCtx,
                    isEnding = isEnding,
                    shiftStartMs = shiftStartMs,
                    shiftEndMs = shiftEndMs,
                    warmSessionOnFailure = false
                )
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
        }"""

    if "private suspend fun verifyShouldNotifyFromServer(" not in text and old_verified_fn in text:
        text = text.replace(old_verified_fn, new_verified_fn, 1)

    # 1c. preloadedCache-tuki isShiftAlreadyClockedOut & isShiftAlreadyClockedIn + any-tarkistus
    old_clocked_fns = """        fun isShiftAlreadyClockedOut(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = when {
                shiftStartMs > 0L -> shiftStartMs - 2L * 60L * 60_000L
                shiftEndMs > 0L -> shiftEndMs - 16L * 60L * 60_000L
                else -> return false
            }
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs + 2L * 60L * 60_000L else System.currentTimeMillis() + 2L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastOutMs in windowStart..windowEnd && lastOutMs >= lastInMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return false
            }

            val cached = NumeronCacheStore.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("IN", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull() ?: return false
            if (latestRow.isIn) return false
            val rowMs = parseStampRowEpochMs(latestRow) ?: return false
            return rowMs in windowStart..windowEnd && rowMs >= lastInMs - 60_000L
        }

        fun isShiftAlreadyClockedIn(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else return false
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs else shiftStartMs + 16L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastInMs in windowStart..windowEnd && lastInMs >= lastOutMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return prefs.getBoolean("demo_stamped_in", false)
            }

            val cached = NumeronCacheStore.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull()
            if (latestRow != null && latestRow.isIn) {
                val rowMs = parseStampRowEpochMs(latestRow)
                if (rowMs != null && rowMs in windowStart..windowEnd) {
                    return true
                }
            }
            return false
        }"""

    new_clocked_fns = """        fun isShiftAlreadyClockedOut(
            context: Context,
            shiftStartMs: Long,
            shiftEndMs: Long,
            preloadedCache: StampingPageState? = null,
            cachePreloaded: Boolean = false
        ): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = when {
                shiftStartMs > 0L -> shiftStartMs - 2L * 60L * 60_000L
                shiftEndMs > 0L -> shiftEndMs - 16L * 60L * 60_000L
                else -> return false
            }
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs + 2L * 60L * 60_000L else System.currentTimeMillis() + 2L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastOutMs in windowStart..windowEnd && lastOutMs >= lastInMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return false
            }

            val cached = if (cachePreloaded) preloadedCache else NumeronCacheStore.loadCachedStampingState(appCtx)
            if (cached == null || !cached.nextDirection.equals("IN", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull() ?: return false
            if (latestRow.isIn) return false
            val rowMs = parseStampRowEpochMs(latestRow) ?: return false
            return rowMs in windowStart..windowEnd && rowMs >= lastInMs - 60_000L
        }

        fun isShiftAlreadyClockedIn(
            context: Context,
            shiftStartMs: Long,
            shiftEndMs: Long,
            preloadedCache: StampingPageState? = null,
            cachePreloaded: Boolean = false
        ): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else return false
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs else shiftStartMs + 16L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastInMs in windowStart..windowEnd && lastInMs >= lastOutMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return prefs.getBoolean("demo_stamped_in", false)
            }

            val cached = if (cachePreloaded) preloadedCache else NumeronCacheStore.loadCachedStampingState(appCtx)
            if (cached == null || !cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            return cached.latestStamps.any { row ->
                row.isIn && (parseStampRowEpochMs(row)?.let { it in windowStart..windowEnd } == true)
            }
        }"""

    if "cachePreloaded: Boolean = false" not in text and old_clocked_fns in text:
        text = text.replace(old_clocked_fns, new_clocked_fns, 1)

    # 1d. BackgroundSyncWorker: irrota 12 h tiedotehaku if (trackRequests) -haarasta
    old_bg_bul = """        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
            val nowBulMs = System.currentTimeMillis()
            val lastBulMs = prefs.getLong("last_bg_bulletins_sync_ms", 0L)
            if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
                try {
                    val fetchedBuls = NumeronBulletinsApi.fetchBulletins(appContext)
                    if (fetchedBuls != null) {
                        prefs.edit().putLong("last_bg_bulletins_sync_ms", nowBulMs).apply()
                    }
                } catch (_: Exception) {
                }
            }
        }"""

    new_bg_bul = """        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
        }
        val nowBulMs = System.currentTimeMillis()
        val lastBulMs = prefs.getLong("last_bg_bulletins_sync_ms", 0L)
        if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
            try {
                val fetchedBuls = NumeronBulletinsApi.fetchBulletins(appContext)
                if (fetchedBuls != null) {
                    prefs.edit().putLong("last_bg_bulletins_sync_ms", nowBulMs).apply()
                }
            } catch (_: Exception) {
            }
        }"""

    if old_bg_bul in text:
        text = text.replace(old_bg_bul, new_bg_bul, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: yhdistetty varmistus, markNotified-ajoitus, preloadedCache & tiedotehaku")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. ShiftReminderScheduler.kt
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_loop_head = """        val newReqCodes = HashSet<String>()
        val newGuardCodes = HashSet<String>()

        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(context, current.startMs, current.endMs)
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(context, current.startMs, current.endMs)"""

    new_loop_head = """        val newReqCodes = HashSet<String>()
        val newGuardCodes = HashSet<String>()
        val cachedStampingState = if (DemoModeHelper.isDemoEnabled(context)) {
            null
        } else {
            NumeronCacheStore.loadCachedStampingState(context)
        }

        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(
                context,
                current.startMs,
                current.endMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(
                context,
                current.startMs,
                current.endMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )"""

    if "val cachedStampingState =" not in text and old_loop_head in text:
        text = text.replace(old_loop_head, new_loop_head, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: esiladattu leimaustilavälimuisti ennen silmukkaa")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 3. ShiftSyncCoordinator.kt
def patch_shift_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import org.jsoup.nodes.Document")

    old_helper_anchor = """    private fun hasBoundaryCrossingLeave(shifts: List<WorkShift>, boundaryMonth: YearMonth): Boolean {"""
    new_helper = """    private fun processMonthDoc(
        context: Context,
        doc: Document,
        recordEmptyMonthBalance: Boolean,
        circleDates: MutableSet<LocalDate>
    ) {
        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
        if (displayData != null) {
            NumeronCacheStore.saveMonthDisplayCache(context, displayData)
            if (recordEmptyMonthBalance || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                PeriodBalanceManager.recordMonthSnapshot(context, displayData)
            }
            displayData.days.values.forEach { day ->
                if (day.hasCommentCircle) circleDates.add(day.date)
            }
        } else {
            circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
        }
    }

    private fun hasBoundaryCrossingLeave(shifts: List<WorkShift>, boundaryMonth: YearMonth): Boolean {"""

    if "private fun processMonthDoc(" not in text and old_helper_anchor in text:
        text = text.replace(old_helper_anchor, new_helper, 1)

    old_loop_doc = """            val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
            if (displayData != null) {
                NumeronCacheStore.saveMonthDisplayCache(context, displayData)
                if (isNearMonth || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                    PeriodBalanceManager.recordMonthSnapshot(context, displayData)
                }
                displayData.days.values.forEach { day ->
                    if (day.hasCommentCircle) circleDates.add(day.date)
                }
            } else {
                circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
            }"""
    new_loop_doc = "            processMonthDoc(context, doc, recordEmptyMonthBalance = isNearMonth, circleDates = circleDates)"
    if old_loop_doc in text:
        text = text.replace(old_loop_doc, new_loop_doc, 1)

    old_extra_doc = """                    val extraDisplay = NumeronParser.parseMonthForDisplayDoc(extraDoc)
                    if (extraDisplay != null) {
                        NumeronCacheStore.saveMonthDisplayCache(context, extraDisplay)
                        if (extraDisplay.days.values.any { it.shifts.isNotEmpty() }) {
                            PeriodBalanceManager.recordMonthSnapshot(context, extraDisplay)
                        }
                        extraDisplay.days.values.forEach { day ->
                            if (day.hasCommentCircle) circleDates.add(day.date)
                        }
                    } else {
                        circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(extraDoc))
                    }"""
    new_extra_doc = "                    processMonthDoc(context, extraDoc, recordEmptyMonthBalance = false, circleDates = circleDates)"
    if old_extra_doc in text:
        text = text.replace(old_extra_doc, new_extra_doc, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSyncCoordinator.kt: eriytetty processMonthDoc()-apumetodi")
        return True
    print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
    return False


# 4. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sync_check = """        if (BackgroundAuthHelper.isCredentialBlocked(this)) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this@MainActivity, R.string.ui_8fb23563),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        Toast.makeText(
            this,
            DemoModeHelper.str(this@MainActivity, R.string.ui_c126832a),
            Toast.LENGTH_SHORT
        ).show()

        manualSyncJob = scope.launch {
            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths("""

    new_sync_check = """        manualSyncJob = scope.launch {
            val blocked = withContext(Dispatchers.IO) {
                BackgroundAuthHelper.isCredentialBlocked(this@MainActivity)
            }
            if (isFinishing || isDestroyed) return@launch
            if (blocked) {
                Toast.makeText(
                    this@MainActivity,
                    DemoModeHelper.str(this@MainActivity, R.string.ui_8fb23563),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            Toast.makeText(
                this@MainActivity,
                DemoModeHelper.str(this@MainActivity, R.string.ui_c126832a),
                Toast.LENGTH_SHORT
            ).show()

            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths("""

    if old_sync_check in text:
        text = text.replace(old_sync_check, new_sync_check, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: siirretty isCredentialBlocked()-tarkistus IO-säikeeseen")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 5. BackgroundAuthHelper.kt
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_blocked_fn = """    fun isCredentialBlocked(context: Context): Boolean {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val username = SecureCredentialManager.getUsername(context).orEmpty()
        val password = SecureCredentialManager.getPassword(context).orEmpty()
        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) return false
        val fp = computeCredentialFingerprint(baseUrl, username, password)
        if (blockedCredentialFingerprint == fp) return true
        val storedFp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("failed_auth_fingerprint", "")
            .orEmpty()
        if (storedFp == fp) {
            blockedCredentialFingerprint = fp
            return true
        }
        return false
    }"""

    new_blocked_fn = """    private fun isCredentialBlockedFor(
        context: Context,
        baseUrl: String,
        username: String,
        password: String
    ): Boolean {
        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) return false
        val fp = computeCredentialFingerprint(baseUrl, username, password)
        if (blockedCredentialFingerprint == fp) return true
        val storedFp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("failed_auth_fingerprint", "")
            .orEmpty()
        if (storedFp == fp) {
            blockedCredentialFingerprint = fp
            return true
        }
        return false
    }

    fun isCredentialBlocked(context: Context): Boolean {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val username = SecureCredentialManager.getUsername(context).orEmpty()
        val password = SecureCredentialManager.getPassword(context).orEmpty()
        return isCredentialBlockedFor(context, baseUrl, username, password)
    }"""

    if "private fun isCredentialBlockedFor(" not in text and old_blocked_fn in text:
        text = text.replace(old_blocked_fn, new_blocked_fn, 1)

    old_ensure_check = """        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return@withContext false
        }
        if (isCredentialBlocked(context)) {
            return@withContext false
        }

        authMutex.withLock {
            if (isCredentialBlocked(context)) {
                return@withLock false
            }"""

    new_ensure_check = """        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return@withContext false
        }

        authMutex.withLock {
            if (isCredentialBlockedFor(context, baseUrl, username, password)) {
                return@withLock false
            }"""

    if old_ensure_check in text:
        text = text.replace(old_ensure_check, new_ensure_check, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: poistettu päällekkäinen isCredentialBlocked()-tarkistus")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        ("ShiftSyncCoordinator.kt", patch_shift_sync_coordinator),
        ("MainActivity.kt", patch_main_activity),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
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
