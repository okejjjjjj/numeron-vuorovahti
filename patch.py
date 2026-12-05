#!/usr/bin/env python3
# Numeron Vuorovahti - Bugikorjaus- ja suorituskykypatch (patch.py)
# - CalendarSyncHelper.kt:
#   * mergeAndSaveCachedShifts: suodattaa työvuorot alkukuukauden mukaan + estää ylivuotoyövuoron duplikaatit
#     (kuukauden vaihteen yövuoro ei enää katoa välimuistista ja hälytyksistä seuraavaa kuukautta selatessa)
#   * loadCachedShifts: tallentaa loadedModMs ja loadedFileLen myös parsinnan jälkeen (poistaa turhan kaksoisluvun)
# - ShiftReminderReceiver.kt:
#   * Siirtää CalendarSyncHelper.scheduleShiftReminders() pois pääsäikeestä ja vasta ilmoituksen näyttämisen jälkeen
#   * Lisää BackgroundSyncWorkerille harvan (12 h) tiedotehaun trackRequests-ehdolla toivetakarajojen päivittämiseksi
# - NativeRequestsView.kt:
#   * Tarkistaa monipäiväisen uuden toiveen koko päivävälin (dateFrom..dateTo) sekä dateTo < dateFrom -järjestyksen
#   * Korvaa inline DateTimeFormatter.ofPattern -allokaatiot companion-vakioilla (FMT_DATE, FMT_TIME)
# - QuickStampActivity.kt:
#   * Nollaa aikakatkaisun (25 s) WebView-varapolulle siirryttäessä, jottei vanha 22 s ajastin katkaise leimausta kesken
# - SettingsDialogHelper.kt:
#   * Suojaa checkSyncDisableAndFinish()-kalenterikutsut try/catch-lohkoilla, jottei Tallenna-nappi voi jäädä lukkoon
# - BackgroundAuthHelper.kt & ShiftSyncCoordinator.kt:
#   * Lisää fetchAuthenticatedPagesAllowPartial(): yksittäisen tulevan lomakuukauden (+2..+4 kk) verkkovirhe ei enää
#     kaada kuluvan ja seuraavan kuukauden työvuorosynkkaa
# - NativeBulletinsSheet.kt:
#   * Korvaa tiedotteiden 32-bittisen hashCode()-piilotusavaimen vakaalla SHA-256-tiivisteellä (taaksepäin yhteensopiva)
# - NativeStampView.kt:
#   * Käynnistää tiedotteiden verkkohaun vasta fetchStampingState()-vastauksen jälkeen (ei istuntolukkokilpailua)
# - NativeShiftsView.kt:
#   * Merkitsee isSyncingCalendarFromShifts @Volatile-kentäksi ja tallentaa taustasynkan Job-viitteen
# - NumeronCacheStore.kt & ShiftRequestsHelper.kt:
#   * Lisää requestsCacheVersion-laskurin ja muistivälimuistin loadDistinctUserRequests()-yhdistetylle listalle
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


