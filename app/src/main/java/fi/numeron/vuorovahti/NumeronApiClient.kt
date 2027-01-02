package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URL
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.LocalDateTime
import org.json.JSONArray
import java.io.File
object NumeronApiClient {

    private const val STAMP_PANEL_TEMPLATE_CACHE_FILE = "vv_stamp_forgotten_template.json"
    private const val STAMP_TOKEN_TTL_MS = 5L * 60_000L
    private const val QUICK_STAMP_FAST_TOKEN_TTL_MS = 3L * 60_000L
    private const val STAMP_EDIT_PANEL_TTL_MS = 2L * 60_000L
    private const val STAMP_REASON_CODES_TTL_MS = 2L * 60_000L
    private const val STAMP_PREFETCH_COOLDOWN_MS = 10L * 60_000L
    private const val PERIOD_OTHER_REQ_TTL_MS = 5L * 60_000L

    private val MAX_SESSION_REGEX = Regex("maxSessionTimeInMilliseconds\\s*=\\s*(\\d+)")
    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val WORD_OUT_REGEX = Regex("\\bout\\b")
    private val WORD_IN_REGEX = Regex("\\bin\\b")

    private val stampPanelCacheLock = Any()
    private var cachedStampBaseUrl: String = ""
    private var cachedStampToken: String = ""
    private var cachedStampValidateUrl: String = "/WorktimeStamping/ValidateStampSave"
    private var cachedStampSaveUrl: String = "/WorktimeStamping/SaveStamp"
    private var cachedStampTokenFetchedAtMs: Long = 0L
    private var cachedStampSnapshot: StampingPageState? = null
    private var cachedForgottenTemplate: StampEditPanelState? = null
    private var cachedForgottenFetchedAtMs: Long = 0L
    private var lastForgottenPrefetchMs: Long = 0L
    private var diskForgottenLoadedForUrl: String? = null
    private val cachedEditPanelsById = LinkedHashMap<Long, Pair<StampEditPanelState, Long>>()
    private val cachedReasonCodesByKey = LinkedHashMap<String, Pair<List<StampReasonCode>, Long>>()
    private val periodOtherReqLock = Any()
    private val periodOtherReqCache = LinkedHashMap<String, Pair<PeriodOtherRequestsSummary, Long>>()
    private val dayListWeekCache = LinkedHashMap<String, Pair<List<DayListEntry>, Long>>()

    private fun forgottenTemplateCacheFile(context: Context): File =
        File(context.applicationContext.cacheDir, STAMP_PANEL_TEMPLATE_CACHE_FILE)

