#!/usr/bin/env python3
# Numeron Vuorovahti - Puuttuvan ja muokattavan leimauksen lomakkeiden nopeutus & välimuisti (patch.py)
#
# 1. NumeronApiClient.kt:
#    - Poistaa turhan fetchStampingState()-tuplahaun fetchStampEditPanelState()-metodista
#      (leimauksen muokkaus avautuu nyt yhdellä AJAX-pyynnöllä kahden peräkkäisen haun sijaan)
#    - Lisää muisti- ja levyvälimuistin (vv_stamp_forgotten_template.json) puuttuvan leimauksen
#      pohjalle (syykoodit, oletussuunta, aikavälivihje) sekä 2 min muistivälimuistin avatuille
#      muokkauspaneeleille (stampId) ja syykoodihauille (GetForgottenStampPanelReasonCodes)
#    - Välimuistittaa viimeisimmän /WorktimeStamping-sivun CSRF-tokenin muistiin (5 min TTL, ei levylle)
#      ja käyttää sitä suoraan saveEditedOrMissingStamp()- ja deleteStamp()-kutsuissa automaattisella
#      token/istunto-uusinnalla
# 2. NativeStampFormSheet.kt:
#    - Puuttuva leimaus avautuu heti ilman latauspyörää muisti-/levyvälimuistista (tai currentState-pohjasta)
#      ja päivittää syykoodit sekä aikavälivihjeen hiljaisesti taustalla nollaamatta käyttäjän syötteitä
#    - Leimauksen muokkaus avautuu heti muistivälimuistista uudelleenavauksessa ja ensimmäisellä
#      kerralla puolet aiempaa nopeammin yhdellä verkkopyynnöllä
# 3. NativeStampView.kt & MainActivity.kt:
#    - Esilataa puuttuvan leimauksen pohjan levyltä käynnistyksessä ja esihakee tuoreen pohjan taustalla
#      käynnistyksessä sekä Leimaus-välilehdelle siirryttäessä
#    - Tyhjentää muokkauspaneelien muistivälimuistin manuaalisessa päivityksessä (swipe-refresh)
# 4. BackgroundAuthHelper.kt & DemoModeHelper.kt:
#    - Tyhjentää leimauslomakkeiden välimuistit istunnon nollauksessa ja demotilasta poistuttaessa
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


