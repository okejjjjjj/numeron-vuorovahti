package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.jsoup.Jsoup
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

object BackgroundAuthHelper {

    private val cookieSyncLock = Any()
    private val authMutex = Mutex()
    @Volatile
    private var lastAuthSuccessMs: Long = 0L
    @Volatile
    private var lastAuthBaseUrl: String = ""
    @Volatile
    private var blockedCredentialFingerprint: String = ""

    private data class HttpResult(
        val finalUrl: String,
        val statusCode: Int,
        val body: String
    )

    private sealed class LoginAttempt {
        object Success : LoginAttempt()
        data class InvalidCredentials(val reason: String) : LoginAttempt()
        data class Failure(val message: String) : LoginAttempt()
    }

    fun computeCredentialFingerprint(baseUrl: String, username: String, password: String): String {
        val raw = "${baseUrl.trim()}\u0000${username.trim()}\u0000$password"
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            raw.hashCode().toString()
        }
    }

    private fun isCredentialBlockedFor(
        context: Context,
        baseUrl: String,
        username: String,
        password: String
    ): Boolean {
        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) return false
        val fp = computeCredentialFingerprint(baseUrl, username, password)
        if (blockedCredentialFingerprint == fp) return true
        val storedFp = context.numeronPrefs()
            .getString(PrefKeys.FAILED_AUTH_FINGERPRINT, "")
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
    }


    fun markCredentialFailed(
        context: Context,
        baseUrl: String,
        username: String,
        password: String,
        reason: String = ""
    ) {
        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) return
        val fp = computeCredentialFingerprint(baseUrl, username, password)
        blockedCredentialFingerprint = fp
        lastAuthSuccessMs = 0L
        lastAuthBaseUrl = ""
        context.numeronPrefs()
            .edit()
            .putString(PrefKeys.FAILED_AUTH_FINGERPRINT, fp)
            .putString(PrefKeys.FAILED_AUTH_MESSAGE, reason)
            .putLong(PrefKeys.LAST_VALID_SESSION_MS, 0L)
            .remove(PrefKeys.SERVER_SESSION_EXPIRY_MS)
            .apply()
    }

    fun clearSessionCache(context: Context? = null) {
        lastAuthSuccessMs = 0L
        lastAuthBaseUrl = ""
        blockedCredentialFingerprint = ""
        if (context != null) {
            context.numeronPrefs()
                .edit()
                .putLong(PrefKeys.LAST_VALID_SESSION_MS, 0L)
                .remove(PrefKeys.SERVER_SESSION_EXPIRY_MS)
                .remove(PrefKeys.FAILED_AUTH_FINGERPRINT)
                .remove(PrefKeys.FAILED_AUTH_MESSAGE)
                .remove(PrefKeys.BULLETINS_WIDGET_BASE_URL)
                .remove(PrefKeys.BULLETINS_WIDGET_ID)
                .remove(PrefKeys.BULLETINS_WIDGET_URL)
                .remove(PrefKeys.BULLETINS_WIDGET_CHECKED_MS)
                .remove("hidden_bulletin_fps")
                .remove("last_seen_bulletin_fp")
                .apply()
            SessionCookieStore.clear(context)
            NumeronCacheStore.clearMemoryCaches()
            NumeronApiClient.clearStampPanelCaches(context)
            NumeronRequestsApi.clearFormTemplateCache(context)
            NativeBulletinsSheet.clearDemoState()
            ShiftSyncCoordinator.clearAttemptedUnitEnrichCache()
        }
    }

    suspend fun ensureAuthenticatedSession(
        context: Context,
        forceRefresh: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext false

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val username = SecureCredentialManager.getUsername(context).orEmpty()
        val password = SecureCredentialManager.getPassword(context).orEmpty()

        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return@withContext false
        }

        authMutex.withLock {
            if (isCredentialBlockedFor(context, baseUrl, username, password)) {
                return@withLock false
            }
            val nowMs = System.currentTimeMillis()
            val cachedCookies = SessionCookieStore.getCookieHeader(context, baseUrl)
            if (!forceRefresh &&
                !cachedCookies.isNullOrBlank() &&
                baseUrl == lastAuthBaseUrl &&
                (nowMs - lastAuthSuccessMs) < 90_000L
            ) {
                return@withLock true
            }

            val callerJob = coroutineContext[Job]
            val cookieStore = LinkedHashMap<String, String>()
            when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context, callerJob)) {
                is LoginAttempt.Success -> {
                    applyServerLanguageCookie(context, baseUrl, cookieStore, callerJob)
                    SessionCookieStore.replaceAll(context, baseUrl, cookieStore)
                    lastAuthBaseUrl = baseUrl
                    lastAuthSuccessMs = System.currentTimeMillis()
                    true
                }
                is LoginAttempt.InvalidCredentials -> {
                    markCredentialFailed(
                        context = context,
                        baseUrl = baseUrl,
                        username = username,
                        password = password,
                        reason = attempt.reason
                    )
                    false
                }
                is LoginAttempt.Failure -> false
            }
        }
    }

    private fun desiredServerLangCode(context: Context): String =
        if (DemoModeHelper.isEnglish(context)) "en" else "fi"

    private fun desiredAcceptLanguage(context: Context): String =
        if (DemoModeHelper.isEnglish(context)) "en-US,en;q=0.9" else "fi-FI,fi;q=0.9"

    private fun cookieMapMatchesLang(cookieStore: Map<String, String>, wantEn: Boolean): Boolean {
        val culture = cookieStore.entries
            .firstOrNull { it.key.equals("IntraCulture", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        return if (wantEn) culture.contains("culture=en") else culture.contains("culture=fi")
    }

    private fun ensureIntraCultureCookie(cookieStore: MutableMap<String, String>, wantEn: Boolean) {
        if (cookieMapMatchesLang(cookieStore, wantEn)) return
        val existingKey = cookieStore.keys.firstOrNull { it.equals("IntraCulture", ignoreCase = true) }
        if (existingKey != null && existingKey != "IntraCulture") {
            cookieStore.remove(existingKey)
        }
        cookieStore["IntraCulture"] = if (wantEn) {
            "culture=en-US&uiculture=en-US"
        } else {
            "culture=fi-FI&uiculture=fi-FI"
        }
    }

    private fun applyServerLanguageCookie(
        context: Context,
        baseUrl: String,
        cookieStore: MutableMap<String, String>,
        parentJob: Job? = null
    ): Boolean {
        val wantEn = DemoModeHelper.isEnglish(context)
        val langCode = desiredServerLangCode(context)
        val cleanBase = baseUrl.trimEnd('/')
        val url = "$cleanBase/Login/ChangeLanguage?lang=$langCode"
        return try {
            val res = executeRequest(
                urlString = url,
                method = "GET",
                cookieStore = cookieStore,
                stopAfterRedirect = true,
                refererUrl = "$cleanBase/WorktimeStamping",
                acceptLanguage = desiredAcceptLanguage(context),
                parentJob = parentJob
            )
            val ok = res != null && res.statusCode in 200..399 && (
                cookieMapMatchesLang(cookieStore, wantEn) ||
                    !res.finalUrl.contains("/Login/Login", ignoreCase = true)
                )
            if (ok) {
                ensureIntraCultureCookie(cookieStore, wantEn)
            }
            ok
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }
    }

    suspend fun syncServerLanguage(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext false
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val username = SecureCredentialManager.getUsername(context).orEmpty()
        val password = SecureCredentialManager.getPassword(context).orEmpty()
        if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return@withContext false
        }

        val synced = authMutex.withLock {
            if (isCredentialBlockedFor(context, baseUrl, username, password)) {
                return@withLock false
            }
            val callerJob = coroutineContext[Job]
            val localStore = SessionCookieStore.getCookieMap(context, baseUrl)
            if (localStore.isNotEmpty() && applyServerLanguageCookie(context, baseUrl, localStore, callerJob)) {
                SessionCookieStore.replaceAll(context, baseUrl, localStore)
                true
            } else {
                val freshStore = LinkedHashMap<String, String>()
                when (val attempt = submitLoginForm(baseUrl, username, password, freshStore, context, callerJob)) {
                    is LoginAttempt.Success -> {
                        applyServerLanguageCookie(context, baseUrl, freshStore, callerJob)
                        SessionCookieStore.replaceAll(context, baseUrl, freshStore)
                        lastAuthBaseUrl = baseUrl
                        lastAuthSuccessMs = System.currentTimeMillis()
                        true
                    }
                    is LoginAttempt.InvalidCredentials -> {
                        markCredentialFailed(context, baseUrl, username, password, attempt.reason)
                        false
                    }
                    is LoginAttempt.Failure -> false
                }
            }
        }

        if (synced) {
            NumeronCacheStore.clearLanguageDependentDiskCaches(context)
            NumeronApiClient.clearStampPanelCaches(context)
            NumeronRequestsApi.clearFormTemplateCache(context)
        } else {
            NumeronCacheStore.clearMemoryCaches()
        }
        SessionCookieStore.bumpSessionEpoch()
        synced
    }

    suspend fun ensureDesiredSessionCulture(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext false
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return@withContext false
        val wantEn = DemoModeHelper.isEnglish(context)
        if (SessionCookieStore.matchesDesiredCulture(context, baseUrl, wantEn)) {
            return@withContext true
        }
        authMutex.withLock {
            val curStore = SessionCookieStore.getCookieMap(context, baseUrl)
            if (curStore.isEmpty() || cookieMapMatchesLang(curStore, wantEn)) {
                return@withLock true
            }
            if (applyServerLanguageCookie(context, baseUrl, curStore, coroutineContext[Job])) {
                SessionCookieStore.replaceAll(context, baseUrl, curStore)
                true
            } else {
                ensureIntraCultureCookie(curStore, wantEn)
                SessionCookieStore.replaceAll(context, baseUrl, curStore)
                false
            }
        }
    }

    private fun resolveUrl(baseUrl: String, target: String): String {
        return if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
            target
        } else {
            URL(URL(baseUrl), target).toString()
        }
    }

    internal fun isSameSecureHost(baseUrl: String, targetUrl: String): Boolean {
        return try {
            val base = URL(baseUrl)
            val target = URL(targetUrl)
            if (!target.protocol.equals("https", ignoreCase = true)) return false
            if (!base.host.equals(target.host, ignoreCase = true)) return false
            val basePort = if (base.port > 0) base.port else base.defaultPort
            val targetPort = if (target.port > 0) target.port else target.defaultPort
            basePort == targetPort
        } catch (_: Exception) {
            false
        }
    }

    private fun submitLoginForm(
        baseUrl: String,
        username: String,
        password: String,
        cookieStore: MutableMap<String, String>,
        context: Context? = null,
        parentJob: Job? = null
    ): LoginAttempt {
        return try {
            // 1. Hae kirjautumissivu ja poimi lomake + __RequestVerificationToken
            val initial = executeRequest(
                urlString = "$baseUrl/Login/Login",
                method = "GET",
                cookieStore = cookieStore,
                parentJob = parentJob
            ) ?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_org_unreachable, baseUrl) } ?: "Connection error: $baseUrl")

            val doc = Jsoup.parse(initial.body, initial.finalUrl)
            val form = doc.selectFirst("#LoginForm")
                ?: doc.selectFirst("form:has(input[type=password])")
                ?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_form_not_found) } ?: "Login form not recognized")

            val actionAttr = form.attr("action").ifBlank { initial.finalUrl }
            val postUrl = resolveUrl(initial.finalUrl, actionAttr)
            if (!isSameSecureHost(baseUrl, postUrl)) {
                return LoginAttempt.Failure(
                    context?.let { DemoModeHelper.str(it, R.string.auth_err_form_not_found) }
                        ?: "Login form target host mismatch"
                )
            }

            val formParams = mutableListOf<Pair<String, String>>()
            form.select("input[type=hidden]").forEach { input ->
                val name = input.attr("name")
                if (name.isNotBlank()) {
                    formParams.add(name to input.attr("value"))
                }
            }

            val userField = form.selectFirst("#Username, input[name=Username], input[type=text]")
                ?.attr("name")
                ?.ifBlank { "Username" } ?: "Username"
            val passField = form.selectFirst("#Password, input[name=Password], input[type=password]")
                ?.attr("name")
                ?.ifBlank { "Password" } ?: "Password"

            formParams.add(userField to username)
            formParams.add(passField to password)

            val encodedBody = formParams.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }

            // 2. Lähetä kirjautumislomake (pysäytetään 302-ohjaukseen ilman raskaan kohdesivun latausta)
            val loginResp = executeRequest(
                urlString = postUrl,
                method = "POST",
                cookieStore = cookieStore,
                postBody = encodedBody,
                stopAfterRedirect = true,
                parentJob = parentJob
            ) ?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_during_login) } ?: "Connection error during login")

            if (loginResp.statusCode !in 200..399) {
                return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_http, loginResp.statusCode) } ?: "HTTP ${loginResp.statusCode}")
            }

            val respDoc = if (loginResp.body.isNotEmpty()) Jsoup.parse(loginResp.body) else null
            val stillOnLogin = if (respDoc != null) {
                respDoc.selectFirst("#LoginForm, input[type=password]") != null
            } else {
                loginResp.finalUrl.contains("/Login", ignoreCase = true)
            }

            if (stillOnLogin) {
                val errText = respDoc
                    ?.selectFirst(".validation-summary-errors, .alert-danger")
                    ?.text()
                    ?.trim()
                    .orEmpty()
                return LoginAttempt.InvalidCredentials(
                    errText.ifEmpty { context?.let { DemoModeHelper.str(it, R.string.auth_err_invalid_creds) } ?: "Invalid username or password." }
                )
            }
            if (cookieStore.isEmpty()) {
                return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_invalid_creds) } ?: "Invalid username or password.")
            }

            LoginAttempt.Success
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_generic, e.message ?: DemoModeHelper.str(it, R.string.auth_err_no_connection)) } ?: "Connection error: ${e.message}")
        }
    }

    private fun executeRequest(
        urlString: String,
        method: String,
        cookieStore: MutableMap<String, String>,
        postBody: String? = null,
        maxRedirects: Int = 5,
        stopAfterRedirect: Boolean = false,
        refererUrl: String? = null,
        acceptLanguage: String? = null,
        parentJob: Job? = null
    ): HttpResult? {
        val originUrl = urlString
        if (!isSameSecureHost(originUrl, originUrl)) return null
        var currentUrl = urlString
        var currentMethod = method
        var currentBody = postBody

        repeat(maxRedirects + 1) {
            if (parentJob?.isCancelled == true) {
                throw CancellationException("HTTP request cancelled")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = currentMethod
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)
                if (!refererUrl.isNullOrBlank()) {
                    setRequestProperty("Referer", refererUrl)
                }
                if (!acceptLanguage.isNullOrBlank()) {
                    setRequestProperty("Accept-Language", acceptLanguage)
                }

                if (cookieStore.isNotEmpty()) {
                    val cookieHeader = cookieStore.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    setRequestProperty("Cookie", cookieHeader)
                }

                if (currentMethod == "POST" && currentBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
            }

            AppCoroutines.withCancellableHttp(conn, parentJob) { activeConn ->
                if (currentMethod == "POST" && currentBody != null) {
                    OutputStreamWriter(activeConn.outputStream, Charsets.UTF_8).use { it.write(currentBody) }
                }

                val code = activeConn.responseCode

                val setCookies = activeConn.headerFields
                    .filterKeys { it != null && it.equals("Set-Cookie", ignoreCase = true) }
                    .values
                    .flatten()
                if (setCookies.isNotEmpty()) {
                    SessionCookieStore.applySetCookieHeadersToMap(cookieStore, setCookies)
                }

                if (code in 300..399) {
                    val location = activeConn.getHeaderField("Location") ?: return null
                    val nextUrl = resolveUrl(currentUrl, location)
                    if (!isSameSecureHost(originUrl, nextUrl)) {
                        return null
                    }
                    if (stopAfterRedirect && cookieStore.isNotEmpty() && !nextUrl.contains("/Login", ignoreCase = true)) {
                        return HttpResult(nextUrl, code, "")
                    }
                    currentUrl = nextUrl
                    currentMethod = "GET"
                    currentBody = null
                } else {
                    val stream = if (code in 200..299) activeConn.inputStream else activeConn.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    return HttpResult(currentUrl, code, text)
                }
            }
        }
        return null
    }

    fun testCredentials(context: Context, baseUrl: String, username: String, password: String): Pair<Boolean, String> {
        val cookieStore = LinkedHashMap<String, String>()
        val invalidDefault = DemoModeHelper.str(context, R.string.auth_err_invalid_creds)
        return when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context)) {
            is LoginAttempt.Success -> true to DemoModeHelper.str(context, R.string.auth_test_success, baseUrl)
            is LoginAttempt.InvalidCredentials -> {
                val msg = if (attempt.reason == invalidDefault) {
                    attempt.reason
                } else {
                    DemoModeHelper.str(context, R.string.auth_test_failed, attempt.reason)
                }
                false to msg
            }
            is LoginAttempt.Failure -> false to attempt.message
        }
    }

    suspend fun fetchAuthenticatedPagesAllowPartial(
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
                res.body.contains("id=\"LoginForm\"", ignoreCase = true)
        }

        val wantEn = DemoModeHelper.isEnglish(context)
        val acceptLang = desiredAcceptLanguage(context)

        suspend fun fetchAllParallel(baseCookies: Map<String, String>): List<HttpResult?> = coroutineScope {
            urls.map { targetUrl ->
                async(Dispatchers.IO) {
                    val localStore = LinkedHashMap(baseCookies)
                    val res = executeRequest(
                        urlString = targetUrl,
                        method = "GET",
                        cookieStore = localStore,
                        acceptLanguage = acceptLang,
                        parentJob = coroutineContext[Job]
                    )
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
        } else if (!SessionCookieStore.matchesDesiredCulture(context, baseUrl, wantEn)) {
            ensureDesiredSessionCulture(context)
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

        context.numeronPrefs()
            .edit()
            .putLong(PrefKeys.LAST_VALID_SESSION_MS, System.currentTimeMillis())
            .apply()

        bodies
    }

    suspend fun fetchAuthenticatedPages(context: Context, urls: List<String>): List<String>? {
        val partial = fetchAuthenticatedPagesAllowPartial(context, urls) ?: return null
        if (partial.any { it == null }) return null
        return partial.filterNotNull()
    }
}