    fun clearStampPanelCaches(context: Context) {
        synchronized(stampPanelCacheLock) {
            cachedStampBaseUrl = ""
            cachedStampToken = ""
            cachedStampValidateUrl = "/WorktimeStamping/ValidateStampSave"
            cachedStampSaveUrl = "/WorktimeStamping/SaveStamp"
            cachedStampTokenFetchedAtMs = 0L
            cachedStampSnapshot = null
            cachedForgottenTemplate = null
            cachedForgottenFetchedAtMs = 0L
            lastForgottenPrefetchMs = 0L
            diskForgottenLoadedForUrl = null
            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }
        synchronized(periodOtherReqLock) {
            periodOtherReqCache.clear()
            dayListWeekCache.clear()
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

    fun invalidatePeriodRequestCaches() {
        synchronized(periodOtherReqLock) {
            periodOtherReqCache.clear()
            dayListWeekCache.clear()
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
            cachedStampSnapshot = state.copy(fromCache = false)
            cachedStampTokenFetchedAtMs = System.currentTimeMillis()
        }
    }

    private fun getFreshStampingSnapshotForQuickStamp(
        baseUrl: String,
        expectedDirection: String
    ): StampingPageState? {
        return synchronized(stampPanelCacheLock) {
            val snap = cachedStampSnapshot ?: return@synchronized null
            val now = System.currentTimeMillis()
            if (cachedStampBaseUrl == baseUrl &&
                snap.verificationToken.isNotBlank() &&
                snap.nextDirection.equals(expectedDirection, ignoreCase = true) &&
                (now - cachedStampTokenFetchedAtMs) <= QUICK_STAMP_FAST_TOKEN_TTL_MS
            ) {
                snap
            } else {
                null
            }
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
    }

    internal data class SimpleHttpResponse(
        val statusCode: Int,
        val body: String,
        val location: String = ""
    )

    internal fun normalizeSpaces(text: String?): String =
        text?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()

    internal fun optCleanString(obj: JSONObject, key: String, fallback: String = ""): String {
        if (obj.isNull(key)) return fallback
        val v = obj.optString(key, fallback).trim()
        return if (v.equals("null", ignoreCase = true)) fallback else v
    }

    fun extractAndSaveMaxSessionTime(context: Context, html: String) {
        if (html.isEmpty()) return
        val match = MAX_SESSION_REGEX.find(html) ?: return
        val expiryMs = match.groupValues[1].toLongOrNull() ?: return
        val nowMs = System.currentTimeMillis()
        if (expiryMs > nowMs) {
            context.numeronPrefs()
                .edit()
                .putLong(PrefKeys.SERVER_SESSION_EXPIRY_MS, expiryMs)
                .putLong(PrefKeys.LAST_VALID_SESSION_MS, nowMs)
                .apply()
        }
    }

    fun isSessionLikelyValid(
        context: Context,
        baseUrl: String,
        isAutoStamping: Boolean = false
    ): Boolean {
        if (baseUrl.isBlank()) return false
        val existingCookies = SessionCookieStore.getCookieHeader(context, baseUrl)
        if (existingCookies.isNullOrBlank()) return false

        val prefs = context.numeronPrefs()
        val nowMs = System.currentTimeMillis()
        val serverExpiryMs = prefs.getLong(PrefKeys.SERVER_SESSION_EXPIRY_MS, 0L)
        if (serverExpiryMs > 0L) {
            val bufferMs = if (isAutoStamping) 5L * 60_000L else 10L * 60_000L
            return nowMs < (serverExpiryMs - bufferMs)
        }

        val lastSessionMs = prefs.getLong(PrefKeys.LAST_VALID_SESSION_MS, 0L)
        val maxAgeMs = if (isAutoStamping) 60L * 60_000L else 4L * 60L * 60_000L
        return lastSessionMs > 0L && (nowMs - lastSessionMs) <= maxAgeMs
    }

    internal fun resolveAbsoluteUrl(baseUrl: String, pathOrUrl: String): String {
        val clean = pathOrUrl.trim()
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        return baseUrl.trimEnd('/') + if (clean.startsWith("/")) clean else "/$clean"
    }

    internal fun formEncode(params: List<Pair<String, String>>): String {
        return params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
    }

    private suspend fun executeAjaxRequest(
        context: Context,
        baseUrl: String,
        urlString: String,
        method: String,
        body: String? = null,
        accept: String = "text/html, */*; q=0.01",
        refererPath: String = "/WorktimeStamping"
    ): SimpleHttpResponse? {
        val parentJob = coroutineContext[Job]
        return try {
            val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
            if (cookies.isNullOrBlank()) return null

            val reqBuilder = Request.Builder()
                .url(urlString)
                .header("Cookie", cookies)
                .header("Accept", accept)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", resolveAbsoluteUrl(baseUrl, refererPath))
                .header("User-Agent", ShiftDomainUtils.MOBILE_UA)
                .header(
                    "Accept-Language",
                    if (DemoModeHelper.isEnglish(context)) "en-US,en;q=0.9" else "fi-FI,fi;q=0.9"
                )

            if (method == "POST" && body != null) {
                val origin = try {
                    val u = URL(baseUrl)
                    val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                    "${u.protocol}://${u.host}$portPart"
                } catch (_: Exception) {
                    baseUrl.trimEnd('/')
                }
                reqBuilder.header("Origin", origin)
                reqBuilder.post(body.toRequestBody(AppCoroutines.FORM_MEDIA_TYPE))
            } else {
                reqBuilder.get()
            }

            AppCoroutines.executeCancellableCall(reqBuilder.build(), parentJob) { resp ->
                val code = resp.code
                val location = resp.header("Location").orEmpty()
                val text = resp.body?.string().orEmpty()

                // Päivitetään mahdolliset Set-Cookie-otsikot natiiviin SessionCookieStoreen (myös GET-pyynnöistä)
                val setCookies = resp.headers("Set-Cookie")
                if (setCookies.isNotEmpty()) {
                    SessionCookieStore.mergeFromSetCookieHeaders(context, baseUrl, setCookies)
                }

                SimpleHttpResponse(statusCode = code, body = text, location = location)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            if (parentJob?.isCancelled == true) throw CancellationException("HTTP request cancelled")
            null
        }
    }

    internal suspend fun executeAjaxPost(
        context: Context,
        baseUrl: String,
        urlString: String,
        body: String,
        accept: String,
        refererPath: String = "/WorktimeStamping"
    ): SimpleHttpResponse? = executeAjaxRequest(
        context = context,
        baseUrl = baseUrl,
        urlString = urlString,
        method = "POST",
        body = body,
        accept = accept,
        refererPath = refererPath
    )

    internal suspend fun executeAjaxGet(
        context: Context,
        baseUrl: String,
        urlString: String,
        refererPath: String = "/WorktimeStamping"
    ): SimpleHttpResponse? = executeAjaxRequest(
        context = context,
        baseUrl = baseUrl,
        urlString = urlString,
        method = "GET",
        body = null,
        accept = "text/html, */*; q=0.01",
        refererPath = refererPath
    )

    internal fun isSessionExpiredResponse(resp: SimpleHttpResponse?): Boolean {
        if (resp == null) return false
        if (resp.statusCode == 401 || resp.statusCode == 403) return true
        if (resp.statusCode in 300..399 && resp.location.contains("/Login", ignoreCase = true)) return true
        if (resp.body.contains("id=\"LoginForm\"", ignoreCase = true)) return true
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
    }

    // =========================================================================
    // TYÖAIKALEIMAUS (Vaihe 4)
    // =========================================================================

    suspend fun fetchStampingState(
        context: Context,
        forceRefreshSession: Boolean = false
    ): StampingPageState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null
        if (BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        if (forceRefreshSession) {
            if (!BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                return@withContext null
            }
        }

        val url = "$baseUrl/WorktimeStamping"
        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(url))?.firstOrNull()
            ?: return@withContext null
        val parsed = parseStampingHtml(html) ?: return@withContext null
        recordFreshStampingToken(baseUrl, parsed)
        NumeronCacheStore.saveCachedStampingState(context, parsed)
        parsed
    }

    suspend fun fetchMoreStamps(
        context: Context,
        take: Int,
        getMoreStampsUrlPath: String = "/WorktimeStamping/GetMoreStamps"
    ): Pair<List<StampHistoryRow>, Boolean>? = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext null
        val baseTarget = resolveAbsoluteUrl(baseUrl, getMoreStampsUrlPath)
        val sep = if ('?' in baseTarget) "&" else "?"
        val target = "$baseTarget${sep}take=$take"

        var resp = executeAjaxGet(context, baseUrl, target)
        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = executeAjaxGet(context, baseUrl, target)
            }
        }
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return@withContext null
        parseLatestStampsFragment(resp.body)
    }