# 1. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_merge = """        val existingCached = loadCachedShifts(context).orEmpty()
        val kept = mutableListOf<WorkShift>()
        for (sh in existingCached) {
            if (!sh.isAllDayLeave) {
                val touchesFetched = YearMonth.from(sh.start) in fetchedMonths ||
                    YearMonth.from(sh.end) in fetchedMonths
                if (!touchesFetched) kept.add(sh)
            } else {"""

    new_merge = """        val existingCached = loadCachedShifts(context).orEmpty()
        val newWorkKeys = HashSet<String>(newShifts.size)
        for (sh in newShifts) {
            if (!sh.isAllDayLeave) {
                newWorkKeys.add("${sh.start}|${sh.end}|${sh.title}")
            }
        }
        val kept = mutableListOf<WorkShift>()
        for (sh in existingCached) {
            if (!sh.isAllDayLeave) {
                val startsInFetched = YearMonth.from(sh.start) in fetchedMonths
                val dupInNew = "${sh.start}|${sh.end}|${sh.title}" in newWorkKeys
                if (!startsInFetched && !dupInNew) kept.add(sh)
            } else {"""

    if "val startsInFetched = YearMonth.from(sh.start) in fetchedMonths" not in text and old_merge in text:
        text = text.replace(old_merge, new_merge, 1)

    old_cache_store = """        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
            }
        }"""

    new_cache_store = """        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
                if (loadedModMs > 0L) {
                    cachedShiftsModMs = loadedModMs
                    cachedShiftsFileLen = loadedFileLen
                }
            }
        }"""

    if "if (loadedModMs > 0L) {\n                    cachedShiftsModMs = loadedModMs" not in text and old_cache_store in text:
        text = text.replace(old_cache_store, new_cache_store, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: yövuoron säilytys kuukauden vaihteessa + loadCachedShifts-aikaleimapäivitys")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 2. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.os.Looper")

    old_receiver = """            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            showReminderNotificationInternal(context, title, timeStr, isEnding, targetTimeMs = targetTimeMs)

            val appCtx = context.applicationContext
            if (!DemoModeHelper.isDemoEnabled(appCtx)) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        withTimeoutOrNull(7_000L) {
                            BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }"""

    new_receiver = """            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            showReminderNotificationInternal(
                context = context,
                shiftTitle = title,
                timeStr = timeStr,
                isEnding = isEnding,
                rescheduleNext = false,
                targetTimeMs = targetTimeMs
            )

            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                    if (!DemoModeHelper.isDemoEnabled(appCtx)) {
                        withTimeoutOrNull(7_000L) {
                            BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                        }
                    }
                } finally {
                    pendingResult.finish()
                }
            }"""

    if "rescheduleNext = false,\n                targetTimeMs = targetTimeMs" not in text and old_receiver in text:
        text = text.replace(old_receiver, new_receiver, 1)

    old_internal_top = """        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true,
            targetTimeMs: Long = 0L
        ) {
            if (!canPostNotifications(context)) {
                if (!isTest && rescheduleNext) {
                    CalendarSyncHelper.scheduleShiftReminders(context)
                }
                return
            }"""

    new_internal_top = """        private fun rescheduleRemindersAsyncSafe(context: Context) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                AppCoroutines.launchIo {
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                }
            } else {
                try {
                    CalendarSyncHelper.scheduleShiftReminders(appCtx)
                } catch (_: Exception) {
                }
            }
        }

        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true,
            targetTimeMs: Long = 0L
        ) {
            if (!canPostNotifications(context)) {
                if (!isTest && rescheduleNext) {
                    rescheduleRemindersAsyncSafe(context)
                }
                return
            }"""

    if "private fun rescheduleRemindersAsyncSafe(" not in text and old_internal_top in text:
        text = text.replace(old_internal_top, new_internal_top, 1)

    old_internal_post = """            if (!isTest && rescheduleNext) {
                CalendarSyncHelper.scheduleShiftReminders(context)
            }

            val fallbackChipText = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }

            postStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_lock_idle_alarm,
                contentTitle = contentTitle,
                subtitleText = shiftTitle,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs
            )"""

    new_internal_post = """            val fallbackChipText = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }

            postStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_lock_idle_alarm,
                contentTitle = contentTitle,
                subtitleText = shiftTitle,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs
            )

            if (!isTest && rescheduleNext) {
                rescheduleRemindersAsyncSafe(context)
            }"""

    if old_internal_post in text:
        text = text.replace(old_internal_post, new_internal_post, 1)

    old_bg_req = """        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
        }"""

    new_bg_req = """        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
            val nowBulMs = System.currentTimeMillis()
            val lastBulMs = prefs.getLong("last_bg_bulletins_sync_ms", 0L)
            if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
                try {
                    val fetchedBuls = NumeronApiClient.fetchBulletins(appContext)
                    if (fetchedBuls != null) {
                        prefs.edit().putLong("last_bg_bulletins_sync_ms", nowBulMs).apply()
                    }
                } catch (_: Exception) {
                }
            }
        }"""

    if '"last_bg_bulletins_sync_ms"' not in text and old_bg_req in text:
        text = text.replace(old_bg_req, new_bg_req, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: hälytysajastus pois pääsäikeestä + harva taustatiedotehaku (12 h)")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 3. NativeRequestsView.kt
def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_comp = """        private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    }"""
    new_comp = """        private val FMT_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }"""
    if "private val FMT_TIME: DateTimeFormatter" not in text and old_comp in text:
        text = text.replace(old_comp, new_comp, 1)

    old_parse_dates = """            var dateFrom = try {
                LocalDate.parse(activeState.dateFromText, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            } catch (_: Exception) {
                preselectedDate ?: LocalDate.now()
            }
            var dateTo = try {
                LocalDate.parse(activeState.dateToText, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            } catch (_: Exception) {
                dateFrom
            }"""

    new_parse_dates = """            var dateFrom = try {
                LocalDate.parse(activeState.dateFromText, FMT_DATE)
            } catch (_: Exception) {
                preselectedDate ?: LocalDate.now()
            }
            var dateTo = try {
                LocalDate.parse(activeState.dateToText, FMT_DATE)
            } catch (_: Exception) {
                dateFrom
            }"""
    if old_parse_dates in text:
        text = text.replace(old_parse_dates, new_parse_dates, 1)

    old_inline_fmts = """            val fmtDmy = DateTimeFormatter.ofPattern("dd.MM.yyyy")
            val fmtHm = DateTimeFormatter.ofPattern("HH:mm")"""
    new_inline_fmts = """            val fmtDmy = FMT_DATE
            val fmtHm = FMT_TIME"""
    if old_inline_fmts in text:
        text = text.replace(old_inline_fmts, new_inline_fmts, 1)

    old_save_check = """            btnSave.setOnClickListener {
                if (!isEdit) {
                    val blockMsg = getNewRequestBlockReason(dateFrom, en)
                    if (blockMsg != null) {
                        Toast.makeText(context, blockMsg, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                }"""

    new_save_check = """            btnSave.setOnClickListener {
                val effectiveEnd = if (activeState.isOneDayOnly) dateFrom else dateTo
                if (effectiveEnd.isBefore(dateFrom)) {
                    val orderErr = if (en) "End date cannot be before start date" else "Loppupäivä ei voi olla ennen alkupäivää"
                    UiStyleHelper.performStampErrorHaptic(context)
                    txtErr.text = orderErr
                    txtErr.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                if (!isEdit) {
                    var blockMsg = getNewRequestBlockReason(dateFrom, en)
                    if (blockMsg == null && effectiveEnd.isAfter(dateFrom)) {
                        var cursor = dateFrom.plusDays(1)
                        var guardDays = 0
                        while (!cursor.isAfter(effectiveEnd) && guardDays < 366) {
                            blockMsg = getNewRequestBlockReason(cursor, en)
                            if (blockMsg != null) break
                            cursor = cursor.plusDays(1)
                            guardDays++
                        }
                        if (blockMsg == null) {
                            blockMsg = getNewRequestBlockReason(effectiveEnd, en)
                        }
                    }
                    if (blockMsg != null) {
                        Toast.makeText(context, blockMsg, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                }"""

    if "val effectiveEnd = if (activeState.isOneDayOnly) dateFrom else dateTo" not in text and old_save_check in text:
        text = text.replace(old_save_check, new_save_check, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: monipäiväisen toiveen koko välin esto + staattiset DateTimeFormatterit")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 4. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wv = """    @SuppressLint("SetJavaScriptEnabled")
    private fun startHiddenStampingWebView(baseUrl: String, wantIn: Boolean, targetText: String) {
        destroyHiddenWebView()
        val en = DemoModeHelper.isEnglish(this)"""

    new_wv = """    @SuppressLint("SetJavaScriptEnabled")
    private fun startHiddenStampingWebView(baseUrl: String, wantIn: Boolean, targetText: String) {
        destroyHiddenWebView()
        scheduleTimeout(25_000L)
        val en = DemoModeHelper.isEnglish(this)"""

    if "destroyHiddenWebView()\n        scheduleTimeout(25_000L)" not in text and old_wv in text:
        text = text.replace(old_wv, new_wv, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: WebView-varapolku nollaa aikakatkaisun 25 sekuntiin")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


# 5. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_disable = """            fun checkSyncDisableAndFinish() {
                if (initialSyncCalendar && !newSyncCalendar) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        val targetCalId = selectedCal?.id ?: CalendarSyncHelper.getTargetCalendarId(appCtx)
                        val futureCount = if (targetCalId != null) {
                            CalendarSyncHelper.countFutureSyncedEvents(appCtx, targetCalId)
                        } else {
                            0
                        }
                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext
                            if (targetCalId != null && futureCount > 0) {
                                showConfirmSheet(
                                    header = if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                    message = if (en) {
                                        "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    } else {
                                        "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?"
                                    },
                                    positiveLabel = if (en) "Delete events" else "Poista merkinnät",
                                    negativeLabel = if (en) "Keep in calendar" else "Jätä kalenteriin",
                                    positiveDanger = true,
                                    onPositive = {
                                        AppCoroutines.launchIo {
                                            CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)
                                            withContext(Dispatchers.Main) {
                                                val curAct = context as? Activity
                                                if (curAct == null || (!curAct.isFinishing && !curAct.isDestroyed)) {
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

    new_disable = """            fun checkSyncDisableAndFinish() {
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
                                showConfirmSheet(
                                    header = if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                    message = if (en) {
                                        "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    } else {
                                        "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?"
                                    },
                                    positiveLabel = if (en) "Delete events" else "Poista merkinnät",
                                    negativeLabel = if (en) "Keep in calendar" else "Jätä kalenteriin",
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

    if "val (targetCalId, futureCount) = try {" not in text and old_disable in text:
        text = text.replace(old_disable, new_disable, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: try/catch-suojaus checkSyncDisableAndFinish-polkuun")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 6. BackgroundAuthHelper.kt
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fetch = """    suspend fun fetchAuthenticatedPages(context: Context, urls: List<String>): List<String>? = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyList()
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null

        fun readCookiesFromManager(): Map<String, String> {
            return SessionCookieStore.getCookieMap(context, baseUrl)
        }

        fun persistUpdatedCookies(updated: Map<String, String>, original: Map<String, String>) = synchronized(cookieSyncLock) {
            if (updated == original) return
            val merged = SessionCookieStore.getCookieMap(context, baseUrl).toMutableMap()
            var changed = false
            for ((k, v) in updated) {
                if (original[k] != v && merged[k] != v) {
                    merged[k] = v
                    changed = true
                }
            }
            for (k in original.keys) {
                if (k !in updated && merged.remove(k) != null) {
                    changed = true
                }
            }
            if (changed) {
                SessionCookieStore.replaceAll(context, baseUrl, merged)
            }
        }

        fun isUnauthenticatedResponse(res: HttpResult?): Boolean {
            return res == null ||
                res.statusCode == 401 ||
                res.statusCode == 403 ||
                res.finalUrl.contains("/Login", ignoreCase = true) ||
                res.body.contains("id=\\"LoginForm\\"", ignoreCase = true)
        }

        suspend fun fetchAllParallel(baseCookies: Map<String, String>): List<HttpResult?> = coroutineScope {
            urls.map { targetUrl ->
                async(Dispatchers.IO) {
                    val localStore = LinkedHashMap(baseCookies)
                    val res = executeRequest(targetUrl, "GET", localStore)
                    if (res != null) {
                        persistUpdatedCookies(localStore, baseCookies)
                    }
                    res
                }
            }.awaitAll()
        }

        var cookies = readCookiesFromManager()
        if (cookies.isEmpty()) {
            if (!ensureAuthenticatedSession(context)) return@withContext null
            cookies = readCookiesFromManager()
        }

        var responses = fetchAllParallel(cookies)
        if (responses.any(::isUnauthenticatedResponse)) {
            if (!ensureAuthenticatedSession(context, forceRefresh = true)) return@withContext null
            cookies = readCookiesFromManager()
            responses = fetchAllParallel(cookies)
        }

        val bodies = ArrayList<String>(responses.size)
        for (res in responses) {
            if (res == null || res.statusCode !in 200..299 || isUnauthenticatedResponse(res)) {
                return@withContext null
            }
            NumeronApiClient.extractAndSaveMaxSessionTime(context, res.body)
            bodies.add(res.body)
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong("last_valid_session_ms", System.currentTimeMillis())
            .apply()

        bodies
    }"""

    new_fetch = """    suspend fun fetchAuthenticatedPagesAllowPartial(
        context: Context,
        urls: List<String>
    ): List<String?>? = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyList()
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null

        fun readCookiesFromManager(): Map<String, String> {
            return SessionCookieStore.getCookieMap(context, baseUrl)
        }

        fun persistUpdatedCookies(updated: Map<String, String>, original: Map<String, String>) = synchronized(cookieSyncLock) {
            if (updated == original) return
            val merged = SessionCookieStore.getCookieMap(context, baseUrl).toMutableMap()
            var changed = false
            for ((k, v) in updated) {
                if (original[k] != v && merged[k] != v) {
                    merged[k] = v
                    changed = true
                }
            }
            for (k in original.keys) {
                if (k !in updated && merged.remove(k) != null) {
                    changed = true
                }
            }
            if (changed) {
                SessionCookieStore.replaceAll(context, baseUrl, merged)
            }
        }

        fun isUnauthenticatedResponse(res: HttpResult?): Boolean {
            return res == null ||
                res.statusCode == 401 ||
                res.statusCode == 403 ||
                res.finalUrl.contains("/Login", ignoreCase = true) ||
                res.body.contains("id=\\"LoginForm\\"", ignoreCase = true)
        }

        suspend fun fetchAllParallel(baseCookies: Map<String, String>): List<HttpResult?> = coroutineScope {
            urls.map { targetUrl ->
                async(Dispatchers.IO) {
                    val localStore = LinkedHashMap(baseCookies)
                    val res = executeRequest(targetUrl, "GET", localStore)
                    if (res != null) {
                        persistUpdatedCookies(localStore, baseCookies)
                    }
                    res
                }
            }.awaitAll()
        }

        var cookies = readCookiesFromManager()
        if (cookies.isEmpty()) {
            if (!ensureAuthenticatedSession(context)) return@withContext null
            cookies = readCookiesFromManager()
        }

        var responses = fetchAllParallel(cookies)
        if (responses.any(::isUnauthenticatedResponse)) {
            if (!ensureAuthenticatedSession(context, forceRefresh = true)) return@withContext null
            cookies = readCookiesFromManager()
            responses = fetchAllParallel(cookies)
        }

        val bodies = ArrayList<String?>(responses.size)
        var okCount = 0
        for (res in responses) {
            if (res != null && res.statusCode in 200..299 && !isUnauthenticatedResponse(res)) {
                NumeronApiClient.extractAndSaveMaxSessionTime(context, res.body)
                bodies.add(res.body)
                okCount++
            } else {
                bodies.add(null)
            }
        }
        if (okCount == 0) {
            return@withContext null
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong("last_valid_session_ms", System.currentTimeMillis())
            .apply()

        bodies
    }

    suspend fun fetchAuthenticatedPages(context: Context, urls: List<String>): List<String>? {
        val partial = fetchAuthenticatedPagesAllowPartial(context, urls) ?: return null
        if (partial.any { it == null }) return null
        return partial.filterNotNull()
    }"""

    if "suspend fun fetchAuthenticatedPagesAllowPartial(" not in text and old_fetch in text:
        text = text.replace(old_fetch, new_fetch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: lisätty fetchAuthenticatedPagesAllowPartial()")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 7. ShiftSyncCoordinator.kt
def patch_shift_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sync = """        val pages = BackgroundAuthHelper.fetchAuthenticatedPages(context, urls)
        if (pages == null || pages.size < targetMonths.size) {
            return@withContext null
        }

        val fetchedMonths = LinkedHashSet<YearMonth>(targetMonths)
        val circleDates = mutableSetOf<LocalDate>()
        val rawShifts = mutableListOf<WorkShift>()

        for (i in targetMonths.indices) {
            val doc = Jsoup.parse(pages[i])
            val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
            if (displayData != null) {
                NumeronApiClient.saveMonthDisplayCache(context, displayData)
                val isNearMonth = i <= NORMAL_MONTHS_AHEAD
                if (isNearMonth || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                    PeriodBalanceManager.recordMonthSnapshot(context, displayData)
                }
                displayData.days.values.forEach { day ->
                    if (day.hasCommentCircle) circleDates.add(day.date)
                }
            } else {
                circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
            }

            val parsed = NumeronParser.parseCalendarDoc(doc) ?: return@withContext null
            rawShifts.addAll(parsed)
        }

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma, haetaan +1 lisäkuukausi
        // jotta kuukausirajan ylittävä loma tallentuu kalenteriin kerralla täytenä.
        val lastYm = targetMonths.last()"""

    new_sync = """        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
        if (pages == null || pages.size < targetMonths.size) {
            return@withContext null
        }

        val fetchedMonths = LinkedHashSet<YearMonth>(targetMonths.size)
        val circleDates = mutableSetOf<LocalDate>()
        val rawShifts = mutableListOf<WorkShift>()
        var allExtendedSucceeded = includeExtendedLeaves

        for (i in targetMonths.indices) {
            val isNearMonth = i <= NORMAL_MONTHS_AHEAD
            val pageHtml = pages[i]
            if (pageHtml == null) {
                if (isNearMonth) return@withContext null
                allExtendedSucceeded = false
                continue
            }
            val doc = Jsoup.parse(pageHtml)
            val parsed = NumeronParser.parseCalendarDoc(doc)
            if (parsed == null) {
                if (isNearMonth) return@withContext null
                allExtendedSucceeded = false
                continue
            }
            val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
            if (displayData != null) {
                NumeronApiClient.saveMonthDisplayCache(context, displayData)
                if (isNearMonth || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                    PeriodBalanceManager.recordMonthSnapshot(context, displayData)
                }
                displayData.days.values.forEach { day ->
                    if (day.hasCommentCircle) circleDates.add(day.date)
                }
            } else {
                circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
            }

            fetchedMonths.add(targetMonths[i])
            rawShifts.addAll(parsed)
        }

        if (fetchedMonths.isEmpty()) return@withContext null

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma, haetaan +1 lisäkuukausi
        // jotta kuukausirajan ylittävä loma tallentuu kalenteriin kerralla täytenä.
        val lastYm = fetchedMonths.last()"""

    if "fetchAuthenticatedPagesAllowPartial" not in text and old_sync in text:
        text = text.replace(old_sync, new_sync, 1)

    old_ext_flag = """        if (includeExtendedLeaves) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, System.currentTimeMillis())
                .apply()
        }

        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths,
            extendedIncluded = includeExtendedLeaves
        )"""

    new_ext_flag = """        if (includeExtendedLeaves && allExtendedSucceeded) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, System.currentTimeMillis())
                .apply()
        }

        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths,
            extendedIncluded = allExtendedSucceeded
        )"""

    if "if (includeExtendedLeaves && allExtendedSucceeded)" not in text and old_ext_flag in text:
        text = text.replace(old_ext_flag, new_ext_flag, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSyncCoordinator.kt: osittaisen laajennetun haun sieto")
        return True
    print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
    return False


# 8. NativeBulletinsSheet.kt
def patch_native_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.security.MessageDigest")

    old_fp = """    fun bulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = item.htmlBody.trim()
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return "$d|$t|${b.hashCode()}"
    }"""

    new_fp = """    private fun legacyBulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = item.htmlBody.trim()
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return "$d|$t|${b.hashCode()}"
    }

    fun bulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = formatBulletinPreview(item.htmlBody)
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$d\\n$t\\n$b".toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(19).append("v2:")
            for (i in 0 until 8) {
                val v = digest[i].toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            sb.toString()
        } catch (_: Exception) {
            legacyBulletinFingerprint(item)
        }
    }"""

    if "private fun legacyBulletinFingerprint(" not in text and old_fp in text:
        text = text.replace(old_fp, new_fp, 1)

    old_filter = """        return items.filterNot { item ->
            val fp = bulletinFingerprint(item)
            fp.isNotEmpty() && fp in hidden
        }"""

    new_filter = """        return items.filterNot { item ->
            val fp = bulletinFingerprint(item)
            val legacy = legacyBulletinFingerprint(item)
            (fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)
        }"""

    if "val legacy = legacyBulletinFingerprint(item)" not in text and old_filter in text:
        text = text.replace(old_filter, new_filter, 1)

    old_prune = "        val activeFps = liveItems.mapTo(HashSet()) { bulletinFingerprint(it) }"
    new_prune = """        val activeFps = HashSet<String>(liveItems.size * 2)
        for (item in liveItems) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty()) activeFps.add(fp)
            val legacy = legacyBulletinFingerprint(item)
            if (legacy.isNotEmpty()) activeFps.add(legacy)
        }"""
    if old_prune in text:
        text = text.replace(old_prune, new_prune, 1)

    old_unread = """        return seen != fp"""
    new_unread = """        val legacy = legacyBulletinFingerprint(item)
        return seen != fp && (legacy.isEmpty() || seen != legacy)"""
    if "return seen != fp && (legacy.isEmpty()" not in text and old_unread in text:
        text = text.replace(old_unread, new_unread, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt: vakaa SHA-256-tunniste piilotukselle ja luetulle tilalle")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


# 9. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fetch_seq = """            loadBulletinsAsync(forceNetwork = forceNetwork, epoch = epoch)
            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)
            if (SessionCookieStore.sessionEpoch != epoch) return@launch"""

    new_fetch_seq = """            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)
            if (SessionCookieStore.sessionEpoch != epoch) return@launch
            loadBulletinsAsync(forceNetwork = forceNetwork, epoch = epoch)"""

    if old_fetch_seq in text:
        text = text.replace(old_fetch_seq, new_fetch_seq, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: tiedotehaku käynnistetään vasta fetchStampingState-haun jälkeen")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 10. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = "    private var isSyncingCalendarFromShifts: Boolean = false"
    new_field = (
        "    @Volatile\n"
        "    private var isSyncingCalendarFromShifts: Boolean = false\n"
        "    private var calendarSyncJob: Job? = null"
    )
    if "private var calendarSyncJob: Job? = null" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    old_launch = """                        isSyncingCalendarFromShifts = true
                        scope.launch(Dispatchers.IO) {"""
    new_launch = """                        isSyncingCalendarFromShifts = true
                        calendarSyncJob = scope.launch(Dispatchers.IO) {"""
    if "calendarSyncJob = scope.launch(Dispatchers.IO)" not in text and old_launch in text:
        text = text.replace(old_launch, new_launch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: @Volatile isSyncingCalendarFromShifts + calendarSyncJob-viite")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 11. NumeronCacheStore.kt & ShiftRequestsHelper.kt
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ver = """    @Volatile
    var requestDeadlinesVersion: Long = 0L
        private set"""
    new_ver = """    @Volatile
    var requestDeadlinesVersion: Long = 0L
        private set
    @Volatile
    var requestsCacheVersion: Long = 0L
        private set"""
    if "var requestsCacheVersion: Long" not in text and old_ver in text:
        text = text.replace(old_ver, new_ver, 1)

    old_clear = """        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
        }"""
    new_clear = """        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
            requestsCacheVersion++
        }"""
    if "cachedRequestsByFilter.clear()\n            requestsCacheVersion++" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    old_save = """            } else {
                cachedRequestsByFilter.remove(safe)
            }
        }
    }"""
    new_save = """            } else {
                cachedRequestsByFilter.remove(safe)
            }
            requestsCacheVersion++
        }
    }"""
    if "cachedRequestsByFilter.remove(safe)\n            }\n            requestsCacheVersion++" not in text and old_save in text:
        text = text.replace(old_save, new_save, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: lisätty requestsCacheVersion")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_body = """object ShiftRequestsHelper {

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        try {
            NumeronApiClient.loadCachedRequests(context, "active")
            NumeronApiClient.loadCachedRequests(context, "old")
        } catch (_: Exception) {
        }
    }

    fun loadDistinctUserRequests(context: Context): List<PersonRequestItem> {
        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.generateDemoRequests(context)
        return try {
            (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +
                NumeronApiClient.loadCachedRequests(context, "old").orEmpty())
                .distinctBy { it.id.toString().trim() }
        } catch (_: Exception) {
            emptyList()
        }
    }"""

    new_body = """object ShiftRequestsHelper {

    private val distinctCacheLock = Any()
    @Volatile
    private var cachedDistinctVersion: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctTimestamp: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctList: List<PersonRequestItem>? = null

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        loadDistinctUserRequests(context)
    }

    fun loadDistinctUserRequests(context: Context): List<PersonRequestItem> {
        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.generateDemoRequests(context)
        return try {
            val ver = NumeronCacheStore.requestsCacheVersion
            val ts = getRequestsCacheTimestamp(context)
            val mem = cachedDistinctList
            if (mem != null && ver == cachedDistinctVersion && ts == cachedDistinctTimestamp) {
                return mem
            }
            val built = (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +
                NumeronApiClient.loadCachedRequests(context, "old").orEmpty())
                .distinctBy { it.id.toString().trim() }
            synchronized(distinctCacheLock) {
                cachedDistinctList = built
                cachedDistinctVersion = ver
                cachedDistinctTimestamp = ts
            }
            built
        } catch (_: Exception) {
            emptyList()
        }
    }"""

    if "private val distinctCacheLock = Any()" not in text and old_body in text:
        text = text.replace(old_body, new_body, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt: yhdistetyn toivelistan muistivälimuisti")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("ShiftSyncCoordinator.kt", patch_shift_sync_coordinator),
        ("NativeBulletinsSheet.kt", patch_native_bulletins_sheet),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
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
