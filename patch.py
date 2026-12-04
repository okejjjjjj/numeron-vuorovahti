#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti korjaus- ja suorituskykypatch (patch.py)
# - NumeronApiClient.kt:
#   * submitRequestForm: ei enää kuittaa vanhentunutta 302-/Login-istuntoa onnistuneeksi
#   * saveEditedOrMissingStamp & deleteStamp: isSessionExpiredResponse-tarkistukset,
#     puuttuva token.isBlank()-tarkistus deleteStampiin sekä yhteinen isErrorAlertMessage()
#   * fetchRequests: päivittää NumeronCacheStoren muistivälimuistin samalla tallennuksella
# - NumeronCacheStore.kt:
#   * Lisää suodatinkohtaisen muistivälimuistin toiveille (modMs + fileLen) sekä clearMemoryCaches()
# - DemoModeHelper.kt, SettingsDialogHelper.kt & SettingsSystemHelper.kt:
#   * clearDemoDataOnExit tyhjentää myös NumeronCacheStoren muistivälimuistit ja ajaa onCleared-callbackin
#     pääsäikeessä vasta siivouksen valmistuttua (ei kilpailutilannetta uuden synkan / UI-latauksen kanssa)
#   * SettingsSystemHelper.wipeLocalAppData tyhjentää myös NumeronCacheStoren muistivälimuistit
# - ShiftReminderReceiver.kt:
#   * Ajastettu BackgroundSyncWorker ("scheduled_sync"-tagi) ketjuttaa seuraavan synkan
#     ExistingWorkPolicy.APPEND_OR_REPLACE -politiikalla peruuttamatta omaa käynnissä olevaa työtään
#   * Lopullinen virheluovutus ajastetussa workerissa palauttaa Result.success(), jottei ketjun
#     seuraavan päivän synkka peruunnu
# - ShiftRequestsHelper.kt & MainActivity.kt:
#   * Lisää ShiftRequestsHelper.preload(context) ja kutsuu sitä MainActivity.onCreate-IO-lohkossa,
#     jotta kalenteriruudukko lukee toiveet muistista ilman levylukua pääsäikeessä
# - ScheduleShareHelper.kt:
#   * Siirtää shareAsPng()-bittikartan piirron ja PNG-pakkauksen taustasäikeeseen (AppCoroutines.launchIo)
#     ja estää kaksoisajon isRenderingPng-lipulla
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