    suspend fun performDirectStamp(
        context: Context,
        currentState: StampingPageState?,
        reasonCodeId: Int? = null,
        comment: String = "",
        expectedDirection: String? = null,
        deferHistoryRefresh: Boolean = false,
        onStatusUpdate: ((String) -> Unit)? = null
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext StampSubmitResult.Failed(
                DemoModeHelper.str(context, R.string.ui_59bcb5b4)
            )
        }
        if (BackgroundAuthHelper.isCredentialBlocked(context)) {
            return@withContext StampSubmitResult.Failed(
                DemoModeHelper.str(context, R.string.ui_92862003)
            )
        }

        // Hyödynnetään tuoretta esilämmitettyä tilannevedosta (esim. muistutuksen hakemaa) pikaleimauksessa
        var state = currentState
        var usedFastCachedState = false
        if (state == null && expectedDirection != null) {
            val fastSnap = getFreshStampingSnapshotForQuickStamp(baseUrl, expectedDirection)
            if (fastSnap != null && isSessionLikelyValid(context, baseUrl, isAutoStamping = true)) {
                state = fastSnap
                usedFastCachedState = true
            }
        }

        // Haetaan tuore tila jos sitä ei ole tai token puuttuu tai kyse on automaattileimauksesta ilman tuoretta vedosta
        if (!usedFastCachedState && (state == null || state.verificationToken.isBlank() || state.fromCache || expectedDirection != null)) {
            if (!isSessionLikelyValid(context, baseUrl, isAutoStamping = expectedDirection != null)) {
                onStatusUpdate?.invoke(DemoModeHelper.str(context, R.string.ui_8254aae7))
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            }
            onStatusUpdate?.invoke(DemoModeHelper.str(context, R.string.ui_0c032b27))
            state = fetchStampingState(context, forceRefreshSession = false)
                ?: fetchStampingState(context, forceRefreshSession = true)
        }

        if (state == null) {
            return@withContext StampSubmitResult.Failed(
                DemoModeHelper.str(context, R.string.ui_7c5837bf)
            )
        }

        if (state.nextDirection != "IN" && state.nextDirection != "OUT") {
            return@withContext StampSubmitResult.Failed(
                DemoModeHelper.str(context, R.string.ui_52d7f36d)
            )
        }

        if (expectedDirection != null && !state.nextDirection.equals(expectedDirection, ignoreCase = true)) {
            return@withContext StampSubmitResult.AlreadyInDirection(state.nextDirection)
        }