# 1. NumeronApiClient.kt
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import org.json.JSONArray")
    text = ensure_import_exact(text, "import java.io.File")

    old_consts = """    private const val PREFS_NAME = "NumeronPrefs"

    private val MAX_SESSION_REGEX = Regex("maxSessionTimeInMilliseconds\\\\s*=\\\\s*(\\\\d+)")
    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val WORD_OUT_REGEX = Regex("\\\\bout\\\\b")
    private val WORD_IN_REGEX = Regex("\\\\bin\\\\b")"""

    new_consts = """    private const val PREFS_NAME = "NumeronPrefs"
    private const val STAMP_PANEL_TEMPLATE_CACHE_FILE = "vv_stamp_forgotten_template.json"
    private const val STAMP_TOKEN_TTL_MS = 5L * 60_000L
    private const val STAMP_EDIT_PANEL_TTL_MS = 2L * 60_000L
    private const val STAMP_REASON_CODES_TTL_MS = 2L * 60_000L
    private const val STAMP_PREFETCH_COOLDOWN_MS = 10L * 60_000L

    private val MAX_SESSION_REGEX = Regex("maxSessionTimeInMilliseconds\\\\s*=\\\\s*(\\\\d+)")
    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val WORD_OUT_REGEX = Regex("\\\\bout\\\\b")
    private val WORD_IN_REGEX = Regex("\\\\bin\\\\b")

    private val stampPanelCacheLock = Any()
    private var cachedStampBaseUrl: String = ""
    private var cachedStampToken: String = ""
    private var cachedStampValidateUrl: String = "/WorktimeStamping/ValidateStampSave"
    private var cachedStampSaveUrl: String = "/WorktimeStamping/SaveStamp"
    private var cachedStampTokenFetchedAtMs: Long = 0L
    private var cachedForgottenTemplate: StampEditPanelState? = null
    private var cachedForgottenFetchedAtMs: Long = 0L
    private var lastForgottenPrefetchMs: Long = 0L
    private var diskForgottenLoadedForUrl: String? = null
    private val cachedEditPanelsById = LinkedHashMap<Long, Pair<StampEditPanelState, Long>>()
    private val cachedReasonCodesByKey = LinkedHashMap<String, Pair<List<StampReasonCode>, Long>>()

    private fun forgottenTemplateCacheFile(context: Context): File =
        File(context.applicationContext.cacheDir, STAMP_PANEL_TEMPLATE_CACHE_FILE)

    fun clearStampPanelCaches(context: Context) {
        synchronized(stampPanelCacheLock) {
            cachedStampBaseUrl = ""
            cachedStampToken = ""
            cachedStampValidateUrl = "/WorktimeStamping/ValidateStampSave"
            cachedStampSaveUrl = "/WorktimeStamping/SaveStamp"
            cachedStampTokenFetchedAtMs = 0L
            cachedForgottenTemplate = null
            cachedForgottenFetchedAtMs = 0L
            lastForgottenPrefetchMs = 0L
            diskForgottenLoadedForUrl = null
            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }
        try {
            forgottenTemplateCacheFile(context).delete()
        } catch (_: Exception) {
        }
    }

    fun invalidateStampEditPanelCache() {
        synchronized(stampPanelCacheLock) {
            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }
    }

    private fun recordFreshStampingToken(baseUrl: String, state: StampingPageState) {
        if (baseUrl.isBlank() || state.verificationToken.isBlank()) return
        synchronized(stampPanelCacheLock) {
            if (cachedStampBaseUrl != baseUrl) {
                cachedStampBaseUrl = baseUrl
                cachedForgottenTemplate = null
                cachedForgottenFetchedAtMs = 0L
                diskForgottenLoadedForUrl = null
                cachedEditPanelsById.clear()
                cachedReasonCodesByKey.clear()
            }
            cachedStampToken = state.verificationToken
            cachedStampValidateUrl = state.validateStampSaveUrl.ifBlank { "/WorktimeStamping/ValidateStampSave" }
            cachedStampSaveUrl = state.saveStampUrl.ifBlank { "/WorktimeStamping/SaveStamp" }
            cachedStampTokenFetchedAtMs = System.currentTimeMillis()
        }
    }

    private fun getCachedStampingTokenInfo(baseUrl: String): Triple<String, String, String>? {
        return synchronized(stampPanelCacheLock) {
            val now = System.currentTimeMillis()
            if (cachedStampBaseUrl == baseUrl &&
                cachedStampToken.isNotBlank() &&
                (now - cachedStampTokenFetchedAtMs) <= STAMP_TOKEN_TTL_MS
            ) {
                Triple(cachedStampToken, cachedStampValidateUrl, cachedStampSaveUrl)
            } else {
                null
            }
        }
    }

    private fun ensureForgottenTemplateDiskLoadedLocked(context: Context, baseUrl: String) {
        if (diskForgottenLoadedForUrl == baseUrl) return
        diskForgottenLoadedForUrl = baseUrl
        val file = forgottenTemplateCacheFile(context)
        if (!file.exists()) return
        try {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return
            val obj = JSONObject(raw)
            if (obj.optString("baseUrl") != baseUrl) return
            val codes = mutableListOf<StampReasonCode>()
            val arr = obj.optJSONArray("reasonCodes")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optInt("id", -1)
                    val label = item.optString("label", "")
                    if (id >= 0 && label.isNotEmpty()) {
                        codes.add(StampReasonCode(id, label))
                    }
                }
            }
            if (cachedStampBaseUrl != baseUrl) {
                cachedStampBaseUrl = baseUrl
                cachedStampToken = ""
                cachedStampTokenFetchedAtMs = 0L
                cachedEditPanelsById.clear()
                cachedReasonCodesByKey.clear()
            }
            if (cachedForgottenTemplate == null) {
                cachedForgottenTemplate = StampEditPanelState(
                    stampId = 0L,
                    currentSummary = "",
                    direction = obj.optString("direction", "IN").ifBlank { "IN" },
                    reasonCodes = codes,
                    selectedReasonCodeId = obj.optInt("selectedReasonCodeId", codes.firstOrNull()?.id ?: 0),
                    dateText = "",
                    isDateLocked = obj.optBoolean("isDateLocked", false),
                    timeText = "",
                    commentText = "",
                    timeWindowHint = obj.optString("timeWindowHint", ""),
                    canDelete = false,
                    verificationToken = ""
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun saveForgottenTemplate(context: Context, baseUrl: String, panel: StampEditPanelState) {
        if (panel.stampId != 0L) return
        val serialized: String = synchronized(stampPanelCacheLock) {
            if (cachedStampBaseUrl != baseUrl) {
                cachedStampBaseUrl = baseUrl
                cachedStampToken = ""
                cachedStampTokenFetchedAtMs = 0L
                cachedEditPanelsById.clear()
                cachedReasonCodesByKey.clear()
                diskForgottenLoadedForUrl = baseUrl
            }
            val tpl = panel.copy(
                stampId = 0L,
                currentSummary = "",
                dateText = "",
                timeText = "",
                commentText = "",
                canDelete = false,
                verificationToken = ""
            )
            cachedForgottenTemplate = tpl
            cachedForgottenFetchedAtMs = System.currentTimeMillis()
            val root = JSONObject()
            root.put("baseUrl", baseUrl)
            root.put("direction", tpl.direction)
            root.put("selectedReasonCodeId", tpl.selectedReasonCodeId)
            root.put("isDateLocked", tpl.isDateLocked)
            root.put("timeWindowHint", tpl.timeWindowHint)
            val arr = JSONArray()
            for (rc in tpl.reasonCodes) {
                arr.put(JSONObject().put("id", rc.id).put("label", rc.label))
            }
            root.put("reasonCodes", arr)
            root.toString()
        }
        try {
            ShiftDomainUtils.writeFileAtomically(forgottenTemplateCacheFile(context), serialized)
        } catch (_: Exception) {
        }
    }

    fun preloadForgottenStampTemplateFromDisk(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return
        synchronized(stampPanelCacheLock) {
            ensureForgottenTemplateDiskLoadedLocked(context, baseUrl)
        }
    }

    private fun instantiateForgottenTemplateLocked(tpl: StampEditPanelState): StampEditPanelState {
        val nowDateStr = LocalDate.now().format(ShiftDomainUtils.FMT_DATE_PADDED)
        val nowTimeStr = LocalTime.now().withSecond(0).withNano(0).format(ShiftDomainUtils.FMT_TIME)
        return tpl.copy(
            stampId = 0L,
            currentSummary = "",
            dateText = nowDateStr,
            timeText = nowTimeStr,
            commentText = "",
            canDelete = false,
            verificationToken = cachedStampToken
        )
    }

    fun getMemoryCachedStampPanel(context: Context, stampId: Long): StampEditPanelState? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return null
        return synchronized(stampPanelCacheLock) {
            if (cachedStampBaseUrl != baseUrl) return@synchronized null
            if (stampId == 0L) {
                cachedForgottenTemplate?.let { instantiateForgottenTemplateLocked(it) }
            } else {
                val entry = cachedEditPanelsById[stampId] ?: return@synchronized null
                if ((System.currentTimeMillis() - entry.second) <= STAMP_EDIT_PANEL_TTL_MS) {
                    entry.first.copy(verificationToken = cachedStampToken)
                } else {
                    cachedEditPanelsById.remove(stampId)
                    null
                }
            }
        }
    }

    fun getCachedStampPanel(context: Context, stampId: Long): StampEditPanelState? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return null
        return synchronized(stampPanelCacheLock) {
            if (stampId == 0L) {
                ensureForgottenTemplateDiskLoadedLocked(context, baseUrl)
                if (cachedStampBaseUrl != baseUrl) return@synchronized null
                cachedForgottenTemplate?.let { instantiateForgottenTemplateLocked(it) }
            } else {
                if (cachedStampBaseUrl != baseUrl) return@synchronized null
                val entry = cachedEditPanelsById[stampId] ?: return@synchronized null
                if ((System.currentTimeMillis() - entry.second) <= STAMP_EDIT_PANEL_TTL_MS) {
                    entry.first.copy(verificationToken = cachedStampToken)
                } else {
                    cachedEditPanelsById.remove(stampId)
                    null
                }
            }
        }
    }

    fun needsForgottenTemplateRefresh(context: Context): Boolean {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return false
        return synchronized(stampPanelCacheLock) {
            cachedStampBaseUrl != baseUrl ||
                cachedForgottenTemplate == null ||
                cachedForgottenFetchedAtMs == 0L ||
                (System.currentTimeMillis() - cachedForgottenFetchedAtMs) > STAMP_PREFETCH_COOLDOWN_MS
        }
    }

    suspend fun prefetchForgottenStampTemplate(context: Context) {
        val appCtx = context.applicationContext
        if (DemoModeHelper.isDemoEnabled(appCtx)) return
        val baseUrl = UrlNormalizer.getSavedBaseUrl(appCtx)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(appCtx)) return
        val shouldFetch = synchronized(stampPanelCacheLock) {
            ensureForgottenTemplateDiskLoadedLocked(appCtx, baseUrl)
            val now = System.currentTimeMillis()
            val hasFresh = cachedStampBaseUrl == baseUrl &&
                cachedForgottenTemplate != null &&
                cachedForgottenFetchedAtMs > 0L &&
                (now - cachedForgottenFetchedAtMs) <= STAMP_PREFETCH_COOLDOWN_MS
            if (hasFresh || (now - lastForgottenPrefetchMs) < 60_000L) {
                false
            } else {
                lastForgottenPrefetchMs = now
                true
            }
        }
        if (shouldFetch) {
            try {
                fetchStampEditPanelState(appCtx, 0L)
            } catch (_: Exception) {
            }
        }
    }"""

    if "STAMP_PANEL_TEMPLATE_CACHE_FILE" not in text and old_consts in text:
        text = text.replace(old_consts, new_consts, 1)

    old_fetch_stamp = """        val parsed = parseStampingHtml(html) ?: return@withContext null
        NumeronCacheStore.saveCachedStampingState(context, parsed)
        parsed"""
    new_fetch_stamp = """        val parsed = parseStampingHtml(html) ?: return@withContext null
        recordFreshStampingToken(baseUrl, parsed)
        NumeronCacheStore.saveCachedStampingState(context, parsed)
        parsed"""
    if "recordFreshStampingToken(baseUrl, parsed)" not in text and old_fetch_stamp in text:
        text = text.replace(old_fetch_stamp, new_fetch_stamp, 1)

    old_fetch_panel = """    suspend fun fetchStampEditPanelState(
        context: Context,
        stampId: Long
    ): StampEditPanelState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        var freshState = fetchStampingState(context, forceRefreshSession = false)
            ?: fetchStampingState(context, forceRefreshSession = true)
            ?: return@withContext null

        val endpoint = if (stampId > 0L) {
            "$baseUrl/WorktimeStamping/GetEditStampPanel?forgottenStampTime=&stampDirection=&stampId=$stampId"
        } else {
            "$baseUrl/WorktimeStamping/GetForgottenStampPanel"
        }

        var resp = executeAjaxGet(context, baseUrl, endpoint)
        if (isSessionExpiredResponse(resp)) {
            freshState = fetchStampingState(context, forceRefreshSession = true) ?: return@withContext null
            resp = executeAjaxGet(context, baseUrl, endpoint)
        }
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return@withContext null
        parseEditStampPanelHtml(resp.body, stampId, freshState.verificationToken)
    }"""

    new_fetch_panel = """    suspend fun fetchStampEditPanelState(
        context: Context,
        stampId: Long
    ): StampEditPanelState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val endpoint = if (stampId > 0L) {
            "$baseUrl/WorktimeStamping/GetEditStampPanel?forgottenStampTime=&stampDirection=&stampId=$stampId"
        } else {
            "$baseUrl/WorktimeStamping/GetForgottenStampPanel"
        }

        var resp = executeAjaxGet(context, baseUrl, endpoint)
        if (isSessionExpiredResponse(resp)) {
            if (!BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                return@withContext null
            }
            resp = executeAjaxGet(context, baseUrl, endpoint)
        }
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return@withContext null
        val cachedTok = synchronized(stampPanelCacheLock) {
            if (cachedStampBaseUrl == baseUrl) cachedStampToken else ""
        }
        val parsed = parseEditStampPanelHtml(resp.body, stampId, cachedTok) ?: return@withContext null
        if (stampId == 0L) {
            saveForgottenTemplate(context, baseUrl, parsed)
        } else {
            synchronized(stampPanelCacheLock) {
                if (cachedStampBaseUrl != baseUrl) {
                    cachedStampBaseUrl = baseUrl
                    cachedEditPanelsById.clear()
                    cachedReasonCodesByKey.clear()
                }
                cachedEditPanelsById.remove(stampId)
                cachedEditPanelsById[stampId] = parsed to System.currentTimeMillis()
                while (cachedEditPanelsById.size > 20) {
                    val oldest = cachedEditPanelsById.keys.firstOrNull() ?: break
                    cachedEditPanelsById.remove(oldest)
                }
            }
        }
        parsed
    }"""

    if "saveForgottenTemplate(context, baseUrl, parsed)" not in text and old_fetch_panel in text:
        text = text.replace(old_fetch_panel, new_fetch_panel, 1)

    old_rc_fn = """    suspend fun fetchForgottenStampReasonCodes(
        context: Context,
        date: LocalDate,
        time: LocalTime,
        direction: String,
        stampId: Long
    ): List<StampReasonCode>? = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null
        val isoTime = URLEncoder.encode(toUtcIsoTimestamp(date, time), "UTF-8")
        val dirEnc = URLEncoder.encode(direction, "UTF-8")
        val target = "$baseUrl/WorktimeStamping/GetForgottenStampPanelReasonCodes?forgottenStampTime=$isoTime&forgottenStampDirection=$dirEnc&stampId=$stampId"

        var resp = executeAjaxGet(context, baseUrl, target)
        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = executeAjaxGet(context, baseUrl, target)
            }
        }
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return@withContext null

        val doc = Jsoup.parseBodyFragment(resp.body)
        val list = mutableListOf<StampReasonCode>()
        doc.select("a[data-reason-code-id]").forEach { a ->
            val id = a.attr("data-reason-code-id").trim().toIntOrNull() ?: return@forEach
            val label = normalizeSpaces(a.text())
            if (label.isNotEmpty() && list.none { it.id == id }) {
                list.add(StampReasonCode(id, label))
            }
        }
        list.takeIf { it.isNotEmpty() }
    }"""

    new_rc_fn = """    suspend fun fetchForgottenStampReasonCodes(
        context: Context,
        date: LocalDate,
        time: LocalTime,
        direction: String,
        stampId: Long
    ): List<StampReasonCode>? = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null
        val cacheKey = "$baseUrl|$stampId|$direction|$date"
        synchronized(stampPanelCacheLock) {
            val cached = cachedReasonCodesByKey[cacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.second) <= STAMP_REASON_CODES_TTL_MS) {
                return@withContext cached.first
            }
        }
        val isoTime = URLEncoder.encode(toUtcIsoTimestamp(date, time), "UTF-8")
        val dirEnc = URLEncoder.encode(direction, "UTF-8")
        val target = "$baseUrl/WorktimeStamping/GetForgottenStampPanelReasonCodes?forgottenStampTime=$isoTime&forgottenStampDirection=$dirEnc&stampId=$stampId"

        var resp = executeAjaxGet(context, baseUrl, target)
        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = executeAjaxGet(context, baseUrl, target)
            }
        }
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return@withContext null

        val doc = Jsoup.parseBodyFragment(resp.body)
        val list = mutableListOf<StampReasonCode>()
        doc.select("a[data-reason-code-id]").forEach { a ->
            val id = a.attr("data-reason-code-id").trim().toIntOrNull() ?: return@forEach
            val label = normalizeSpaces(a.text())
            if (label.isNotEmpty() && list.none { it.id == id }) {
                list.add(StampReasonCode(id, label))
            }
        }
        val result = list.takeIf { it.isNotEmpty() }
        if (result != null) {
            synchronized(stampPanelCacheLock) {
                cachedReasonCodesByKey.remove(cacheKey)
                cachedReasonCodesByKey[cacheKey] = result to System.currentTimeMillis()
                while (cachedReasonCodesByKey.size > 32) {
                    val oldest = cachedReasonCodesByKey.keys.firstOrNull() ?: break
                    cachedReasonCodesByKey.remove(oldest)
                }
            }
        }
        result
    }"""

    if 'val cacheKey = "$baseUrl|$stampId|$direction|$date"' not in text and old_rc_fn in text:
        text = text.replace(old_rc_fn, new_rc_fn, 1)

    old_save_fn = """    suspend fun saveEditedOrMissingStamp(
        context: Context,
        stampId: Long,
        direction: String,
        reasonCodeId: Int,
        date: LocalDate,
        time: LocalTime,
        comment: String
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59bcb5b4))
        }

        val freshState = fetchStampingState(context, forceRefreshSession = false)
            ?: fetchStampingState(context, forceRefreshSession = true)
            ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))

        val token = freshState.verificationToken
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
        }

        val isoTime = toUtcIsoTimestamp(date, time)
        val validateUrl = resolveAbsoluteUrl(baseUrl, freshState.validateStampSaveUrl)
        val saveUrl = resolveAbsoluteUrl(baseUrl, freshState.saveStampUrl)

        val validateBody = formEncode(
            listOf(
                "__RequestVerificationToken" to token,
                "eventType" to direction,
                "reasonCodeId" to reasonCodeId.toString(),
                "forgottenStampTime" to isoTime,
                "stampComment" to comment,
                "stampId" to stampId.toString()
            )
        )
        val valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateUrl,
            body = validateBody,
            accept = "application/json, text/javascript, */*; q=0.01"
        ) ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_ead027e5))
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { DemoModeHelper.str(context, R.string.ui_29f1f6a4) }
                    return@withContext StampSubmitResult.ValidationRejected(msg)
                }
            } catch (_: Exception) {
            }
        }

        val saveBody = formEncode(
            listOf(
                "__RequestVerificationToken" to token,
                "eventType" to direction,
                "reasonCodeId" to reasonCodeId.toString(),
                "forgottenStampTime" to isoTime,
                "stampComment" to comment,
                "stampId" to stampId.toString()
            )
        )
        val saveResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = saveUrl,
            body = saveBody,
            accept = "text/html, */*; q=0.01"
        )
        if (isSessionExpiredResponse(saveResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }
        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_01dc99f0))
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }

        StampSubmitResult.Success(updated, direction, alertMsg.orEmpty())
    }"""

    new_save_fn = """    suspend fun saveEditedOrMissingStamp(
        context: Context,
        stampId: Long,
        direction: String,
        reasonCodeId: Int,
        date: LocalDate,
        time: LocalTime,
        comment: String
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59bcb5b4))
        }

        val cachedInfo = getCachedStampingTokenInfo(baseUrl)
        var usedCachedToken = cachedInfo != null
        var token: String
        var validateUrlPath: String
        var saveUrlPath: String
        if (cachedInfo != null) {
            token = cachedInfo.first
            validateUrlPath = cachedInfo.second
            saveUrlPath = cachedInfo.third
        } else {
            val freshState = fetchStampingState(context, forceRefreshSession = false)
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            token = freshState.verificationToken
            validateUrlPath = freshState.validateStampSaveUrl
            saveUrlPath = freshState.saveStampUrl
        }
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
        }

        val isoTime = toUtcIsoTimestamp(date, time)

        fun buildFields(tok: String): String = formEncode(
            listOf(
                "__RequestVerificationToken" to tok,
                "eventType" to direction,
                "reasonCodeId" to reasonCodeId.toString(),
                "forgottenStampTime" to isoTime,
                "stampComment" to comment,
                "stampId" to stampId.toString()
            )
        )

        var validateUrl = resolveAbsoluteUrl(baseUrl, validateUrlPath)
        var saveUrl = resolveAbsoluteUrl(baseUrl, saveUrlPath)
        var valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateUrl,
            body = buildFields(token),
            accept = "application/json, text/javascript, */*; q=0.01"
        )
        if (usedCachedToken && (valResp == null || isSessionExpiredResponse(valResp) || valResp.statusCode == 400 || valResp.statusCode == 500)) {
            usedCachedToken = false
            val refreshed = fetchStampingState(context, forceRefreshSession = isSessionExpiredResponse(valResp))
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            token = refreshed.verificationToken
            validateUrl = resolveAbsoluteUrl(baseUrl, refreshed.validateStampSaveUrl)
            saveUrl = resolveAbsoluteUrl(baseUrl, refreshed.saveStampUrl)
            if (token.isBlank()) {
                return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
            }
            valResp = executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = validateUrl,
                body = buildFields(token),
                accept = "application/json, text/javascript, */*; q=0.01"
            )
        }
        if (valResp == null) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_ead027e5))
        }
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { DemoModeHelper.str(context, R.string.ui_29f1f6a4) }
                    return@withContext StampSubmitResult.ValidationRejected(msg)
                }
            } catch (_: Exception) {
            }
        }

        var saveResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = saveUrl,
            body = buildFields(token),
            accept = "text/html, */*; q=0.01"
        )
        if (usedCachedToken && (saveResp == null || isSessionExpiredResponse(saveResp) || saveResp.statusCode == 400 || saveResp.statusCode == 500)) {
            val refreshed = fetchStampingState(context, forceRefreshSession = isSessionExpiredResponse(saveResp))
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            token = refreshed.verificationToken
            saveUrl = resolveAbsoluteUrl(baseUrl, refreshed.saveStampUrl)
            if (token.isNotBlank()) {
                saveResp = executeAjaxPost(
                    context = context,
                    baseUrl = baseUrl,
                    urlString = saveUrl,
                    body = buildFields(token),
                    accept = "text/html, */*; q=0.01"
                )
            }
        }
        if (isSessionExpiredResponse(saveResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }
        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_01dc99f0))
        }

        invalidateStampEditPanelCache()
        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }

        StampSubmitResult.Success(updated, direction, alertMsg.orEmpty())
    }"""

    if "val cachedInfo = getCachedStampingTokenInfo(baseUrl)" not in text and old_save_fn in text:
        text = text.replace(old_save_fn, new_save_fn, 1)

    old_del_fn = """    suspend fun deleteStamp(
        context: Context,
        stampId: Long,
        comment: String
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || stampId <= 0L) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_bd437c34))
        }

        val freshState = fetchStampingState(context, forceRefreshSession = false)
            ?: fetchStampingState(context, forceRefreshSession = true)
            ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))

        val token = freshState.verificationToken
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
        }
        val validateDelUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/ValidateStampDelete")
        val deleteUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/DeleteStamp")

        val valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateDelUrl,
            body = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "stampId" to stampId.toString()
                )
            ),
            accept = "application/json, text/javascript, */*; q=0.01"
        ) ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_05480744))
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { DemoModeHelper.str(context, R.string.ui_3db55ac7) }
                    return@withContext StampSubmitResult.ValidationRejected(msg)
                }
            } catch (_: Exception) {
            }
        }

        val delResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = deleteUrl,
            body = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "stampId" to stampId.toString(),
                    "stampComment" to comment
                )
            ),
            accept = "text/html, */*; q=0.01"
        )
        if (isSessionExpiredResponse(delResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }
        if (delResp == null || delResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_45b871df))
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }
        StampSubmitResult.Success(updated, "", alertMsg.orEmpty())
    }"""

    new_del_fn = """    suspend fun deleteStamp(
        context: Context,
        stampId: Long,
        comment: String
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || stampId <= 0L) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_bd437c34))
        }

        val cachedInfo = getCachedStampingTokenInfo(baseUrl)
        var usedCachedToken = cachedInfo != null
        var token = cachedInfo?.first ?: run {
            val freshState = fetchStampingState(context, forceRefreshSession = false)
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            freshState.verificationToken
        }
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
        }
        val validateDelUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/ValidateStampDelete")
        val deleteUrl = resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/DeleteStamp")

        var valResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = validateDelUrl,
            body = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "stampId" to stampId.toString()
                )
            ),
            accept = "application/json, text/javascript, */*; q=0.01"
        )
        if (usedCachedToken && (valResp == null || isSessionExpiredResponse(valResp) || valResp.statusCode == 400 || valResp.statusCode == 500)) {
            usedCachedToken = false
            val refreshed = fetchStampingState(context, forceRefreshSession = isSessionExpiredResponse(valResp))
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            token = refreshed.verificationToken
            if (token.isBlank()) {
                return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59700ac3))
            }
            valResp = executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = validateDelUrl,
                body = formEncode(
                    listOf(
                        "__RequestVerificationToken" to token,
                        "stampId" to stampId.toString()
                    )
                ),
                accept = "application/json, text/javascript, */*; q=0.01"
            )
        }
        if (valResp == null) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_05480744))
        }
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { DemoModeHelper.str(context, R.string.ui_3db55ac7) }
                    return@withContext StampSubmitResult.ValidationRejected(msg)
                }
            } catch (_: Exception) {
            }
        }

        var delResp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = deleteUrl,
            body = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "stampId" to stampId.toString(),
                    "stampComment" to comment
                )
            ),
            accept = "text/html, */*; q=0.01"
        )
        if (usedCachedToken && (delResp == null || isSessionExpiredResponse(delResp) || delResp.statusCode == 400 || delResp.statusCode == 500)) {
            val refreshed = fetchStampingState(context, forceRefreshSession = isSessionExpiredResponse(delResp))
                ?: fetchStampingState(context, forceRefreshSession = true)
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
            token = refreshed.verificationToken
            if (token.isNotBlank()) {
                delResp = executeAjaxPost(
                    context = context,
                    baseUrl = baseUrl,
                    urlString = deleteUrl,
                    body = formEncode(
                        listOf(
                            "__RequestVerificationToken" to token,
                            "stampId" to stampId.toString(),
                            "stampComment" to comment
                        )
                    ),
                    accept = "text/html, */*; q=0.01"
                )
            }
        }
        if (isSessionExpiredResponse(delResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_89ca911b))
        }
        if (delResp == null || delResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_45b871df))
        }

        invalidateStampEditPanelCache()
        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }
        StampSubmitResult.Success(updated, "", alertMsg.orEmpty())
    }"""

    if old_del_fn in text:
        text = text.replace(old_del_fn, new_del_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: paneelivälimuisti, 1-pyynnön muokkausavaus & token-välimuisti")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 2. NativeStampFormSheet.kt
def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.withContext")

    old_start = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
    var activeStampSheetJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
    }
    root.addView(
        createSheetCloseButton(en) { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    activeStampSheetJob = scope.launch {
        val panelState = NumeronApiClient.fetchStampEditPanelState(context, targetId)
        if (!dialog.isShowing) return@launch
        loadingBox.visibility = View.GONE

        if (panelState == null) {
            formBox.visibility = View.VISIBLE
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_a04c0dce)
                    setTextColor(Color.parseColor(errFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            )
            return@launch
        }"""

    new_start = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
    }
    root.addView(
        createSheetCloseButton(en) { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    fun showPanelLoadError() {
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()
        formBox.visibility = View.VISIBLE
        val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
        formBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_a04c0dce)
                setTextColor(Color.parseColor(errFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
        )
    }

    fun renderStampForm(panelState: StampEditPanelState, refreshForgottenInBg: Boolean = false) {
        if (!dialog.isShowing) return
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()"""

    old_hint = """        if (panelState.timeWindowHint.isNotEmpty()) {
            val (infBg, infBd, infFg) = UiStyleHelper.infoColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = panelState.timeWindowHint
                    setTextColor(Color.parseColor(infFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    background = UiStyleHelper.hairlineBg(context, infBg, 10f, infBd)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(6)
                }
            )
        }"""

    new_hint = """        val (infBg, infBd, infFg) = UiStyleHelper.infoColors(context)
        val txtTimeWindowHint = TextView(context).apply {
            text = panelState.timeWindowHint
            setTextColor(Color.parseColor(infFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = UiStyleHelper.hairlineBg(context, infBg, 10f, infBd)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = if (panelState.timeWindowHint.isNotEmpty()) View.VISIBLE else View.GONE
        }
        formBox.addView(
            txtTimeWindowHint,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        )"""

    old_end = """        formBox.addView(btnSaveSheet, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        if (panelState.canDelete) {
            formBox.addView(
                btnDeleteSheet,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
        formBox.visibility = View.VISIBLE
    }
}"""

    new_end = """        formBox.addView(btnSaveSheet, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        if (panelState.canDelete) {
            formBox.addView(
                btnDeleteSheet,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
        formBox.visibility = View.VISIBLE

        if (!isEdit && refreshForgottenInBg) {
            silentRefreshJob?.cancel()
            silentRefreshJob = scope.launch {
                val freshPanel = try {
                    NumeronApiClient.fetchStampEditPanelState(context, 0L)
                } catch (_: Exception) {
                    null
                }
                if (!dialog.isShowing || freshPanel == null) return@launch
                if (freshPanel.timeWindowHint.isNotEmpty()) {
                    txtTimeWindowHint.text = freshPanel.timeWindowHint
                    txtTimeWindowHint.visibility = View.VISIBLE
                }
                if (freshPanel.reasonCodes.isNotEmpty() && selectedDir == freshPanel.direction) {
                    reasonList = freshPanel.reasonCodes
                    if (reasonList.none { it.id == selectedRcId }) {
                        selectedRcId = freshPanel.selectedReasonCodeId
                    }
                    refreshRcButton()
                }
            }
        }
    }

    dialog.show()

    val memCachedPanel = NumeronApiClient.getMemoryCachedStampPanel(context, targetId)
    if (memCachedPanel != null) {
        renderStampForm(
            panelState = memCachedPanel,
            refreshForgottenInBg = !isEdit && NumeronApiClient.needsForgottenTemplateRefresh(context)
        )
    } else if (!isEdit) {
        val cur = currentState
        val instantFallback = cur?.takeIf { it.reasonCodes.isNotEmpty() }?.let { st ->
            val fallbackDir = if (st.nextDirection.equals("OUT", ignoreCase = true)) "OUT" else "IN"
            StampEditPanelState(
                stampId = 0L,
                currentSummary = "",
                direction = fallbackDir,
                reasonCodes = st.reasonCodes,
                selectedReasonCodeId = st.defaultReasonCode,
                dateText = LocalDate.now().format(FMT_FULL_DATE),
                isDateLocked = false,
                timeText = LocalTime.now().withSecond(0).withNano(0).format(FMT_TIME),
                commentText = "",
                timeWindowHint = "",
                canDelete = false,
                verificationToken = st.verificationToken
            )
        }
        if (instantFallback != null) {
            renderStampForm(panelState = instantFallback, refreshForgottenInBg = true)
        } else {
            activeStampSheetJob = scope.launch {
                val diskPanel = withContext(Dispatchers.IO) {
                    NumeronApiClient.getCachedStampPanel(context, 0L)
                }
                if (!dialog.isShowing) return@launch
                if (diskPanel != null) {
                    renderStampForm(
                        panelState = diskPanel,
                        refreshForgottenInBg = NumeronApiClient.needsForgottenTemplateRefresh(context)
                    )
                    return@launch
                }
                val loaded = NumeronApiClient.fetchStampEditPanelState(context, 0L)
                if (!dialog.isShowing) return@launch
                if (loaded != null) {
                    renderStampForm(loaded, refreshForgottenInBg = false)
                } else {
                    showPanelLoadError()
                }
            }
        }
    } else {
        activeStampSheetJob = scope.launch {
            val loaded = NumeronApiClient.fetchStampEditPanelState(context, targetId)
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                renderStampForm(loaded, refreshForgottenInBg = false)
            } else {
                showPanelLoadError()
            }
        }
    }
}"""

    if "fun renderStampForm(" not in text and old_start in text and old_hint in text and old_end in text:
        text = text.replace(old_start, new_start, 1)
        text = text.replace(old_hint, new_hint, 1)
        text = text.replace(old_end, new_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: välitön avaus välimuistista & hiljainen taustapäivitys")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 3. NativeStampView.kt (taustaesilataus & muokkausvälimuistin tyhjennys swipe-refreshissä)
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = forceNetwork, fromSwipe = false)
    }"""

    new_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = forceNetwork, fromSwipe = false)
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            NumeronApiClient.prefetchForgottenStampTemplate(appCtx)
        }
    }"""

    if "NumeronApiClient.prefetchForgottenStampTemplate(" not in text and old_on_show in text:
        text = text.replace(old_on_show, new_on_show, 1)

    old_refresh = """    fun refreshFromNetwork() {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = true, fromSwipe = false)
    }"""

    new_refresh = """    fun refreshFromNetwork() {
        NumeronApiClient.invalidateStampEditPanelCache()
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = true, fromSwipe = false)
    }"""

    if "NumeronApiClient.invalidateStampEditPanelCache()" not in text and old_refresh in text:
        text = text.replace(old_refresh, new_refresh, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: puuttuvan leimauksen taustaesilataus & välimuistin nollaus")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 4. MainActivity.kt (toimii riippumatta siitä onko toivelomakepatchi jo ajettu)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    anchor_disk = "            NumeronCacheStore.loadCachedBulletins(this@MainActivity)"
    if "NumeronApiClient.preloadForgottenStampTemplateFromDisk(" not in text and anchor_disk in text:
        text = text.replace(
            anchor_disk,
            anchor_disk + "\n            NumeronApiClient.preloadForgottenStampTemplateFromDisk(this@MainActivity)",
            1,
        )

    anchor_bg = "                    SupportBillingHelper.consumeUnfinishedPurchasesInBackground(this@MainActivity)"
    if "NumeronApiClient.prefetchForgottenStampTemplate(" not in text and anchor_bg in text:
        text = text.replace(
            anchor_bg,
            anchor_bg + "\n                    NumeronApiClient.prefetchForgottenStampTemplate(this@MainActivity)",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: leimauslomakepohjan levyesilataus & taustaprefetch")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 5. BackgroundAuthHelper.kt & DemoModeHelper.kt (välimuistin tyhjennys)
def patch_cache_invalidation(pkg: Path) -> int:
    changed = 0

    bah = pkg / "BackgroundAuthHelper.kt"
    text, nl = read_text_keep_nl(bah)
    orig = text
    anchor_bah = "            NumeronCacheStore.clearMemoryCaches()"
    if "NumeronApiClient.clearStampPanelCaches(" not in text and anchor_bah in text:
        text = text.replace(
            anchor_bah,
            anchor_bah + "\n            NumeronApiClient.clearStampPanelCaches(context)",
            1,
        )
    if text != orig:
        write_text_keep_nl(bah, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: tyhjentää leimauslomakkeiden välimuistin")
        changed += 1
    else:
        print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")

    dm = pkg / "DemoModeHelper.kt"
    text, nl = read_text_keep_nl(dm)
    orig = text
    anchor_dm = "                NumeronCacheStore.clearMemoryCaches()"
    if "NumeronApiClient.clearStampPanelCaches(" not in text and anchor_dm in text:
        text = text.replace(
            anchor_dm,
            anchor_dm + "\n                NumeronApiClient.clearStampPanelCaches(appCtx)",
            1,
        )
    if text != orig:
        write_text_keep_nl(dm, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: tyhjentää leimauslomakkeiden välimuistin demotilasta poistuttaessa")
        changed += 1
    else:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")

    return changed


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    for fname, fn in [
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    changed += patch_cache_invalidation(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