# 1. NumeronCacheStore.kt
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fields = """    private val cacheIoLock = Any()
    @Volatile
    private var cachedStampingModMs: Long = -1L
    @Volatile
    private var cachedStampingState: StampingPageState? = null"""

    new_fields = """    private data class CachedRequestsEntry(
        val modMs: Long,
        val fileLen: Long,
        val items: List<PersonRequestItem>
    )

    private val cacheIoLock = Any()
    private val requestsMemLock = Any()
    private val cachedRequestsByFilter = HashMap<String, CachedRequestsEntry>()
    @Volatile
    private var cachedStampingModMs: Long = -1L
    @Volatile
    private var cachedStampingState: StampingPageState? = null

    fun clearMemoryCaches() {
        cachedStampingState = null
        cachedStampingModMs = -1L
        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
        }
    }"""

    if "fun clearMemoryCaches()" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_req_cache = """    fun saveCachedRequestsJson(context: Context, filter: String, json: String) {
        writeFileAtomically(requestsCacheFile(context, filter), json)
    }

    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? {
        return try {
            val file = requestsCacheFile(context, filter)
            if (!file.exists()) return null
            NumeronApiClient.parseRequestsJson(context, file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }"""

    new_req_cache = """    fun saveCachedRequestsJson(
        context: Context,
        filter: String,
        json: String,
        parsedItems: List<PersonRequestItem>? = null
    ) {
        val safe = ShiftDomainUtils.normalizeRequestFilter(filter)
        val file = requestsCacheFile(context, safe)
        writeFileAtomically(file, json)
        synchronized(requestsMemLock) {
            if (parsedItems != null) {
                cachedRequestsByFilter[safe] = CachedRequestsEntry(
                    modMs = file.lastModified(),
                    fileLen = file.length(),
                    items = parsedItems.toList()
                )
            } else {
                cachedRequestsByFilter.remove(safe)
            }
        }
    }

    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? {
        return try {
            val safe = ShiftDomainUtils.normalizeRequestFilter(filter)
            val file = requestsCacheFile(context, safe)
            if (!file.exists()) {
                synchronized(requestsMemLock) {
                    cachedRequestsByFilter.remove(safe)
                }
                return null
            }
            val modMs = file.lastModified()
            val fileLen = file.length()
            synchronized(requestsMemLock) {
                cachedRequestsByFilter[safe]?.let { mem ->
                    if (modMs > 0L && mem.modMs == modMs && mem.fileLen == fileLen) {
                        return mem.items
                    }
                }
            }
            val parsed = NumeronApiClient.parseRequestsJson(context, file.readText(Charsets.UTF_8))
            if (parsed != null) {
                synchronized(requestsMemLock) {
                    cachedRequestsByFilter[safe] = CachedRequestsEntry(modMs, fileLen, parsed)
                }
            }
            parsed
        } catch (_: Exception) {
            null
        }
    }"""

    if "private val requestsMemLock" in text and old_req_cache in text:
        text = text.replace(old_req_cache, new_req_cache, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: toiveiden muistivälimuisti ja clearMemoryCaches()")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 2. NumeronApiClient.kt
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 2a. Yhteinen isErrorAlertMessage()-apufunktio
    old_is_session = """    private fun isSessionExpiredResponse(resp: SimpleHttpResponse?): Boolean {
        if (resp == null) return false
        if (resp.statusCode == 401 || resp.statusCode == 403) return true
        if (resp.statusCode in 300..399 && resp.location.contains("/Login", ignoreCase = true)) return true
        if (resp.body.contains("id=\\"LoginForm\\"", ignoreCase = true)) return true
        return false
    }"""

    new_is_session = """    private fun isSessionExpiredResponse(resp: SimpleHttpResponse?): Boolean {
        if (resp == null) return false
        if (resp.statusCode == 401 || resp.statusCode == 403) return true
        if (resp.statusCode in 300..399 && resp.location.contains("/Login", ignoreCase = true)) return true
        if (resp.body.contains("id=\\"LoginForm\\"", ignoreCase = true)) return true
        return false
    }

    private fun isErrorAlertMessage(msg: String?): Boolean {
        if (msg.isNullOrBlank()) return false
        return msg.contains("virhe", ignoreCase = true) ||
            msg.contains("ei voi", ignoreCase = true) ||
            msg.contains("epäonnistui", ignoreCase = true) ||
            msg.contains("error", ignoreCase = true) ||
            msg.contains("cannot", ignoreCase = true) ||
            msg.contains("failed", ignoreCase = true)
    }"""

    if "private fun isErrorAlertMessage(" not in text and old_is_session in text:
        text = text.replace(old_is_session, new_is_session, 1)

    # 2b. saveEditedOrMissingStamp: isSessionExpiredResponse(valResp & saveResp) + isErrorAlertMessage
    old_save_val = """        val valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateUrl,
            body = validateBody,
            accept = "application/json, text/javascript, */*; q=0.01"
        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Validation failed" else "Leimauksen tarkistus epäonnistui")

        val trimmedVal = valResp.body.trim()"""

    new_save_val = """        val valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateUrl,
            body = validateBody,
            accept = "application/json, text/javascript, */*; q=0.01"
        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Validation failed" else "Leimauksen tarkistus epäonnistui")
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        val trimmedVal = valResp.body.trim()"""

    if old_save_val in text:
        text = text.replace(old_save_val, new_save_val, 1)

    old_save_post = """        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(if (en) "Could not save stamp" else "Leimauksen tallennus epäonnistui")
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (!alertMsg.isNullOrBlank() &&
            (alertMsg.contains("virhe", true) || alertMsg.contains("ei voi", true) || alertMsg.contains("error", true) || alertMsg.contains("cannot", true))
        ) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg)
        }"""

    new_save_post = """        if (isSessionExpiredResponse(saveResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }
        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(if (en) "Could not save stamp" else "Leimauksen tallennus epäonnistui")
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }"""

    if old_save_post in text:
        text = text.replace(old_save_post, new_save_post, 1)

    # 2c. deleteStamp: token.isBlank(), isSessionExpiredResponse(valResp & delResp) ja isErrorAlertMessage
    old_del_token = """        val token = freshState.verificationToken
        val validateDelUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/ValidateStampDelete")"""

    new_del_token = """        val token = freshState.verificationToken
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(if (en) "Security token missing" else "Turvatunniste puuttuu")
        }
        val validateDelUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/ValidateStampDelete")"""

    if old_del_token in text:
        text = text.replace(old_del_token, new_del_token, 1)

    old_del_val = """        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Delete validation failed" else "Poiston tarkistus epäonnistui")

        val trimmedVal = valResp.body.trim()"""

    new_del_val = """        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Delete validation failed" else "Poiston tarkistus epäonnistui")
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        val trimmedVal = valResp.body.trim()"""

    if old_del_val in text:
        text = text.replace(old_del_val, new_del_val, 1)

    old_del_post = """        if (delResp == null || delResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(if (en) "Could not delete stamp" else "Leimauksen poisto epäonnistui")
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        StampSubmitResult.Success(updated, "", alertMsg.orEmpty())"""

    new_del_post = """        if (isSessionExpiredResponse(delResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }
        if (delResp == null || delResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(if (en) "Could not delete stamp" else "Leimauksen poisto epäonnistui")
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }
        StampSubmitResult.Success(updated, "", alertMsg.orEmpty())"""

    if old_del_post in text:
        text = text.replace(old_del_post, new_del_post, 1)

    # 2d. submitRequestForm: ei kuittaa vanhentunutta 302-/Login-vastausta onnistuneeksi
    old_req_submit = """        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                val refreshedForm = fetchRequestFormState(
                    context = context,
                    requestId = formState.rowId.takeIf { it > 0 }
                )
                val freshToken = refreshedForm?.hiddenFields?.get("__RequestVerificationToken")
                if (!freshToken.isNullOrBlank()) {
                    val retriedParams = params.map { (k, v) ->
                        if (k == "__RequestVerificationToken") k to freshToken else k to v
                    }
                    resp = executeAjaxPost(
                        context = context,
                        baseUrl = baseUrl,
                        urlString = postUrl,
                        body = formEncode(retriedParams),
                        accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                        refererPath = formState.actionUrl
                    )
                }
            }
        }

        if (resp == null) {
            return@withContext RequestSubmitResult.Failed(if (en) "Network error" else "Verkkovirhe")
        }

        if (resp.statusCode in 300..399) {
            return@withContext RequestSubmitResult.Success()
        }"""

    new_req_submit = """        if (isSessionExpiredResponse(resp)) {
            val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
            if (!reauthed) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val refreshedForm = fetchRequestFormState(
                context = context,
                requestId = formState.rowId.takeIf { it > 0 }
            )
            val freshToken = refreshedForm?.hiddenFields?.get("__RequestVerificationToken")
            if (freshToken.isNullOrBlank()) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val retriedParams = params.map { (k, v) ->
                if (k == "__RequestVerificationToken") k to freshToken else k to v
            }
            resp = executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = postUrl,
                body = formEncode(retriedParams),
                accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                refererPath = formState.actionUrl
            )
        }

        if (resp == null) {
            return@withContext RequestSubmitResult.Failed(if (en) "Network error" else "Verkkovirhe")
        }

        if (isSessionExpiredResponse(resp)) {
            return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        if (resp.statusCode in 300..399 && !resp.location.contains("/Login", ignoreCase = true)) {
            return@withContext RequestSubmitResult.Success()
        }"""

    if old_req_submit in text:
        text = text.replace(old_req_submit, new_req_submit, 1)

    # 2e. fetchRequests: välitä parsettu lista muistivälimuistiin
    old_save_req = "NumeronCacheStore.saveCachedRequestsJson(context, filter, json)"
    new_save_req = "NumeronCacheStore.saveCachedRequestsJson(context, filter, json, parsed)"
    if old_save_req in text:
        text = text.replace(old_save_req, new_save_req, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: istunnon vanhenemis- ja virhetarkistukset sekä pyyntövälimuistin päivitys")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 3. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.withContext")

    old_clear = """            try {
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
            onCleared?.invoke()"""

    new_clear = """            try {
                appCtx.cacheDir?.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            }
            try {
                NumeronCacheStore.clearMemoryCaches()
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
            if (onCleared != null) {
                withContext(Dispatchers.Main) {
                    onCleared.invoke()
                }
            }"""

    if "NumeronCacheStore.clearMemoryCaches()" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: clearMemoryCaches() ja onCleared pääsäikeessä vasta siivouksen jälkeen")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 4. SettingsSystemHelper.kt
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wipe = """        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }"""

    new_wipe = """        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()"""

    if "NumeronCacheStore.clearMemoryCaches()" not in text and old_wipe in text:
        text = text.replace(old_wipe, new_wipe, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: wipeLocalAppData tyhjentää NumeronCacheStoren muistivälimuistit")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 5. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_exit_demo = """                if (exitingDemo) {
                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        if (canAutoSync) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                    onSaved()
                    followUp?.invoke()
                } else {"""

    new_exit_demo = """                if (exitingDemo) {
                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        val hostAct = context as? Activity
                        val uiAlive = hostAct == null || (!hostAct.isFinishing && !hostAct.isDestroyed)
                        if (uiAlive) {
                            onSaved()
                            followUp?.invoke()
                        }
                        if (canAutoSync) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                } else {"""

    if old_exit_demo in text:
        text = text.replace(old_exit_demo, new_exit_demo, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: demosiivous suoritetaan loppuun ennen onSaved/followUp/synkkaa")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 6. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_consts = '        const val PREF_LIVE_PILL_ENABLED = "live_stamp_pill_enabled"'
    new_consts = (
        '        const val PREF_LIVE_PILL_ENABLED = "live_stamp_pill_enabled"\n'
        '        const val TAG_SCHEDULED_SYNC = "scheduled_sync"'
    )
    if "const val TAG_SCHEDULED_SYNC" not in text and old_consts in text:
        text = text.replace(old_consts, new_consts, 1)

    old_sched = """        fun ensureBackgroundSyncScheduled(context: Context, forceReplace: Boolean = false) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !trackRequests) {
                WorkManager.getInstance(context).cancelUniqueWork("NumeronVuorovahtiSync")
                prefs.edit().remove("next_calendar_sync_ms").apply()
                return
            }

            val nowMs = System.currentTimeMillis()
            val nextTargetMs = computeNextOfficeHourSyncMs(nowMs)
            val delayMs = (nextTargetMs - nowMs).coerceAtLeast(60_000L)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val syncRequest = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .build()

            val policy = if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP"""

    new_sched = """        fun ensureBackgroundSyncScheduled(
            context: Context,
            forceReplace: Boolean = false,
            fromScheduledWorker: Boolean = false
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !trackRequests) {
                WorkManager.getInstance(context).cancelUniqueWork("NumeronVuorovahtiSync")
                prefs.edit().remove("next_calendar_sync_ms").apply()
                return
            }

            val nowMs = System.currentTimeMillis()
            val nextTargetMs = computeNextOfficeHourSyncMs(nowMs)
            val delayMs = (nextTargetMs - nowMs).coerceAtLeast(60_000L)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val syncRequest = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .addTag(TAG_SCHEDULED_SYNC)
                .build()

            val policy = when {
                fromScheduledWorker -> ExistingWorkPolicy.APPEND_OR_REPLACE
                forceReplace -> ExistingWorkPolicy.REPLACE
                else -> ExistingWorkPolicy.KEEP
            }"""

    if "fromScheduledWorker: Boolean = false" not in text and old_sched in text:
        text = text.replace(old_sched, new_sched, 1)

    old_worker_blocked = """        if (BackgroundAuthHelper.isCredentialBlocked(appContext)) {
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext, forceReplace = true)
            return@withContext Result.success()
        }"""

    new_worker_blocked = """        val isScheduledSync = tags.contains(ShiftReminderReceiver.TAG_SCHEDULED_SYNC)

        if (BackgroundAuthHelper.isCredentialBlocked(appContext)) {
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                appContext,
                forceReplace = true,
                fromScheduledWorker = isScheduledSync
            )
            return@withContext Result.success()
        }"""

    if "val isScheduledSync = tags.contains(" not in text and old_worker_blocked in text:
        text = text.replace(old_worker_blocked, new_worker_blocked, 1)

    old_worker_end = """            ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext, forceReplace = true)
            Result.success()
        } else {
            if (runAttemptCount >= 3 || BackgroundAuthHelper.isCredentialBlocked(appContext)) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext, forceReplace = true)
                Result.failure()
            } else {
                Result.retry()
            }
        }"""

    new_worker_end = """            ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                appContext,
                forceReplace = true,
                fromScheduledWorker = isScheduledSync
            )
            Result.success()
        } else {
            if (runAttemptCount >= 3 || BackgroundAuthHelper.isCredentialBlocked(appContext)) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                    appContext,
                    forceReplace = true,
                    fromScheduledWorker = isScheduledSync
                )
                // Ajastetussa työssä palautetaan success, jottei WorkManager peruuta APPEND_OR_REPLACE-ketjun seuraavaa synkkaa
                if (isScheduledSync) Result.success() else Result.failure()
            } else {
                Result.retry()
            }
        }"""

    if "fromScheduledWorker = isScheduledSync" in text and old_worker_end in text:
        text = text.replace(old_worker_end, new_worker_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: APPEND_OR_REPLACE-ketjutus ajastetulle BackgroundSyncWorkerille")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 7. ShiftRequestsHelper.kt
def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_head = """object ShiftRequestsHelper {

    fun loadDistinctUserRequests(context: Context): List<PersonRequestItem> {"""

    new_head = """object ShiftRequestsHelper {

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        try {
            NumeronApiClient.loadCachedRequests(context, "active")
            NumeronApiClient.loadCachedRequests(context, "old")
        } catch (_: Exception) {
        }
    }

    fun loadDistinctUserRequests(context: Context): List<PersonRequestItem> {"""

    if "fun preload(context: Context)" not in text and old_head in text:
        text = text.replace(old_head, new_head, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt: lisätty preload() muistivälimuistin esilämmitykseen")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


# 8. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_preload = """        scope.launch(Dispatchers.IO) {
            SecureCredentialManager.getUsername(this@MainActivity)
            PeriodBalanceManager.preload(this@MainActivity)"""
    new_preload = """        scope.launch(Dispatchers.IO) {
            SecureCredentialManager.getUsername(this@MainActivity)
            PeriodBalanceManager.preload(this@MainActivity)
            ShiftRequestsHelper.preload(this@MainActivity)"""

    if "ShiftRequestsHelper.preload(this@MainActivity)" not in text and old_preload in text:
        text = text.replace(old_preload, new_preload, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: lisätty ShiftRequestsHelper.preload onCreate-IO-lohkoon")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 9. ScheduleShareHelper.kt
def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.app.Activity")
    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.withContext")

    old_const = "    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L"
    new_const = (
        "    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L\n"
        "    @Volatile\n"
        "    private var isRenderingPng: Boolean = false"
    )
    if "private var isRenderingPng: Boolean = false" not in text and old_const in text:
        text = text.replace(old_const, new_const, 1)

    old_share_png = """    fun shareAsPng(
        context: Context,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>
    ) {
        val en = DemoModeHelper.isEnglish(context)
        try {
            val bitmap = renderScheduleBitmap(context, title, startDate, endDate, allDayMap)
            val outDir = File(context.cacheDir, "shared_schedules").apply { mkdirs() }
            val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
            outDir.listFiles()?.forEach { old ->
                if (old.isFile && old.lastModified() < cutoffMs) {
                    old.delete()
                }
            }
            val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")
            try {
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                }
            } finally {
                bitmap.recycle()
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, if (en) "Share schedule image" else "Jaa vuorolistakuva").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                if (en) "Failed to create schedule image" else "Vuorolistakuvan luonti epäonnistui",
                Toast.LENGTH_SHORT
            ).show()
        }
    }"""

    new_share_png = """    fun shareAsPng(
        context: Context,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>
    ) {
        val en = DemoModeHelper.isEnglish(context)
        if (isRenderingPng) {
            Toast.makeText(
                context,
                if (en) "Creating image…" else "Luodaan kuvaa…",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        isRenderingPng = true
        val appCtx = context.applicationContext
        val dayMapSnapshot = allDayMap.toMap()

        AppCoroutines.launchIo {
            val uri = try {
                val bitmap = renderScheduleBitmap(appCtx, title, startDate, endDate, dayMapSnapshot)
                val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")
                try {
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bitmap.recycle()
                }
                FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", outFile)
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) {
                        return@withContext
                    }
                    if (uri == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            if (en) "Failed to create schedule image" else "Vuorolistakuvan luonti epäonnistui",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@withContext
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(
                        intent,
                        if (en) "Share schedule image" else "Jaa vuorolistakuva"
                    ).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (hostAct == null) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    (hostAct ?: appCtx).startActivity(chooser)
                } catch (_: Exception) {
                    Toast.makeText(
                        appCtx,
                        if (en) "Failed to create schedule image" else "Vuorolistakuvan luonti epäonnistui",
                        Toast.LENGTH_SHORT
                    ).show()
                } finally {
                    isRenderingPng = false
                }
            }
        }
    }"""

    if "AppCoroutines.launchIo {" not in text and old_share_png in text:
        text = text.replace(old_share_png, new_share_png, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt: PNG-renderöinti ja pakkaus taustasäikeeseen")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
        ("MainActivity.kt", patch_main_activity),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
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