        suspend fun attemptValidateAndSave(
            activeState: StampingPageState,
            allowStaleFallback: Boolean
        ): Pair<StampSubmitResult?, Boolean> {
            val eventType = activeState.nextDirection
            val effectiveReasonCode = reasonCodeId ?: activeState.defaultReasonCode
            val validateUrl = resolveAbsoluteUrl(baseUrl, activeState.validateStampSaveUrl)
            val saveUrl = resolveAbsoluteUrl(baseUrl, activeState.saveStampUrl)
            val token = activeState.verificationToken
            if (token.isBlank()) {
                return if (allowStaleFallback) {
                    null to true
                } else {
                    StampSubmitResult.Failed(
                        DemoModeHelper.str(context, R.string.stamp_err_token_missing)
                    ) to false
                }
            }

            // 1. ValidateStampSave (sama kutsu kuin jsWorktimeStampingissa)
            val validateBody = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "eventType" to eventType,
                    "reasonCodeId" to effectiveReasonCode.toString(),
                    "forgottenStampTime" to "",
                    "stampComment" to comment,
                    "stampId" to "0"
                )
            )
            val valResp = executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = validateUrl,
                body = validateBody,
                accept = "application/json, text/javascript, */*; q=0.01"
            )
            if (isSessionExpiredResponse(valResp)) {
                return null to true
            }
            if (valResp == null || valResp.statusCode != 200) {
                if (allowStaleFallback) return null to true
                return StampSubmitResult.Failed(
                    DemoModeHelper.str(context, R.string.stamp_err_validate_failed)
                ) to false
            }

            val trimmedVal = valResp.body.trim()
            if (trimmedVal.startsWith("{")) {
                try {
                    val obj = JSONObject(trimmedVal)
                    if (obj.has("success") && !obj.optBoolean("success", true)) {
                        if (allowStaleFallback) return null to true
                        val msg = optCleanString(obj, "message")
                            .ifEmpty { DemoModeHelper.str(context, R.string.stamp_err_not_allowed) }
                        return StampSubmitResult.ValidationRejected(msg) to false
                    }
                } catch (_: Exception) {
                }
            }

            // 2. SaveStamp
            val dirLabel = DemoModeHelper.str(context, if (eventType == "IN") R.string.stamp_dir_in else R.string.stamp_dir_out)
            onStatusUpdate?.invoke(DemoModeHelper.str(context, R.string.stamp_status_sending, dirLabel))

            val saveBody = formEncode(
                listOf(
                    "__RequestVerificationToken" to token,
                    "eventType" to eventType,
                    "reasonCodeId" to effectiveReasonCode.toString(),
                    "stampComment" to comment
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
                return null to true
            }
            if (saveResp == null || saveResp.statusCode != 200 || saveResp.body.isBlank()) {
                return StampSubmitResult.Failed(
                    DemoModeHelper.str(context, R.string.stamp_err_save_failed)
                ) to false
            }

            // Varmistetaan vastaus-HTML:stä että leimaussuunta vaihtui
            val oppositeDir = if (eventType == "IN") "OUT" else "IN"
            val controls = parseBottomContainerFragment(saveResp.body)
            val confirmedByFlip = controls != null && controls.nextDirection.equals(oppositeDir, ignoreCase = true)

            // Pikaleimauksessa kuittaus annetaan heti suunnan vaihduttua ja historiarivit päivitetään taustalla
            if (confirmedByFlip && deferHistoryRefresh) {
                val mergedFast = activeState.copy(
                    nextDirection = controls?.nextDirection ?: oppositeDir,
                    punchButtonText = controls?.punchButtonText ?: activeState.punchButtonText,
                    defaultReasonCode = controls?.defaultReasonCode ?: activeState.defaultReasonCode,
                    reasonCodes = controls?.reasonCodes?.takeIf { it.isNotEmpty() } ?: activeState.reasonCodes,
                    fromCache = false
                )
                recordFreshStampingToken(baseUrl, mergedFast)
                NumeronCacheStore.saveCachedStampingState(context, mergedFast)
                context.numeronPrefs()
                    .edit()
                    .putLong(PrefKeys.LAST_VALID_SESSION_MS, System.currentTimeMillis())
                    .apply()
                val appCtx = context.applicationContext
                AppCoroutines.launchIo {
                    val bgMore = fetchMoreStamps(
                        context = appCtx,
                        take = mergedFast.currentTake.coerceAtLeast(6),
                        getMoreStampsUrlPath = mergedFast.getMoreStampsUrl
                    )
                    if (bgMore != null) {
                        val hydrated = mergedFast.copy(
                            latestStamps = bgMore.first,
                            hasMoreStamps = bgMore.second
                        )
                        recordFreshStampingToken(baseUrl, hydrated)
                        NumeronCacheStore.saveCachedStampingState(appCtx, hydrated)
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                    }
                }
                return StampSubmitResult.Success(mergedFast, eventType) to false
            }

            val refreshedMore = fetchMoreStamps(
                context = context,
                take = activeState.currentTake.coerceAtLeast(6),
                getMoreStampsUrlPath = activeState.getMoreStampsUrl
            )
            val newRows = refreshedMore?.first ?: activeState.latestStamps
            val newHasMore = refreshedMore?.second ?: activeState.hasMoreStamps
            val beforeTopId = activeState.latestStamps.firstOrNull()?.rowId.orEmpty()
            val afterTopId = newRows.firstOrNull()?.rowId.orEmpty()
            val confirmedByRow = afterTopId.isNotEmpty() && afterTopId != beforeTopId

            if (confirmedByFlip || confirmedByRow) {
                val merged = activeState.copy(
                    nextDirection = controls?.nextDirection ?: oppositeDir,
                    punchButtonText = controls?.punchButtonText ?: activeState.punchButtonText,
                    defaultReasonCode = controls?.defaultReasonCode ?: activeState.defaultReasonCode,
                    reasonCodes = controls?.reasonCodes?.takeIf { it.isNotEmpty() } ?: activeState.reasonCodes,
                    latestStamps = newRows,
                    hasMoreStamps = newHasMore,
                    fromCache = false
                )
                recordFreshStampingToken(baseUrl, merged)
                NumeronCacheStore.saveCachedStampingState(context, merged)
                context.numeronPrefs()
                    .edit()
                    .putLong(PrefKeys.LAST_VALID_SESSION_MS, System.currentTimeMillis())
                    .apply()
                return StampSubmitResult.Success(merged, eventType) to false
            }

            // Haetaan mahdollinen palvelimen virheilmoitus (GetAlertMessages)
            val alertMsg = fetchAlertMessageText(context, baseUrl)
            if (!alertMsg.isNullOrBlank()) {
                return StampSubmitResult.ValidationRejected(alertMsg) to false
            }

            // Viimeinen varmistus koko sivun uudelleenhakuna
            val verifiedFresh = fetchStampingState(context, forceRefreshSession = false)
            if (verifiedFresh != null) {
                val freshTopId = verifiedFresh.latestStamps.firstOrNull()?.rowId.orEmpty()
                if (verifiedFresh.nextDirection.equals(oppositeDir, ignoreCase = true) ||
                    (freshTopId.isNotEmpty() && freshTopId != beforeTopId)
                ) {
                    return StampSubmitResult.Success(verifiedFresh, eventType) to false
                }
            }

            return StampSubmitResult.Failed(
                DemoModeHelper.str(context, R.string.stamp_err_confirm_auto)
            ) to false
        }

        val (firstResult, needsRetry) = attemptValidateAndSave(state, allowStaleFallback = usedFastCachedState)
        if (firstResult != null) return@withContext firstResult

        if (needsRetry) {
            onStatusUpdate?.invoke(
                DemoModeHelper.str(
                    context,
                    if (usedFastCachedState) R.string.ui_0c032b27 else R.string.stamp_status_refreshing_session
                )
            )
            val freshState = if (usedFastCachedState) {
                fetchStampingState(context, forceRefreshSession = false)
                    ?: fetchStampingState(context, forceRefreshSession = true)
            } else {
                fetchStampingState(context, forceRefreshSession = true)
            }
            if (freshState != null) {
                if (expectedDirection != null && !freshState.nextDirection.equals(expectedDirection, ignoreCase = true)) {
                    return@withContext StampSubmitResult.AlreadyInDirection(freshState.nextDirection)
                }
                val (retryResult, _) = attemptValidateAndSave(freshState, allowStaleFallback = false)
                if (retryResult != null) return@withContext retryResult
            }
        }

        StampSubmitResult.Failed(
            DemoModeHelper.str(context, R.string.stamp_err_session_retry)
        )
    }

    suspend fun performQuickStamp(
        context: Context,
        wantIn: Boolean,
        onStatusUpdate: ((String) -> Unit)? = null
    ): StampSubmitResult {
        val expectedDir = if (wantIn) "IN" else "OUT"
        return performDirectStamp(
            context = context,
            currentState = null,
            reasonCodeId = null,
            comment = "",
            expectedDirection = expectedDir,
            deferHistoryRefresh = true,
            onStatusUpdate = onStatusUpdate
        )
    }

    private suspend fun fetchAlertMessageText(context: Context, baseUrl: String): String? {
        val resp = executeAjaxGet(context, baseUrl, resolveAbsoluteUrl(baseUrl, "/WorktimeStamping/GetAlertMessages"))
        if (resp == null || resp.statusCode != 200 || resp.body.isBlank()) return null
        val doc = Jsoup.parseBodyFragment(resp.body)
        val texts = doc.select(".alert").map { el ->
            el.select("button.close").remove()
            normalizeSpaces(el.text())
        }.filter { it.isNotEmpty() }
        return if (texts.isEmpty()) null else texts.joinToString("\n")
    }

    private data class BottomControlsData(
        val nextDirection: String,
        val punchButtonText: String,
        val defaultReasonCode: Int,
        val reasonCodes: List<StampReasonCode>
    )

    private fun parseBottomContainerFragment(htmlFragment: String): BottomControlsData? {
        val doc = Jsoup.parseBodyFragment(htmlFragment)
        val btn = doc.selectFirst("#punchButton")
        val btnText = normalizeSpaces(btn?.text())
        var nextDir = doc.selectFirst("[data-next-stamp-direction]")
            ?.attr("data-next-stamp-direction")
            ?.trim()
            ?.uppercase()
            .orEmpty()
        if (nextDir != "IN" && nextDir != "OUT") {
            val lower = btnText.lowercase()
            nextDir = when {
                lower.contains("ulos") || WORD_OUT_REGEX.containsMatchIn(lower) -> "OUT"
                lower.contains("sisään") || WORD_IN_REGEX.containsMatchIn(lower) -> "IN"
                else -> ""
            }
        }
        if (nextDir.isEmpty() && btnText.isEmpty()) return null

        val defaultRc = btn?.attr("data-default-reason-code")?.trim()?.toIntOrNull() ?: 0
        val reasonCodes = mutableListOf<StampReasonCode>()
        doc.select(".punch-reason-code-selector ul.dropdown-menu li a[data-reason-code-id]").forEach { a ->
            val rcId = a.attr("data-reason-code-id").trim().toIntOrNull() ?: return@forEach
            val label = normalizeSpaces(a.text())
            if (label.isNotEmpty() && reasonCodes.none { it.id == rcId }) {
                reasonCodes.add(StampReasonCode(rcId, label))
            }
        }
        return BottomControlsData(
            nextDirection = nextDir,
            punchButtonText = btnText,
            defaultReasonCode = defaultRc,
            reasonCodes = reasonCodes
        )
    }

    private fun parseLatestStampsFragment(htmlFragment: String): Pair<List<StampHistoryRow>, Boolean> {
        val doc = Jsoup.parseBodyFragment(htmlFragment)
        val rows = mutableListOf<StampHistoryRow>()
        doc.select("#table-latest-stamps tbody tr, #table-latest-stamps tr").forEach { tr ->
            val rowId = tr.selectFirst("input[name^=RowID_]")?.attr("value")?.trim()
                ?: tr.selectFirst("td.punching-rowid-col")?.text()?.trim()
                ?: ""
            val dayText = normalizeSpaces(tr.selectFirst("td.punching-day-col")?.text())
            val timeText = normalizeSpaces(tr.selectFirst("td.punching-times-col")?.text())
            val dirText = normalizeSpaces(tr.selectFirst("td.punching-direction-col")?.text())
            val typeText = normalizeSpaces(tr.selectFirst("td.punching-type-col")?.text())

            if (dayText.isNotEmpty() || timeText.isNotEmpty() || dirText.isNotEmpty()) {
                val lowerDir = dirText.lowercase()
                val isIn = lowerDir == "sisään" || lowerDir == "in" || lowerDir.startsWith("sisään")
                rows.add(
                    StampHistoryRow(
                        rowId = rowId,
                        dayText = dayText,
                        timeText = timeText,
                        directionText = dirText,
                        isIn = isIn,
                        typeText = typeText
                    )
                )
            }
        }
        val hasMore = doc.selectFirst("#showMoreStampsButton") != null
        return rows to hasMore
    }

    fun parseStampingHtml(html: String): StampingPageState? {
        if (html.isBlank()) return null
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("#LoginForm") != null) return null

        val controls = parseBottomContainerFragment(
            doc.selectFirst("#bottomContainer")?.outerHtml() ?: html
        ) ?: return null

        val shiftTimes = normalizeSpaces(doc.selectFirst(".punching-shift-times")?.text())
        val shiftRawName = normalizeSpaces(doc.selectFirst(".punching-shift-name")?.text())
        val (workplace, details) = NumeronParser.formatShiftBannerLines(shiftRawName)

        val (stamps, hasMore) = parseLatestStampsFragment(
            doc.selectFirst("#latestStampsContainer")?.outerHtml() ?: html
        )
        val token = doc.selectFirst("input[name=__RequestVerificationToken]")?.attr("value")?.trim().orEmpty()
        val saveUrl = doc.selectFirst("#SaveStampUrl")?.attr("value")?.trim().orEmpty()
            .ifEmpty { "/WorktimeStamping/SaveStamp" }
        val validateUrl = doc.selectFirst("#ValidateStampSaveUrl")?.attr("value")?.trim().orEmpty()
            .ifEmpty { "/WorktimeStamping/ValidateStampSave" }
        val moreUrl = doc.selectFirst("#GetMoreStampsUrl")?.attr("value")?.trim().orEmpty()
            .ifEmpty { "/WorktimeStamping/GetMoreStamps" }

        return StampingPageState(
            shiftTimes = shiftTimes,
            shiftWorkplace = workplace,
            shiftDetails = details,
            nextDirection = controls.nextDirection,
            punchButtonText = controls.punchButtonText,
            defaultReasonCode = controls.defaultReasonCode,
            reasonCodes = controls.reasonCodes,
            latestStamps = stamps,
            hasMoreStamps = hasMore,
            currentTake = stamps.size.coerceAtLeast(6),
            verificationToken = token,
            saveStampUrl = saveUrl,
            validateStampSaveUrl = validateUrl,
            getMoreStampsUrl = moreUrl,
            fromCache = false
        )
    }

    private fun toUtcIsoTimestamp(date: LocalDate, time: LocalTime): String {
        return LocalDateTime.of(date, time)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toString()
    }

    private fun parseEditStampPanelHtml(
        htmlFragment: String,
        requestedStampId: Long,
        token: String
    ): StampEditPanelState? {
        val doc = Jsoup.parseBodyFragment(htmlFragment)
        val panel = doc.selectFirst("#stamp-edit-modal, #forgotStampPanel") ?: doc

        val parsedRowId = panel.selectFirst("#stampRowId")?.attr("value")?.trim()?.toLongOrNull()
            ?: requestedStampId

        var currentSummary = ""
        if (parsedRowId > 0L) {
            val strongCur = panel.select("strong").firstOrNull {
                val t = normalizeSpaces(it.text()).lowercase()
                t == "nykyinen leimaus" || t == "current stamp"
            }
            val nextLabel = strongCur?.parent()?.selectFirst("label")
            if (nextLabel != null) {
                currentSummary = normalizeSpaces(nextLabel.text())
            }
        }

        val dirBtnTxt = normalizeSpaces(
            panel.selectFirst("#dropdownMenuStampDirection .forgotten-stamp-direction-button-text")?.text()
                ?: panel.selectFirst("#dropdownMenuStampDirection")?.text()
        ).lowercase()
        val direction = when {
            dirBtnTxt.contains("ulos") || WORD_OUT_REGEX.containsMatchIn(dirBtnTxt) -> "OUT"
            dirBtnTxt.contains("sisään") || WORD_IN_REGEX.containsMatchIn(dirBtnTxt) -> "IN"
            else -> if (parsedRowId > 0L) "OUT" else "IN"
        }

        val reasonCodes = mutableListOf<StampReasonCode>()
        panel.select(".punch-reason-code-selector2 ul.dropdown-menu li a[data-reason-code-id]").forEach { a ->
            val rcId = a.attr("data-reason-code-id").trim().toIntOrNull() ?: return@forEach
            val label = normalizeSpaces(a.text())
            if (label.isNotEmpty() && reasonCodes.none { it.id == rcId }) {
                reasonCodes.add(StampReasonCode(rcId, label))
            }
        }
        val activeRcLabel = normalizeSpaces(panel.selectFirst(".punch-reason-code-button-text2")?.text())
        val selectedRcId = reasonCodes.firstOrNull { it.label.equals(activeRcLabel, ignoreCase = true) }?.id
            ?: reasonCodes.firstOrNull()?.id
            ?: 0

        val dateInput = panel.selectFirst("#NewStampDate")
        val dateText = dateInput?.attr("value")?.trim().orEmpty()
        val isDateLocked = parsedRowId > 0L || (dateInput != null && dateInput.hasAttr("disabled"))

        val timeText = panel.selectFirst("#NewStampTime")?.attr("value")?.trim().orEmpty()
        val commentText = panel.selectFirst("#newStampComment")?.text().orEmpty()

        val errEl = panel.selectFirst("#forgottenStampTimeError")
        val timeWindowHint = normalizeSpaces(errEl?.text()).ifEmpty {
            normalizeSpaces(errEl?.attr("data-initial-text"))
        }
        val canDelete = parsedRowId > 0L && panel.selectFirst("#deleteStampButton") != null

        return StampEditPanelState(
            stampId = parsedRowId,
            currentSummary = currentSummary,
            direction = direction,
            reasonCodes = reasonCodes,
            selectedReasonCodeId = selectedRcId,
            dateText = dateText,
            isDateLocked = isDateLocked,
            timeText = timeText,
            commentText = commentText,
            timeWindowHint = timeWindowHint,
            canDelete = canDelete,
            verificationToken = token
        )
    }

    suspend fun fetchStampEditPanelState(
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
    }

    suspend fun fetchForgottenStampReasonCodes(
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
    }

    suspend fun saveEditedOrMissingStamp(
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
            token = freshState.verificationToken
            validateUrlPath = freshState.validateStampSaveUrl
            saveUrlPath = freshState.saveStampUrl
        }
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_token_missing))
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
            token = refreshed.verificationToken
            validateUrl = resolveAbsoluteUrl(baseUrl, refreshed.validateStampSaveUrl)
            saveUrl = resolveAbsoluteUrl(baseUrl, refreshed.saveStampUrl)
            if (token.isBlank()) {
                return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_token_missing))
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
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_validate_failed))
        }
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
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
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
        }
        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_save_failed))
        }

        invalidateStampEditPanelCache()
        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }

        StampSubmitResult.Success(updated, direction)
    }

    suspend fun deleteStamp(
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
            freshState.verificationToken
        }
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_token_missing))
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
            token = refreshed.verificationToken
            if (token.isBlank()) {
                return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.stamp_err_token_missing))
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
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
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
                ?: return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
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
            return@withContext StampSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))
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
        NumeronCacheStore.removeStampFromArchive(context, stampId)
        StampSubmitResult.Success(updated, "")
    }

    // =========================================================================
    // KALENTERI JA TOIVEET (Vaiheet 1–3)
    // =========================================================================

    suspend fun fetchDayListEntries(
        context: Context,
        anchorDate: LocalDate
    ): List<DayListEntry> = withContext(Dispatchers.IO) {
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val byDate = LinkedHashMap<LocalDate, DayListEntry>()
        val monthsToCheck = listOf(YearMonth.from(weekMonday), YearMonth.from(weekSunday)).distinct()
        for (ym in monthsToCheck) {
            val monthData = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue)
                ?: CalendarSyncHelper.loadCachedShifts(context)?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                }
            if (monthData != null) {
                for ((d, day) in monthData.days) {
                    if (!d.isBefore(weekMonday) && !d.isAfter(weekSunday)) {
                        byDate[d] = DayListEntry(
                            date = d,
                            shifts = day.shifts,
                            absences = day.absences,
                            comments = emptyList(),
                            otherDepartmentTitle = "",
                            otherRequests = emptyList()
                        )
                    }
                }
            }
        }
        if (!DemoModeHelper.isDemoEnabled(context)) {
            val cachedWeek = getCachedDayListWeek(weekMonday)
            if (cachedWeek != null) {
                byDate.clear()
                for (entry in cachedWeek) {
                    byDate[entry.date] = entry
                }
            } else {
                val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
                if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {
                    val liveEntries = NumeronParser.fetchDayListRange(context, baseUrl, anchorDate)
                    if (liveEntries.isNotEmpty()) {
                        putCachedDayListWeek(weekMonday, liveEntries)
                        byDate.clear()
                        for (entry in liveEntries) {
                            byDate[entry.date] = entry
                        }
                    }
                }
            }
        }
        val result = ArrayList<DayListEntry>(7)
        var cur = weekMonday
        while (!cur.isAfter(weekSunday)) {
            result.add(
                byDate[cur] ?: DayListEntry(
                    date = cur,
                    shifts = emptyList(),
                    absences = emptyList(),
                    comments = emptyList(),
                    otherDepartmentTitle = "",
                    otherRequests = emptyList()
                )
            )
            cur = cur.plusDays(1)
        }
        result
    }

    private fun dayListWeekKey(weekMonday: LocalDate): String =
        "$weekMonday|${SessionCookieStore.sessionEpoch}"

    private fun getCachedDayListWeek(weekMonday: LocalDate): List<DayListEntry>? {
        val key = dayListWeekKey(weekMonday)
        val nowMs = System.currentTimeMillis()
        synchronized(periodOtherReqLock) {
            val entry = dayListWeekCache[key] ?: return null
            if (nowMs - entry.second <= PERIOD_OTHER_REQ_TTL_MS) {
                return entry.first
            }
            dayListWeekCache.remove(key)
            return null
        }
    }

    private fun putCachedDayListWeek(weekMonday: LocalDate, entries: List<DayListEntry>) {
        if (entries.isEmpty()) return
        val key = dayListWeekKey(weekMonday)
        synchronized(periodOtherReqLock) {
            dayListWeekCache[key] = entries to System.currentTimeMillis()
            while (dayListWeekCache.size > 18) {
                val oldest = dayListWeekCache.keys.firstOrNull() ?: break
                dayListWeekCache.remove(oldest)
            }
        }
    }

    private fun periodOtherReqKey(context: Context, periodStart: LocalDate, periodEnd: LocalDate): String =
        "$periodStart|$periodEnd|${SessionCookieStore.sessionEpoch}|${DemoModeHelper.isDemoEnabled(context)}"

    private fun buildDemoPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary {
        val seed = (periodStart.toEpochDay() * 13L).toInt()
        val offsetsAndCounts = listOf(
            2L to 2,
            4L to 6,
            5L to 4,
            9L to 1,
            11L to 3,
            12L to 7,
            16L to 2,
            18L to 5
        )
        val days = ArrayList<PeriodOtherRequestDay>()
        for ((idx, pair) in offsetsAndCounts.withIndex()) {
            val d = periodStart.plusDays((pair.first + ((seed + idx) and 1)).coerceAtMost(20L))
            if (!d.isAfter(periodEnd) && days.none { it.date == d }) {
                days.add(PeriodOtherRequestDay(date = d, totalCount = pair.second))
            }
        }
        return PeriodOtherRequestsSummary(
            departmentTitle = DemoModeHelper.resolveHomeUnitName(context),
            days = days.sortedBy { it.date }
        )
    }

    fun getCachedPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return buildDemoPeriodOtherRequests(context, periodStart, periodEnd)
        }
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        val nowMs = System.currentTimeMillis()
        synchronized(periodOtherReqLock) {
            val entry = periodOtherReqCache[key] ?: return null
            if (nowMs - entry.second <= PERIOD_OTHER_REQ_TTL_MS) {
                return entry.first
            }
            periodOtherReqCache.remove(key)
            return null
        }
    }

    suspend fun fetchPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return@withContext buildDemoPeriodOtherRequests(context, periodStart, periodEnd)
        }
        getCachedPeriodOtherRequests(context, periodStart, periodEnd)?.let { return@withContext it }
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) {
            return@withContext null
        }
        val result = NumeronParser.fetchPeriodDayListWithOtherRequests(context, baseUrl, periodStart, periodEnd)
            ?: return@withContext null
        val fetched = result.summary
        val nowMs = System.currentTimeMillis()
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        synchronized(periodOtherReqLock) {
            periodOtherReqCache[key] = fetched to nowMs
            while (periodOtherReqCache.size > 12) {
                val oldest = periodOtherReqCache.keys.firstOrNull() ?: break
                periodOtherReqCache.remove(oldest)
            }
            for ((wkMon, entries) in result.entriesByWeekMonday) {
                if (entries.isNotEmpty()) {
                    dayListWeekCache[dayListWeekKey(wkMon)] = entries to nowMs
                }
            }
            while (dayListWeekCache.size > 18) {
                val oldest = dayListWeekCache.keys.firstOrNull() ?: break
                dayListWeekCache.remove(oldest)
            }
        }
        fetched
    }

    suspend fun fetchMonthCalendarHtml(context: Context, year: Int, month: Int): String? =
        withContext(Dispatchers.IO) {
            if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isBlank()) return@withContext null
            val url = "$baseUrl/Calendar/Month?month=$month&year=$year"
            val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(url))?.firstOrNull()
            if (html != null) {
                extractAndSaveMaxSessionTime(context, html)
            }
            html
        }
}
