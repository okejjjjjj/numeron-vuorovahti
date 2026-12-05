package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.time.LocalDateTime
import org.json.JSONArray

object NumeronApiClient {

    private const val PREFS_NAME = "NumeronPrefs"

    private val MAX_SESSION_REGEX = Regex("maxSessionTimeInMilliseconds\\s*=\\s*(\\d+)")
    private val DOTNET_DATE_REGEX = Regex("/Date\\((-?\\d+)\\)/")
    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\d{4}-\\d{2}-\\d{2})")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val WORD_OUT_REGEX = Regex("\\bout\\b")
    private val WORD_IN_REGEX = Regex("\\bin\\b")
    private val BULLETINS_WIDGET_BLOCK_REGEX = Regex(
        "\\{\\s*\"Model\"\\s*:\\s*\\{[^}]*\"WidgetName\"\\s*:\\s*\"Bulletins\"[^}]*\\}[^}]*\\}",
        RegexOption.IGNORE_CASE
    )
    private val WIDGET_ID_IN_BLOCK_REGEX = Regex("\"WidgetId\"\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val WIDGET_URL_IN_BLOCK_REGEX = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)

    private data class SimpleHttpResponse(
        val statusCode: Int,
        val body: String,
        val location: String = ""
    )

    private fun normalizeSpaces(text: String?): String =
        text?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()

    private fun optCleanString(obj: JSONObject, key: String, fallback: String = ""): String {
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
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("server_session_expiry_ms", expiryMs)
                .putLong("last_valid_session_ms", nowMs)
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

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val serverExpiryMs = prefs.getLong("server_session_expiry_ms", 0L)
        if (serverExpiryMs > 0L) {
            val bufferMs = if (isAutoStamping) 15L * 60_000L else 10L * 60_000L
            return nowMs < (serverExpiryMs - bufferMs)
        }

        val lastSessionMs = prefs.getLong("last_valid_session_ms", 0L)
        val maxAgeMs = if (isAutoStamping) 10L * 60_000L else 4L * 60L * 60_000L
        return lastSessionMs > 0L && (nowMs - lastSessionMs) <= maxAgeMs
    }

    private fun resolveAbsoluteUrl(baseUrl: String, pathOrUrl: String): String {
        val clean = pathOrUrl.trim()
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        return baseUrl.trimEnd('/') + if (clean.startsWith("/")) clean else "/$clean"
    }

    private fun formEncode(params: List<Pair<String, String>>): String {
        return params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
    }

    private fun executeAjaxRequest(
        context: Context,
        baseUrl: String,
        urlString: String,
        method: String,
        body: String? = null,
        accept: String = "text/html, */*; q=0.01",
        refererPath: String = "/WorktimeStamping"
    ): SimpleHttpResponse? {
        var conn: HttpURLConnection? = null
        return try {
            val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
            if (cookies.isNullOrBlank()) return null

            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                setRequestProperty("Cookie", cookies)
                setRequestProperty("Accept", accept)
                setRequestProperty("X-Requested-With", "XMLHttpRequest")
                setRequestProperty("Referer", resolveAbsoluteUrl(baseUrl, refererPath))
                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)
                connectTimeout = 15_000
                readTimeout = 15_000

                if (method == "POST" && body != null) {
                    val origin = try {
                        val u = URL(baseUrl)
                        val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                        "${u.protocol}://${u.host}$portPart"
                    } catch (_: Exception) {
                        baseUrl.trimEnd('/')
                    }
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("Origin", origin)
                    doOutput = true
                }
            }

            if (method == "POST" && body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body)
                    writer.flush()
                }
            }

            val code = conn.responseCode
            val location = conn.getHeaderField("Location").orEmpty()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            // Päivitetään mahdolliset Set-Cookie-otsikot natiiviin SessionCookieStoreen (myös GET-pyynnöistä)
            val setCookies = conn.headerFields
                .filterKeys { it != null && it.equals("Set-Cookie", ignoreCase = true) }
                .values
                .flatten()
            if (setCookies.isNotEmpty()) {
                SessionCookieStore.mergeFromSetCookieHeaders(context, baseUrl, setCookies)
            }

            SimpleHttpResponse(statusCode = code, body = text, location = location)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun executeAjaxPost(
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

    private fun executeAjaxGet(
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

    private fun isSessionExpiredResponse(resp: SimpleHttpResponse?): Boolean {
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
        extractAndSaveMaxSessionTime(context, html)
        val parsed = parseStampingHtml(html) ?: return@withContext null
        saveCachedStampingState(context, parsed)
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
        onStatusUpdate: ((String) -> Unit)? = null
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val en = DemoModeHelper.isEnglish(context)
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext StampSubmitResult.Failed(
                if (en) "Organization not configured" else "Organisaatiotunnus puuttuu"
            )
        }
        if (BackgroundAuthHelper.isCredentialBlocked(context)) {
            return@withContext StampSubmitResult.Failed(
                if (en) "Check username and password in Settings" else "Tarkista käyttäjätunnus ja salasana asetuksista"
            )
        }

        // Haetaan tuore tila jos sitä ei ole tai token puuttuu tai kyse on automaattileimauksesta
        var state = currentState
        if (state == null || state.verificationToken.isBlank() || state.fromCache || expectedDirection != null) {
            if (!isSessionLikelyValid(context, baseUrl, isAutoStamping = expectedDirection != null)) {
                onStatusUpdate?.invoke(if (en) "Signing in…" else "Kirjaudutaan sisään…")
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            }
            onStatusUpdate?.invoke(if (en) "Checking stamp status…" else "Haetaan leimaustilaa…")
            state = fetchStampingState(context, forceRefreshSession = false)
                ?: fetchStampingState(context, forceRefreshSession = true)
        }

        if (state == null) {
            return@withContext StampSubmitResult.Failed(
                if (en) "Could not load time stamping" else "Leimaussivun lataus epäonnistui",
                fallbackToWebView = true
            )
        }

        if (state.nextDirection != "IN" && state.nextDirection != "OUT") {
            return@withContext StampSubmitResult.Failed(
                if (en) "Could not detect stamp direction" else "Leimaussuuntaa ei tunnistettu",
                fallbackToWebView = true
            )
        }

        if (expectedDirection != null && !state.nextDirection.equals(expectedDirection, ignoreCase = true)) {
            return@withContext StampSubmitResult.AlreadyInDirection(state.nextDirection)
        }

        val eventType = state.nextDirection
        val effectiveReasonCode = reasonCodeId ?: state.defaultReasonCode
        val validateUrl = resolveAbsoluteUrl(baseUrl, state.validateStampSaveUrl)
        val saveUrl = resolveAbsoluteUrl(baseUrl, state.saveStampUrl)

        suspend fun attemptValidateAndSave(activeState: StampingPageState): Pair<StampSubmitResult?, Boolean> {
            val token = activeState.verificationToken
            if (token.isBlank()) {
                return StampSubmitResult.Failed(
                    if (en) "Security token missing" else "Turvatunniste puuttuu",
                    fallbackToWebView = true
                ) to false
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
                return StampSubmitResult.Failed(
                    if (en) "Stamp validation failed" else "Leimauksen tarkistus epäonnistui",
                    fallbackToWebView = true
                ) to false
            }

            val trimmedVal = valResp.body.trim()
            if (trimmedVal.startsWith("{")) {
                try {
                    val obj = JSONObject(trimmedVal)
                    if (obj.has("success") && !obj.optBoolean("success", true)) {
                        val msg = optCleanString(obj, "message")
                            .ifEmpty { if (en) "Stamping is not allowed right now." else "Leimaus ei ole juuri nyt sallittu." }
                        return StampSubmitResult.ValidationRejected(msg) to false
                    }
                } catch (_: Exception) {
                }
            }

            // 2. SaveStamp
            val dirLabel = if (en) {
                if (eventType == "IN") "In" else "Out"
            } else {
                if (eventType == "IN") "Sisään" else "Ulos"
            }
            onStatusUpdate?.invoke(if (en) "Sending stamp ($dirLabel)…" else "Lähetetään leimaus ($dirLabel)…")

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
                    if (en) "Could not save stamp" else "Leimauksen tallennus epäonnistui",
                    fallbackToWebView = true
                ) to false
            }

            // Varmistetaan vastaus-HTML:stä että leimaussuunta vaihtui
            val oppositeDir = if (eventType == "IN") "OUT" else "IN"
            val controls = parseBottomContainerFragment(saveResp.body)
            val confirmedByFlip = controls != null && controls.nextDirection.equals(oppositeDir, ignoreCase = true)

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
                saveCachedStampingState(context, merged)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("last_valid_session_ms", System.currentTimeMillis())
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
                if (en) "Could not confirm stamp automatically" else "Leimausta ei voitu vahvistaa automaattisesti",
                fallbackToWebView = false
            ) to false
        }

        val (firstResult, needsReauth) = attemptValidateAndSave(state)
        if (firstResult != null) return@withContext firstResult

        if (needsReauth) {
            onStatusUpdate?.invoke(if (en) "Refreshing session…" else "Uusitaan istuntoa…")
            val freshState = fetchStampingState(context, forceRefreshSession = true)
            if (freshState != null) {
                if (expectedDirection != null && !freshState.nextDirection.equals(expectedDirection, ignoreCase = true)) {
                    return@withContext StampSubmitResult.AlreadyInDirection(freshState.nextDirection)
                }
                val (retryResult, _) = attemptValidateAndSave(freshState)
                if (retryResult != null) return@withContext retryResult
            }
        }

        StampSubmitResult.Failed(
            if (en) "Session expired – please try again" else "Istunto vanhentunut – kokeile uudelleen",
            fallbackToWebView = true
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
            onStatusUpdate = onStatusUpdate
        )
    }

    private fun fetchAlertMessageText(context: Context, baseUrl: String): String? {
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
        val en = DemoModeHelper.isEnglish(context)
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext StampSubmitResult.Failed(if (en) "Organization not configured" else "Organisaatiotunnus puuttuu")
        }

        val freshState = fetchStampingState(context, forceRefreshSession = false)
            ?: fetchStampingState(context, forceRefreshSession = true)
            ?: return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")

        val token = freshState.verificationToken
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(if (en) "Security token missing" else "Turvatunniste puuttuu")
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
        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Validation failed" else "Leimauksen tarkistus epäonnistui")
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { if (en) "Stamp is not valid for this time." else "Leimaus ei kelpaa valitulle ajalle." }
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
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }
        if (saveResp == null || saveResp.statusCode !in 200..299) {
            return@withContext StampSubmitResult.Failed(if (en) "Could not save stamp" else "Leimauksen tallennus epäonnistui")
        }

        val alertMsg = fetchAlertMessageText(context, baseUrl)
        val updated = fetchStampingState(context, forceRefreshSession = false)
        if (isErrorAlertMessage(alertMsg)) {
            return@withContext StampSubmitResult.ValidationRejected(alertMsg.orEmpty())
        }

        StampSubmitResult.Success(updated, direction, alertMsg.orEmpty())
    }

    suspend fun deleteStamp(
        context: Context,
        stampId: Long,
        comment: String
    ): StampSubmitResult = withContext(Dispatchers.IO) {
        val en = DemoModeHelper.isEnglish(context)
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || stampId <= 0L) {
            return@withContext StampSubmitResult.Failed(if (en) "Invalid stamp" else "Virheellinen leimaus")
        }

        val freshState = fetchStampingState(context, forceRefreshSession = false)
            ?: fetchStampingState(context, forceRefreshSession = true)
            ?: return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")

        val token = freshState.verificationToken
        if (token.isBlank()) {
            return@withContext StampSubmitResult.Failed(if (en) "Security token missing" else "Turvatunniste puuttuu")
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
        ) ?: return@withContext StampSubmitResult.Failed(if (en) "Delete validation failed" else "Poiston tarkistus epäonnistui")
        if (isSessionExpiredResponse(valResp)) {
            return@withContext StampSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        val trimmedVal = valResp.body.trim()
        if (trimmedVal.startsWith("{")) {
            try {
                val obj = JSONObject(trimmedVal)
                if (obj.has("success") && !obj.optBoolean("success", true)) {
                    val msg = optCleanString(obj, "message")
                        .ifEmpty { if (en) "This stamp cannot be deleted." else "Tätä leimausta ei voi poistaa." }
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
        StampSubmitResult.Success(updated, "", alertMsg.orEmpty())
    }

    // =========================================================================
    // TOIVELOMAKKEEN NATIIVI HAKU JA LÄHETYS (/PersonRequests/Edit)
    // =========================================================================

    private fun parseRequestFormHtml(html: String, fallbackUrl: String): RequestFormState? {
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("#LoginForm") != null) return null
        val form = doc.selectFirst("form[action*=/PersonRequests/Edit], form") ?: return null

        val actionUrl = form.attr("action").trim().ifEmpty { fallbackUrl }
        val hiddenFields = LinkedHashMap<String, String>()
        form.select("input[type=hidden]").forEach { inp ->
            val name = inp.attr("name").trim()
            if (name.isNotEmpty()) {
                hiddenFields[name] = inp.attr("value")
            }
        }

        val rowId = hiddenFields["RowId"]?.toIntOrNull() ?: 0
        val statusCode = hiddenFields["Status"]?.toIntOrNull() ?: 10

        val statusPrimary = normalizeSpaces(doc.selectFirst(".status-panel .status-primary-content")?.text())
        val statusSecondary = normalizeSpaces(doc.selectFirst(".status-panel .status-secondary-content")?.text())
        val statusText = listOf(statusPrimary, statusSecondary).filter { it.isNotEmpty() }.joinToString(" • ")

        val typeSelect = form.selectFirst("#PersonRequestTypeId")
        val isTypeReadOnly = typeSelect?.hasAttr("readonly") == true || typeSelect?.hasAttr("disabled") == true
        val requestTypes = mutableListOf<RequestTypeOption>()
        var selectedTypeId = 0
        typeSelect?.select("option")?.forEach { opt ->
            val id = opt.attr("value").trim().toIntOrNull() ?: 0
            val label = normalizeSpaces(opt.text())
            if (id > 0 && label.isNotEmpty()) {
                requestTypes.add(RequestTypeOption(id, label))
                if (opt.hasAttr("selected")) {
                    selectedTypeId = id
                }
            }
        }
        if (selectedTypeId == 0) {
            selectedTypeId = doc.selectFirst("script[id='PersonRequestData.js']")?.attr("data-type-rowid")?.toIntOrNull()
                ?: requestTypes.firstOrNull()?.id
                ?: 0
        }

        val dataScript = doc.selectFirst("script[id='PersonRequestData.js']")
        val isFullDayOnly = dataScript?.attr("data-type-fulldayonly")?.equals("True", ignoreCase = true) == true
        val isOneDayOnly = dataScript?.attr("data-type-onedayonly")?.equals("True", ignoreCase = true) == true
        val setupFullDayOn = dataScript?.attr("data-setup-fulldayswitchbuttonon")?.equals("True", ignoreCase = true) == true
        val setupFullDayCss = dataScript?.attr("data-setup-fulldayswitchbuttoncssclass").orEmpty()
        val setupTimeFromRo = dataScript?.attr("data-setup-timefromreadonly")?.equals("True", ignoreCase = true) == true
        val setupDateToRo = dataScript?.attr("data-setup-datetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupTimeToRo = dataScript?.attr("data-setup-timetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupMessage = normalizeSpaces(dataScript?.attr("data-setup-message"))
        val paymentLockMessage = normalizeSpaces(dataScript?.attr("data-payment-lockmessage"))

        val fullDayContainerHidden = form.selectFirst("#FullDaySwitchContainer")?.hasClass("hidden") == true
        val fullDaySwitchEl = form.selectFirst("#FullDaySwitch")
        val isFullDay = isFullDayOnly ||
            setupFullDayOn ||
            hiddenFields["FullDayStatusInView"]?.equals("True", ignoreCase = true) == true ||
            fullDaySwitchEl?.hasClass("active") == true

        val showFullDaySwitch = !isFullDayOnly &&
            !fullDayContainerHidden &&
            !setupFullDayCss.contains("hidden", ignoreCase = true)

        val dateFromInput = form.selectFirst("#DateFromInput")
        val timeFromInput = form.selectFirst("#TimeFromInput")
        val dateToInput = form.selectFirst("#DateToInput")
        val timeToInput = form.selectFirst("#TimeToInput")
        val infoArea = form.selectFirst("#InfoTextArea")

        val dateFromText = dateFromInput?.attr("value")?.trim().orEmpty()
        val rawTimeFrom = timeFromInput?.attr("value")?.trim().orEmpty()
        val dateToText = dateToInput?.attr("value")?.trim().orEmpty()
        val rawTimeTo = timeToInput?.attr("value")?.trim().orEmpty()

        fun trimSeconds(t: String): String {
            val parts = t.split(":")
            return if (parts.size >= 2) "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}" else t
        }

        val isDateToReadOnly = isOneDayOnly || setupDateToRo || dateToInput?.hasAttr("readonly") == true
        val isTimeFromReadOnly = setupTimeFromRo || timeFromInput?.hasAttr("readonly") == true
        val isTimeToReadOnly = setupTimeToRo || timeToInput?.hasAttr("readonly") == true

        val saveBtn = form.selectFirst("#SaveSingleRequestBtn")
        val removeBtn = form.selectFirst("#RemoveSingleRequestBtn")
        val canSave = saveBtn != null && !saveBtn.hasClass("disabled") && !isTypeReadOnly
        val canDelete = rowId > 0 && removeBtn != null && !removeBtn.hasClass("hidden") && !removeBtn.hasClass("disabled")

        return RequestFormState(
            actionUrl = actionUrl,
            hiddenFields = hiddenFields,
            rowId = rowId,
            statusCode = statusCode,
            statusText = statusText,
            requestTypes = requestTypes,
            selectedTypeId = selectedTypeId,
            isTypeReadOnly = isTypeReadOnly,
            isFullDay = isFullDay,
            showFullDaySwitch = showFullDaySwitch,
            isFullDayOnly = isFullDayOnly,
            isOneDayOnly = isOneDayOnly,
            isDateToReadOnly = isDateToReadOnly,
            isTimeFromReadOnly = isTimeFromReadOnly,
            isTimeToReadOnly = isTimeToReadOnly,
            dateFromText = dateFromText,
            timeFromText = trimSeconds(rawTimeFrom).ifEmpty { "08:00" },
            dateToText = dateToText.ifEmpty { dateFromText },
            timeToText = trimSeconds(rawTimeTo).ifEmpty { "16:00" },
            infoText = infoArea?.text().orEmpty(),
            setupMessage = setupMessage,
            paymentLockMessage = paymentLockMessage,
            canSave = canSave,
            canDelete = canDelete
        )
    }

    suspend fun fetchRequestFormState(
        context: Context,
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val targetUrl = if (requestId != null && requestId > 0) {
            "$baseUrl/PersonRequests/Edit/$requestId"
        } else {
            val params = mutableListOf<String>()
            if (preselectedDate != null) {
                params.add("calendarView=Month")
                params.add("returnValue=$preselectedDate")
            }
            if (preselectedTypeId != null && preselectedTypeId > 0) {
                params.add("requestTypeId=$preselectedTypeId")
            }
            if (params.isEmpty()) "$baseUrl/PersonRequests/Edit"
            else "$baseUrl/PersonRequests/Edit?${params.joinToString("&")}"
        }

        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(targetUrl))?.firstOrNull()
            ?: return@withContext null
        parseRequestFormHtml(html, targetUrl)
    }

    suspend fun submitRequestForm(
        context: Context,
        formState: RequestFormState,
        selectedTypeId: Int,
        isFullDay: Boolean,
        dateFromText: String,
        timeFromText: String,
        dateToText: String,
        timeToText: String,
        infoText: String,
        isDelete: Boolean = false
    ): RequestSubmitResult = withContext(Dispatchers.IO) {
        val en = DemoModeHelper.isEnglish(context)
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext RequestSubmitResult.Failed(if (en) "Organization not configured" else "Organisaatiotunnus puuttuu")
        }

        fun ensureSeconds(hhmm: String, fallback: String): String {
            val clean = hhmm.trim().ifEmpty { fallback }
            val parts = clean.split(":")
            return when {
                parts.size >= 3 -> clean
                parts.size == 2 -> "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}:00"
                else -> "$fallback:00"
            }
        }

        val effectiveDateTo = if (formState.isOneDayOnly) dateFromText else dateToText
        val fullDayBoolStr = if (isFullDay) "true" else "false"
        val fullDayCapStr = if (isFullDay) "True" else "False"

        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in formState.hiddenFields) {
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
        params.add("SeriesDateTo" to (formState.hiddenFields["SeriesDateTo"] ?: "02.01.0001"))
        params.add("Monday" to "false")
        params.add("Tuesday" to "false")
        params.add("Wednesday" to "false")
        params.add("Thursday" to "false")
        params.add("Friday" to "false")
        params.add("Saturday" to "false")
        params.add("Sunday" to "false")
        params.add("SeriesWeekRecurrence" to "0")
        params.add("FullDay" to fullDayBoolStr)
        params.add("DateFrom" to dateFromText)
        params.add("TimeFrom" to if (isFullDay) "00:00:00" else ensureSeconds(timeFromText, "08:00"))
        params.add("DateTo" to effectiveDateTo)
        params.add("TimeTo" to if (isFullDay) "00:00:00" else ensureSeconds(timeToText, "16:00"))
        params.add("Info" to infoText)
        if (isDelete) {
            params.add("action:Remove" to "Poista")
        } else {
            params.add("action:Edit" to "Tallenna")
        }

        val postUrl = resolveAbsoluteUrl(baseUrl, formState.actionUrl)
        val encoded = formEncode(params)

        var resp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = postUrl,
            body = encoded,
            accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            refererPath = formState.actionUrl
        )
        if (isSessionExpiredResponse(resp)) {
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
        }

        if (resp.statusCode in 200..299) {
            val doc = Jsoup.parse(resp.body)
            if (doc.selectFirst("#PersonRequestTypeId") == null) {
                return@withContext RequestSubmitResult.Success()
            }
            val errSelectors = listOf(
                ".alert-danger",
                "#ValidatorForStartEndMessageDiv",
                "#OrgLockMessageDiv",
                "#PublishedPeriodsMessageDiv",
                "#PaymentLockMessageDiv",
                "#ValidatorForPersonRequestTypeDiv",
                ".validation-summary-errors",
                ".field-validation-error"
            )
            val errors = mutableListOf<String>()
            for (sel in errSelectors) {
                doc.select(sel).forEach { el ->
                    el.select("button.close").remove()
                    val t = normalizeSpaces(el.text())
                    if (t.isNotEmpty() && t != "Pakollinen kenttä)" && t !in errors) {
                        errors.add(t)
                    }
                }
            }
            val errMsg = errors.joinToString("\n")
                .ifEmpty { if (en) "Could not save request. Check dates and type." else "Toivetta ei voitu tallentaa. Tarkista päivät ja toivetyyppi." }
            return@withContext RequestSubmitResult.Rejected(errMsg)
        }

        RequestSubmitResult.Failed(if (en) "Server error (${resp.statusCode})" else "Palvelinvirhe (${resp.statusCode})")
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
            val monthData = loadMonthDisplayCache(context, ym.year, ym.monthValue)
                ?: CalendarSyncHelper.loadCachedShifts(context)?.let {
                    buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                }
            if (monthData != null) {
                for ((d, day) in monthData.days) {
                    if (!d.isBefore(weekMonday) && !d.isAfter(weekSunday)) {
                        byDate[d] = DayListEntry(
                            date = d,
                            weekLabel = "",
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
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {
                var cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                var liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                if (liveEntries.isEmpty() && BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                    cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                    liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                }
                if (liveEntries.isNotEmpty()) {
                    byDate.clear()
                    for (entry in liveEntries) {
                        byDate[entry.date] = entry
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
                    weekLabel = "",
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

    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult =
        withContext(Dispatchers.IO) {
            val en = DemoModeHelper.isEnglish(context)
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isBlank()) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Organization not configured" else "Organisaatio puuttuu"
                )
            }
            if (BackgroundAuthHelper.isCredentialBlocked(context)) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Check credentials in Settings" else "Tarkista tunnukset asetuksista"
                )
            }

            if (!isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            }

            var json = executeRequestsPost(context, baseUrl, filter)
            if (json == null) {
                val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
                if (reauthed) {
                    json = executeRequestsPost(context, baseUrl, filter)
                }
            }

            if (json == null) {
                val cached = loadCachedRequests(context, filter)
                return@withContext if (cached != null) {
                    RequestsFetchResult(
                        cached,
                        fromCache = true,
                        errorMessage = if (en) "Showing cached data" else "Näytetään välimuisti"
                    )
                } else {
                    RequestsFetchResult(
                        null,
                        errorMessage = if (en) "Failed to load requests" else "Toiveiden haku epäonnistui"
                    )
                }
            }

            val parsed = parseRequestsJson(context, json)
            if (parsed != null) {
                NumeronCacheStore.saveCachedRequestsJson(context, filter, json, parsed)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("last_valid_session_ms", System.currentTimeMillis())
                    .apply()
                RequestsFetchResult(parsed, fromCache = false)
            } else {
                RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Failed to parse response" else "Vastauksen lukeminen epäonnistui"
                )
            }
        }

    private fun executeRequestsPost(context: Context, baseUrl: String, filter: String): String? {
        val safeFilter = ShiftDomainUtils.normalizeRequestFilter(filter)
        val resp = executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = "$baseUrl/PersonRequests/Read",
            body = "sort=&page=1&pageSize=100&group=&filter=&selectedFilter=$safeFilter",
            accept = "application/json, text/javascript, */*; q=0.01",
            refererPath = "/PersonRequests/List"
        ) ?: return null
        if (resp.statusCode != 200) return null
        return if (resp.body.trim().startsWith("{")) resp.body else null
    }

    fun parseRequestsJson(context: Context, jsonStr: String): List<PersonRequestItem>? {
        return try {
            val root = JSONObject(jsonStr)
            val dataArray = root.optJSONArray("data") ?: root.optJSONArray("Data") ?: return emptyList()
            val en = DemoModeHelper.isEnglish(context)
            val list = ArrayList<PersonRequestItem>(dataArray.length())

            for (i in 0 until dataArray.length()) {
                val item = dataArray.optJSONObject(i) ?: continue
                val id = item.optInt("Id", -1).let { if (it > 0) it else item.optInt("RowId", -1) }
                if (id <= 0) continue

                val rawStatus = optCleanString(item, "Status").toIntOrNull()
                    ?: optCleanString(item, "StatusId").toIntOrNull()
                    ?: item.optInt("Status", -1).let { if (it > 0) it else item.optInt("StatusId", -1) }
                val rawDesc = optCleanString(item, "StatusDescription")
                val statusCode = resolveStatusCode(rawStatus, rawDesc)
                val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(statusCode, en) }

                val type = optCleanString(item, "Type", if (en) "Request" else "Toive")
                val dateFrom = parseLocalDate(optCleanString(item, "DateFrom"))
                val dateTo = parseLocalDate(optCleanString(item, "DateTo"))
                val timeFromText = parseTimeSpan(item.optJSONObject("TimeFromTimeSpan"))
                val timeToText = parseTimeSpan(item.optJSONObject("TimeToTimeSpan"))
                val info = optCleanString(item, "Info")
                val belongsToSeries = item.optBoolean("BelongsToSeries", false)
                val approvedBy = optCleanString(item, "ApprovedBy")
                val approvedDateMs = parseDotNetDateMs(optCleanString(item, "ApprovedDate"))

                list.add(
                    PersonRequestItem(
                        id = id,
                        type = type,
                        dateFrom = dateFrom,
                        dateTo = dateTo,
                        timeFromText = timeFromText,
                        timeToText = timeToText,
                        info = info,
                        statusCode = statusCode,
                        statusDescription = statusDesc,
                        belongsToSeries = belongsToSeries,
                        approvedBy = approvedBy,
                        approvedDateMs = approvedDateMs
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveStatusCode(rawStatus: Int, statusDesc: String): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val lower = statusDesc.trim().lowercase()
        if (lower.isEmpty()) return rawStatus
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    private fun fallbackStatusLabel(statusId: Int, en: Boolean): String = when (statusId) {
        10 -> if (en) "Pending" else "Odottaa käsittelyä"
        40 -> if (en) "Partially approved" else "Osittain hyväksytty"
        50 -> if (en) "Approved" else "Hyväksytty"
        80 -> if (en) "Rejected" else "Hylätty"
        else -> ""
    }

    private fun parseDotNetDateMs(raw: String): Long? {
        val match = DOTNET_DATE_REGEX.find(raw.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun parseLocalDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val ms = parseDotNetDateMs(trimmed)
        if (ms != null) {
            return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        }
        val iso = ISO_DATE_PREFIX_REGEX.find(trimmed)?.groupValues?.get(1)
        if (iso != null) {
            return try {
                LocalDate.parse(iso)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun parseTimeSpan(obj: JSONObject?): String {
        if (obj == null) return ""
        val hours = obj.optInt("Hours", 0)
        val minutes = obj.optInt("Minutes", 0)
        if (hours == 0 && minutes == 0) return ""
        return String.format(Locale.US, "%02d:%02d", hours, minutes)
    }


    // =========================================================================
    // ETUSIVUN TIEDOTTEET (/Widget/GetBulletinsData)
    // =========================================================================

    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? {
        val trimmed = jsonStr.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val arr: JSONArray = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("Data")
                        ?: root.optJSONArray("data")
                        ?: root.optJSONArray("Bulletins")
                        ?: root.optJSONArray("bulletins")
                        ?: root.optJSONArray("items")
                        ?: return null
                }
                else -> return null
            }
            val result = ArrayList<BulletinItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = optCleanString(obj, "Name")
                    .ifEmpty { optCleanString(obj, "Title") }
                    .ifEmpty { optCleanString(obj, "name") }
                    .ifEmpty { optCleanString(obj, "title") }
                val dateText = optCleanString(obj, "Date")
                    .ifEmpty { optCleanString(obj, "date") }
                val htmlBody = optCleanString(obj, "Comment")
                    .ifEmpty { optCleanString(obj, "Description") }
                    .ifEmpty { optCleanString(obj, "Body") }
                    .ifEmpty { optCleanString(obj, "comment") }
                if (title.isNotEmpty() || htmlBody.isNotEmpty()) {
                    result.add(
                        BulletinItem(
                            title = title,
                            dateText = dateText,
                            htmlBody = htmlBody
                        )
                    )
                }
            }
            result
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun discoverBulletinsWidget(context: Context, baseUrl: String): Pair<Int, String>? {
        val dashUrl = "$baseUrl/InfraDashboardNew.aspx"
        val dashHtml = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(dashUrl))?.firstOrNull()
            ?: return null
        extractAndSaveMaxSessionTime(context, dashHtml)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val block = BULLETINS_WIDGET_BLOCK_REGEX.find(dashHtml)?.value
        if (block != null) {
            val widgetId = WIDGET_ID_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val widgetUrl = WIDGET_URL_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)
                ?.ifBlank { "/Widget/GetBulletinsData" }
                ?: "/Widget/GetBulletinsData"
            if (widgetId != null && widgetId > 0) {
                prefs.edit()
                    .putString("bulletins_widget_base_url", baseUrl)
                    .putInt("bulletins_widget_id", widgetId)
                    .putString("bulletins_widget_url", widgetUrl)
                    .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                    .apply()
                return widgetId to widgetUrl
            }
        }

        val validDashboard = dashHtml.contains("InfraDashboardNew", ignoreCase = true) ||
            dashHtml.contains("ReactDOM.render", ignoreCase = true) ||
            dashHtml.contains("navbar-brand", ignoreCase = true)
        if (validDashboard) {
            prefs.edit()
                .putString("bulletins_widget_base_url", baseUrl)
                .putInt("bulletins_widget_id", -1)
                .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                .apply()
            return -1 to "/Widget/GetBulletinsData"
        }
        return null
    }

    suspend fun fetchBulletins(context: Context): List<BulletinItem>? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedBase = prefs.getString("bulletins_widget_base_url", "").orEmpty()
        var widgetId = if (cachedBase == baseUrl) prefs.getInt("bulletins_widget_id", 0) else 0
        var widgetUrl = if (cachedBase == baseUrl) {
            prefs.getString("bulletins_widget_url", "/Widget/GetBulletinsData").orEmpty()
                .ifBlank { "/Widget/GetBulletinsData" }
        } else {
            "/Widget/GetBulletinsData"
        }
        val checkedMs = if (cachedBase == baseUrl) prefs.getLong("bulletins_widget_checked_ms", 0L) else 0L
        val nowMs = System.currentTimeMillis()

        if (widgetId == -1 && (nowMs - checkedMs) < 24L * 60L * 60L * 1000L) {
            return@withContext emptyList()
        }

        var rediscovered = false
        if (widgetId <= 0) {
            val found = discoverBulletinsWidget(context, baseUrl) ?: return@withContext null
            widgetId = found.first
            widgetUrl = found.second
            rediscovered = true
            if (widgetId == -1) {
                NumeronCacheStore.saveCachedBulletins(context, emptyList())
                NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                return@withContext emptyList()
            }
        }

        if (!isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
            BackgroundAuthHelper.ensureAuthenticatedSession(context)
        }

        fun postBulletins(id: Int, path: String): SimpleHttpResponse? {
            return executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = resolveAbsoluteUrl(baseUrl, path),
                body = "widgetId=$id",
                accept = "application/json, text/javascript, */*; q=0.01",
                refererPath = "/InfraDashboardNew.aspx"
            )
        }

        var resp = postBulletins(widgetId, widgetUrl)
        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = postBulletins(widgetId, widgetUrl)
            }
        }

        var parsed = if (resp != null && resp.statusCode == 200) parseBulletinsJson(resp.body) else null
        if (parsed == null && !rediscovered) {
            val found = discoverBulletinsWidget(context, baseUrl)
            if (found != null) {
                if (found.first == -1) {
                    NumeronCacheStore.saveCachedBulletins(context, emptyList())
                    NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                    return@withContext emptyList()
                }
                if (found.first > 0) {
                    val retryResp = postBulletins(found.first, found.second)
                    if (retryResp != null && retryResp.statusCode == 200) {
                        parsed = parseBulletinsJson(retryResp.body)
                    }
                }
            }
        }

        if (parsed != null) {
            NumeronCacheStore.saveCachedBulletins(context, parsed)
            NativeBulletinsSheet.pruneHiddenBulletins(context, parsed)
        }
        parsed
    }

    fun loadCachedBulletins(context: Context): List<BulletinItem>? =
        NumeronCacheStore.loadCachedBulletins(context)

    fun loadKnownRequestDeadlines(context: Context): List<PeriodRequestDeadline> =
        NumeronCacheStore.loadKnownRequestDeadlines(context)

    fun saveCachedStampingState(context: Context, state: StampingPageState) =
        NumeronCacheStore.saveCachedStampingState(context, state)

    fun loadCachedStampingState(context: Context): StampingPageState? =
        NumeronCacheStore.loadCachedStampingState(context)

    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) =
        NumeronCacheStore.updateCachedNextDirection(context, stampedIn)

    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? =
        NumeronCacheStore.loadCachedRequests(context, filter)

    fun saveMonthDisplayCache(context: Context, data: MonthDisplayData) =
        NumeronCacheStore.saveMonthDisplayCache(context, data)

    fun loadMonthDisplayCache(context: Context, year: Int, month: Int): MonthDisplayData? =
        NumeronCacheStore.loadMonthDisplayCache(context, year, month)

    fun buildMonthDisplayFromCachedShifts(
        shifts: List<WorkShift>,
        year: Int,
        month: Int
    ): MonthDisplayData? = NumeronCacheStore.buildMonthDisplayFromCachedShifts(shifts, year, month)

    fun getStampingCacheSavedAtMs(context: Context): Long =
        NumeronCacheStore.getStampingCacheSavedAtMs(context)

    fun getRequestsCacheSavedAtMs(context: Context, filter: String): Long =
        NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)

    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long =
        NumeronCacheStore.getMonthCacheSavedAtMs(context, year, month)
}
