#!/usr/bin/env python3
# Numeron Vuorovahti - Yhdistetty korjauspatch: WebView-varapolun poisto,
# Numeronin kielenvaihto (GET /Login/ChangeLanguage + Referer + Accept-Language + IntraCulture)
# sekä englanninkielisten päivämäärä- ja vakiotekstien tuki (patch.py)
#
# Korjaa käännösvirheen ja toimii idempotentisti riippumatta siitä, onko aiempi
# WebView/kielenvaihto- tai Referer/IntraCulture-patch ajettu osittain tai kokonaan:
# 1. Poistaa StampingWebHelper.kt:n, QuickStampActivity.kt:n WebView-varapolun,
#    fallbackToWebView-kentän, CookieManager-synkan, updateCachedNextDirection()-metodin
#    sekä 10 käyttämätöntä WebView-merkkijonoa.
# 2. Lisää ja täydentää BackgroundAuthHelper.kt:n, SessionCookieStore.kt:n,
#    NumeronCacheStore.kt:n, NumeronApiClient.kt:n ja SettingsDialogHelper.kt:n
#    palvelimen kielenvaihtologiikan (GET /Login/ChangeLanguage?lang=en|fi, Referer,
#    Accept-Language, automaattinen IntraCulture-tarkistus).
# 3. Lisää US-päivämäärätuen (M/d/yyyy & MM/dd/yyyy) ja "No planned work" -tunnistuksen
#    ShiftDomainUtils.kt-, NativeStampFormSheet.kt-, NativeRequestsFormSheet.kt-,
#    NumeronRequestsApi.kt- ja NumeronParser.kt-tiedostoihin.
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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


# 1. QuickStampActivity.kt: poista piilotettu WebView-varapolku
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for line_to_remove in [
        "    private lateinit var webHolder: FrameLayout\n",
        "    private var hiddenWebView: WebView? = null\n",
        "    private var sessionRetried = false\n",
        "            sessionRetried = false\n",
        "            destroyHiddenWebView()\n",
        "        destroyHiddenWebView()\n",
    ]:
        text = text.replace(line_to_remove, "")

    old_web_holder = """        webHolder = FrameLayout(this).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }
        root.addView(webHolder)
        root.addView(cardContainer)"""
    if old_web_holder in text:
        text = text.replace(old_web_holder, "        root.addView(cardContainer)", 1)

    old_failed_branch = """                is StampSubmitResult.Failed -> {
                    val blockedNow = if (result.fallbackToWebView) {
                        withContext(Dispatchers.IO) { BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity) }
                    } else {
                        true
                    }
                    if (result.fallbackToWebView && !blockedNow) {
                        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_ffffc395)
                        startHiddenStampingWebView(baseUrl, wantIn = wantIn, targetText = targetText)
                    } else {
                        showFinalState(
                            title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                            subtitle = result.message,
                            style = ResultStyle.ERROR,
                            closeDelayMs = 1900L
                        )
                    }
                }"""

    new_failed_branch = """                is StampSubmitResult.Failed -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                        subtitle = result.message,
                        style = ResultStyle.ERROR,
                        closeDelayMs = 1900L
                    )
                }"""
    if old_failed_branch in text:
        text = text.replace(old_failed_branch, new_failed_branch, 1)

    wv_start = '    @SuppressLint("SetJavaScriptEnabled")\n    private fun startHiddenStampingWebView('
    wv_end = "    override fun onDestroy() {"
    if wv_start in text and wv_end in text:
        s_idx = text.index(wv_start)
        e_idx = text.index(wv_end)
        text = text[:s_idx] + text[e_idx:]

    old_destroy_cm = """        try {
            if (hiddenWebView != null) {
                CookieManager.getInstance().flush()
            }
        } catch (_: Exception) {
        }
"""
    if old_destroy_cm in text:
        text = text.replace(old_destroy_cm, "", 1)

    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: poistettu piilotettu WebView-varapolku")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


# 2. NumeronApiModels.kt & NumeronApiClient.kt: poista fallbackToWebView & lisää Accept-Language
def patch_api_models_and_client(pkg: Path) -> int:
    changed = 0

    models_p = pkg / "NumeronApiModels.kt"
    text, nl = read_text_keep_nl(models_p)
    orig = text
    text = text.replace(
        "    data class Failed(val message: String, val fallbackToWebView: Boolean = false) : StampSubmitResult()",
        "    data class Failed(val message: String) : StampSubmitResult()",
    )
    if text != orig:
        write_text_keep_nl(models_p, text, nl)
        print("  [PÄIVITETTY] NumeronApiModels.kt: poistettu fallbackToWebView")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NumeronApiModels.kt")

    client_p = pkg / "NumeronApiClient.kt"
    text, nl = read_text_keep_nl(client_p)
    orig = text
    text = re.sub(r",\n\s*fallbackToWebView\s*=\s*(?:true|false)", "", text)
    old_ajax_ua = '                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)'
    new_ajax_ua = (
        '                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)\n'
        '                setRequestProperty(\n'
        '                    "Accept-Language",\n'
        '                    if (DemoModeHelper.isEnglish(context)) "en-US,en;q=0.9" else "fi-FI,fi;q=0.9"\n'
        '                )'
    )
    if 'setRequestProperty(\n                    "Accept-Language",' not in text and old_ajax_ua in text:
        text = text.replace(old_ajax_ua, new_ajax_ua, 1)

    if text != orig:
        write_text_keep_nl(client_p, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: fallbackToWebView poistettu & Accept-Language")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NumeronApiClient.kt")

    return changed


# 3. SessionCookieStore.kt: poista CookieManager, lisää bumpSessionEpoch(), isEnglishCulture() & matchesDesiredCulture()
def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "/**\n"
        " * Kevyt natiivi evästevarasto HTTP-kutsuille ilman Chromium/WebView CookieManagerin käynnistystä.\n"
        " * Evästeet synkronoidaan CookieManageriin vasta kun WebView todella avataan.\n"
        " */",
        "/**\n"
        " * Kevyt natiivi evästevarasto HTTP-kutsuille.\n"
        " */",
    )
    text = text.replace('    private const val PREFS_NAME = "NumeronPrefs"\n', "")
    text = text.replace('    private const val PREF_WEBVIEW_CLEAR = "webview_cookies_need_clear"\n', "")

    # Poista WebView-pref-kirjoitus clear()-metodista
    old_clear_wv = """        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_WEBVIEW_CLEAR, true)
                .apply()
        } catch (_: Exception) {
        }
"""
    if old_clear_wv in text:
        text = text.replace(old_clear_wv, "", 1)

    # Poista WebView CookieManager -metodit tiedoston lopusta
    wv_marker = "\n    private fun writeCookiesToManager("
    if wv_marker in text:
        idx = text.index(wv_marker)
        text = text[:idx] + "\n}\n"

    # Lisää puuttuvat apumetodit ennen fun clear(context: Context)
    clear_anchor = "    fun clear(context: Context) {"
    if clear_anchor in text:
        inject_parts = []
        if "fun bumpSessionEpoch(" not in text:
            inject_parts.append(
                """    fun bumpSessionEpoch() {
        synchronized(lock) {
            sessionEpoch++
        }
    }"""
            )
        if "fun isEnglishCulture(" not in text:
            inject_parts.append(
                """    fun isEnglishCulture(context: Context, baseUrl: String): Boolean {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return false
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host) return@synchronized false
            val culture = cachedCookies.entries
                .firstOrNull { it.key.equals("IntraCulture", ignoreCase = true) }
                ?.value
                ?.lowercase()
                .orEmpty()
            culture.contains("culture=en")
        }
    }"""
            )
        if "fun matchesDesiredCulture(" not in text:
            inject_parts.append(
                """    fun matchesDesiredCulture(context: Context, baseUrl: String, wantEn: Boolean): Boolean {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return true
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host || cachedCookies.isEmpty()) return@synchronized true
            val culture = cachedCookies.entries
                .firstOrNull { it.key.equals("IntraCulture", ignoreCase = true) }
                ?.value
                ?.lowercase()
                .orEmpty()
            if (wantEn) culture.contains("culture=en") else culture.contains("culture=fi")
        }
    }"""
            )
        if inject_parts:
            text = text.replace(clear_anchor, "\n\n".join(inject_parts) + "\n\n" + clear_anchor, 1)

    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: CookieManager poistettu & kulttuuriapumetodit lisätty")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


# 4. NumeronCacheStore.kt: poista updateCachedNextDirection() & lisää clearLanguageDependentDiskCaches()
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_update_fn = """    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) {
        val nextDir = if (stampedIn) "OUT" else "IN"
        val btnText = DemoModeHelper.str(context, if (stampedIn) R.string.stamp_dir_out else R.string.stamp_dir_in)
        val existing = loadCachedStampingState(context)
        val updated = if (existing != null) {
            existing.copy(
                nextDirection = nextDir,
                punchButtonText = btnText
            )
        } else {
            StampingPageState(
                shiftTimes = "",
                shiftWorkplace = "",
                shiftDetails = "",
                nextDirection = nextDir,
                punchButtonText = btnText,
                defaultReasonCode = 0,
                reasonCodes = emptyList(),
                latestStamps = emptyList(),
                hasMoreStamps = false,
                currentTake = 6,
                verificationToken = "",
                saveStampUrl = "/WorktimeStamping/SaveStamp",
                validateStampSaveUrl = "/WorktimeStamping/ValidateStampSave",
                getMoreStampsUrl = "/WorktimeStamping/GetMoreStamps",
                fromCache = true
            )
        }
        saveCachedStampingState(context, updated)
    }

"""
    if old_update_fn in text:
        text = text.replace(old_update_fn, "", 1)

    old_clear_anchor = """    private fun writeFileAtomically(file: File, content: String) {"""
    new_clear_helper = """    fun clearLanguageDependentDiskCaches(context: Context) {
        clearMemoryCaches()
        try {
            val cacheDir = context.applicationContext.cacheDir ?: return
            cacheDir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val n = f.name
                if (n == "vv_stamping_state.json" ||
                    n.startsWith("vv_requests_") ||
                    n.startsWith("vv_month_")
                ) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun writeFileAtomically(file: File, content: String) {"""

    if "fun clearLanguageDependentDiskCaches(" not in text and old_clear_anchor in text:
        text = text.replace(old_clear_anchor, new_clear_helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: updateCachedNextDirection poistettu & clearLanguageDependentDiskCaches()")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 5. BackgroundAuthHelper.kt: täysi kielenvaihto- & IntraCulture-tuki
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 5a. Kutsu applyServerLanguageCookie() ensureAuthenticatedSession()-metodissa kirjautumisen jälkeen
    old_login_success = """            when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context)) {
                is LoginAttempt.Success -> {
                    SessionCookieStore.replaceAll(context, baseUrl, cookieStore)
                    lastAuthBaseUrl = baseUrl
                    lastAuthSuccessMs = System.currentTimeMillis()
                    true
                }"""

    new_login_success = """            when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context)) {
                is LoginAttempt.Success -> {
                    applyServerLanguageCookie(context, baseUrl, cookieStore)
                    SessionCookieStore.replaceAll(context, baseUrl, cookieStore)
                    lastAuthBaseUrl = baseUrl
                    lastAuthSuccessMs = System.currentTimeMillis()
                    true
                }"""

    if old_login_success in text:
        text = text.replace(old_login_success, new_login_success, 1)

    # 5b. Lisää kieliapumetodit + syncServerLanguage() (tai päivitä aiempi versio)
    full_lang_helpers = """    private fun desiredServerLangCode(context: Context): String =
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
        cookieStore: MutableMap<String, String>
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
                acceptLanguage = desiredAcceptLanguage(context)
            )
            val ok = res != null && res.statusCode in 200..399 && (
                cookieMapMatchesLang(cookieStore, wantEn) ||
                    !res.finalUrl.contains("/Login/Login", ignoreCase = true)
                )
            if (ok) {
                ensureIntraCultureCookie(cookieStore, wantEn)
            }
            ok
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
            val localStore = SessionCookieStore.getCookieMap(context, baseUrl)
            if (localStore.isNotEmpty() && applyServerLanguageCookie(context, baseUrl, localStore)) {
                SessionCookieStore.replaceAll(context, baseUrl, localStore)
                true
            } else {
                val freshStore = LinkedHashMap<String, String>()
                when (val attempt = submitLoginForm(baseUrl, username, password, freshStore, context)) {
                    is LoginAttempt.Success -> {
                        applyServerLanguageCookie(context, baseUrl, freshStore)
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
    }"""

    old_apply_v1 = """    private fun desiredServerLangCode(context: Context): String =
        if (DemoModeHelper.isEnglish(context)) "en" else "fi"

    private fun applyServerLanguageCookie(
        context: Context,
        baseUrl: String,
        cookieStore: MutableMap<String, String>
    ): Boolean {
        val langCode = desiredServerLangCode(context)
        val url = "${baseUrl.trimEnd('/')}/Login/ChangeLanguage?lang=$langCode"
        return try {
            val res = executeRequest(
                urlString = url,
                method = "GET",
                cookieStore = cookieStore,
                stopAfterRedirect = true
            )
            res != null && res.statusCode in 200..399 && !res.finalUrl.contains("/Login/Login", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }"""

    new_apply_v2 = full_lang_helpers.split("\n\n    suspend fun syncServerLanguage(")[0]
    resolve_anchor = "    private fun resolveUrl(baseUrl: String, target: String): String {"

    if "private fun ensureIntraCultureCookie(" not in text:
        if old_apply_v1 in text:
            text = text.replace(old_apply_v1, new_apply_v2, 1)
        elif resolve_anchor in text:
            text = text.replace(resolve_anchor, full_lang_helpers + "\n\n" + resolve_anchor, 1)

    # 5c. executeRequest(): refererUrl & acceptLanguage
    old_exec_sig = """    private fun executeRequest(
        urlString: String,
        method: String,
        cookieStore: MutableMap<String, String>,
        postBody: String? = null,
        maxRedirects: Int = 5,
        stopAfterRedirect: Boolean = false
    ): HttpResult? {"""

    new_exec_sig = """    private fun executeRequest(
        urlString: String,
        method: String,
        cookieStore: MutableMap<String, String>,
        postBody: String? = null,
        maxRedirects: Int = 5,
        stopAfterRedirect: Boolean = false,
        refererUrl: String? = null,
        acceptLanguage: String? = null
    ): HttpResult? {"""

    if "refererUrl: String? = null" not in text and old_exec_sig in text:
        text = text.replace(old_exec_sig, new_exec_sig, 1)

    old_ua = '                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)'
    new_ua = (
        '                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)\n'
        '                if (!refererUrl.isNullOrBlank()) {\n'
        '                    setRequestProperty("Referer", refererUrl)\n'
        '                }\n'
        '                if (!acceptLanguage.isNullOrBlank()) {\n'
        '                    setRequestProperty("Accept-Language", acceptLanguage)\n'
        '                }'
    )
    if 'setRequestProperty("Accept-Language", acceptLanguage)' not in text and old_ua in text:
        text = text.replace(old_ua, new_ua, 1)

    # 5d. fetchAuthenticatedPagesAllowPartial(): automaattinen IntraCulture-synkka + Accept-Language
    old_fetch_parallel = """        suspend fun fetchAllParallel(baseCookies: Map<String, String>): List<HttpResult?> = coroutineScope {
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
        }"""

    new_fetch_parallel = """        val wantEn = DemoModeHelper.isEnglish(context)
        val acceptLang = desiredAcceptLanguage(context)

        suspend fun fetchAllParallel(baseCookies: Map<String, String>): List<HttpResult?> = coroutineScope {
            urls.map { targetUrl ->
                async(Dispatchers.IO) {
                    val localStore = LinkedHashMap(baseCookies)
                    val res = executeRequest(
                        urlString = targetUrl,
                        method = "GET",
                        cookieStore = localStore,
                        acceptLanguage = acceptLang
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
            authMutex.withLock {
                val curStore = SessionCookieStore.getCookieMap(context, baseUrl)
                if (curStore.isNotEmpty() && !cookieMapMatchesLang(curStore, wantEn)) {
                    if (applyServerLanguageCookie(context, baseUrl, curStore)) {
                        SessionCookieStore.replaceAll(context, baseUrl, curStore)
                    } else {
                        ensureIntraCultureCookie(curStore, wantEn)
                        SessionCookieStore.replaceAll(context, baseUrl, curStore)
                    }
                }
            }
            cookies = readCookiesFromManager()
        }"""

    if "matchesDesiredCulture(context, baseUrl, wantEn)" not in text and old_fetch_parallel in text:
        text = text.replace(old_fetch_parallel, new_fetch_parallel, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: täysi ChangeLanguage-, Referer- & IntraCulture-tuki")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 6. SettingsDialogHelper.kt: kutsu BackgroundAuthHelper.syncServerLanguage() kun kieli vaihtuu
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.withTimeoutOrNull")

    old_lang_line = "                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)"
    new_lang_block = """                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)
                val newLangEn = DemoModeHelper.isEnglish(appCtxForSave)
                if (!isDemo && !enteringDemo && !authChanged && newLangEn != en) {
                    withTimeoutOrNull(4_000L) {
                        BackgroundAuthHelper.syncServerLanguage(appCtxForSave)
                    }
                }"""

    if "BackgroundAuthHelper.syncServerLanguage(appCtxForSave)" not in text and old_lang_line in text:
        text = text.replace(old_lang_line, new_lang_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: synkronoi Numeronin kieli tallennuksessa")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 7. ShiftDomainUtils.kt: US-päivämäärät (M/d/yyyy) & parseFlexibleServerDate()
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_rx = '    private val STAMP_DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")'
    new_rx = (
        '    private val STAMP_DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")\n'
        '    private val STAMP_DATE_MDY_REGEX = Regex("(\\\\d{1,2})/(\\\\d{1,2})/(\\\\d{4})")\n'
        '    private val STAMP_DATE_ISO_REGEX = Regex("(\\\\d{4})-(\\\\d{1,2})-(\\\\d{1,2})")'
    )
    if "STAMP_DATE_MDY_REGEX" not in text and old_rx in text:
        text = text.replace(old_rx, new_rx, 1)

    old_parse_date = """            else -> {
                val m = STAMP_DATE_DMY_REGEX.find(dayClean)
                if (m != null) {
                    try {
                        LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
            }"""

    new_parse_date = """            else -> parseFlexibleServerDate(dayClean)"""

    if old_parse_date in text:
        text = text.replace(old_parse_date, new_parse_date, 1)

    old_fn_anchor = "    fun parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {"
    new_flex_fn = """    fun parseFlexibleServerDate(raw: String): LocalDate? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val dmy = STAMP_DATE_DMY_REGEX.find(clean)
        if (dmy != null) {
            return try {
                LocalDate.of(dmy.groupValues[3].toInt(), dmy.groupValues[2].toInt(), dmy.groupValues[1].toInt())
            } catch (_: Exception) {
                null
            }
        }
        val mdy = STAMP_DATE_MDY_REGEX.find(clean)
        if (mdy != null) {
            return try {
                LocalDate.of(mdy.groupValues[3].toInt(), mdy.groupValues[1].toInt(), mdy.groupValues[2].toInt())
            } catch (_: Exception) {
                null
            }
        }
        val iso = STAMP_DATE_ISO_REGEX.find(clean)
        if (iso != null) {
            return try {
                LocalDate.of(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt())
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    fun parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {"""

    if "fun parseFlexibleServerDate(" not in text and old_fn_anchor in text:
        text = text.replace(old_fn_anchor, new_flex_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: parseFlexibleServerDate() & US-päivämäärät (M/d/yyyy)")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 8. NativeStampFormSheet.kt, NativeRequestsFormSheet.kt & NumeronRequestsApi.kt
def patch_forms_and_requests_dates(pkg: Path) -> int:
    changed = 0

    sfs = pkg / "NativeStampFormSheet.kt"
    text, nl = read_text_keep_nl(sfs)
    orig = text
    old_sfs_date = """        var selectedDate = try {
            LocalDate.parse(panelState.dateText, FMT_FULL_DATE)
        } catch (_: Exception) {
            LocalDate.now()
        }"""
    new_sfs_date = """        var selectedDate = ShiftDomainUtils.parseFlexibleServerDate(panelState.dateText) ?: LocalDate.now()"""
    if old_sfs_date in text:
        text = text.replace(old_sfs_date, new_sfs_date, 1)
    if text != orig:
        write_text_keep_nl(sfs, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: parseFlexibleServerDate()")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeStampFormSheet.kt")

    rfs = pkg / "NativeRequestsFormSheet.kt"
    text, nl = read_text_keep_nl(rfs)
    orig = text
    old_rfs_dates = """        var dateFrom = try {
            LocalDate.parse(activeState.dateFromText, NativeRequestsView.FMT_DATE)
        } catch (_: Exception) {
            defaultAllowedDate
        }
        if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
            dateFrom = defaultAllowedDate
        }
        var dateTo = try {
            LocalDate.parse(activeState.dateToText, NativeRequestsView.FMT_DATE)
        } catch (_: Exception) {
            dateFrom
        }"""
    new_rfs_dates = """        var dateFrom = ShiftDomainUtils.parseFlexibleServerDate(activeState.dateFromText) ?: defaultAllowedDate
        if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
            dateFrom = defaultAllowedDate
        }
        var dateTo = ShiftDomainUtils.parseFlexibleServerDate(activeState.dateToText) ?: dateFrom"""
    if old_rfs_dates in text:
        text = text.replace(old_rfs_dates, new_rfs_dates, 1)
    if text != orig:
        write_text_keep_nl(rfs, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: parseFlexibleServerDate()")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")

    nra = pkg / "NumeronRequestsApi.kt"
    text, nl = read_text_keep_nl(nra)
    orig = text
    text = ensure_import_exact(text, "import java.time.format.DateTimeFormatter")
    old_nra_rx = '    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")'
    new_nra_rx = (
        '    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")\n'
        '    private val US_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")'
    )
    if "US_DATE_FMT" not in text and old_nra_rx in text:
        text = text.replace(old_nra_rx, new_nra_rx, 1)

    old_nra_params = """        params.add("SeriesDateFrom" to (effectiveHidden["SeriesDateFrom"] ?: "01.01.0001"))
        params.add("SeriesDateTo" to (effectiveHidden["SeriesDateTo"] ?: "02.01.0001"))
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
        params.add("DateTo" to effectiveDateTo)"""

    new_nra_params = """        val useUsDateFormat = formState.dateFromText.contains("/") ||
            effectiveHidden["SeriesDateFrom"]?.contains("/") == true ||
            SessionCookieStore.isEnglishCulture(context, baseUrl)
        fun formatDateForServer(rawDate: String): String {
            if (!useUsDateFormat) return rawDate
            val parsed = ShiftDomainUtils.parseFlexibleServerDate(rawDate) ?: return rawDate
            return parsed.format(US_DATE_FMT)
        }
        val serverDateFrom = formatDateForServer(dateFromText)
        val serverDateTo = formatDateForServer(effectiveDateTo)

        params.add("SeriesDateFrom" to (effectiveHidden["SeriesDateFrom"] ?: if (useUsDateFormat) "01/01/0001" else "01.01.0001"))
        params.add("SeriesDateTo" to (effectiveHidden["SeriesDateTo"] ?: if (useUsDateFormat) "01/02/0001" else "02.01.0001"))
        params.add("Monday" to "false")
        params.add("Tuesday" to "false")
        params.add("Wednesday" to "false")
        params.add("Thursday" to "false")
        params.add("Friday" to "false")
        params.add("Saturday" to "false")
        params.add("Sunday" to "false")
        params.add("SeriesWeekRecurrence" to "0")
        params.add("FullDay" to fullDayBoolStr)
        params.add("DateFrom" to serverDateFrom)
        params.add("TimeFrom" to if (isFullDay) "00:00:00" else ensureSeconds(timeFromText, "08:00"))
        params.add("DateTo" to serverDateTo)"""

    if "val useUsDateFormat =" not in text and old_nra_params in text:
        text = text.replace(old_nra_params, new_nra_params, 1)

    if text != orig:
        write_text_keep_nl(nra, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: en-US päivämäärämuotoilu toiveiden lähetykseen")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NumeronRequestsApi.kt")

    return changed


# 9. NumeronParser.kt: "No planned work" / "No scheduled work" / "No shift"
def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_nw = '"^(ei\\\\s+suunniteltuja\\\\s+töitä|ei\\\\s+(työ)?vuoroa|vapaa|vapaapäivä|arkipyhävapaa|arkipyhä|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|vuosiloma|sairaus|hoitovapaa|poissaolo)",'
    new_nw = '"^(ei\\\\s+suunniteltuja\\\\s+töitä|ei\\\\s+(työ)?vuoroa|no\\\\s+planned\\\\s+work|no\\\\s+scheduled\\\\s+work|no\\\\s+shift|vapaa|vapaapäivä|arkipyhävapaa|arkipyhä|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|vuosiloma|sairaus|hoitovapaa|poissaolo)",'
    if old_nw in text:
        text = text.replace(old_nw, new_nw, 1)

    old_ign = """            lower == "ei työvuoroa" ||
            lower == "ei vuoroa" """.rstrip()
    new_ign = """            lower == "ei työvuoroa" ||
            lower == "ei vuoroa" ||
            lower.startsWith("no planned work") ||
            lower.startsWith("no scheduled work") ||
            lower == "no shift" """.rstrip()
    if 'lower.startsWith("no planned work")' not in text and old_ign in text:
        text = text.replace(old_ign, new_ign, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: lisätty No planned work -tunnistus")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


# 10. Poista käyttämättömäksi jääneet 10 WebView-merkkijonoa XML-tiedostoista
UNUSED_WEBVIEW_STRINGS = [
    "ui_296ce8ef",
    "ui_39487790",
    "ui_4425f7d9",
    "ui_5163a68f",
    "ui_52b25e79",
    "ui_7a14b13d",
    "ui_b4b7e09d",
    "ui_ec9e0cb8",
    "ui_ecf4799b",
    "ui_ffffc395",
]


def patch_strings_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for key in UNUSED_WEBVIEW_STRINGS:
        text = re.sub(
            r'^[ \t]*<string name="' + re.escape(key) + r'">.*?</string>\n?',
            "",
            text,
            flags=re.MULTILINE,
        )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: poistettu käyttämättömät WebView-merkkijonot")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    swh = pkg / "StampingWebHelper.kt"
    if swh.exists():
        swh.unlink()
        print("  [POISTETTU] StampingWebHelper.kt")
        changed += 1
    else:
        print("  [OK - jo poistettu] StampingWebHelper.kt")

    for fname, fn in [
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NumeronParser.kt", patch_numeron_parser),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += patch_api_models_and_client(pkg)
    changed += patch_forms_and_requests_dates(pkg)

    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        sp = res / rel
        if sp.exists() and patch_strings_xml(sp):
            changed += 1

    print(f"\nValmis! Muokattuja/poistettuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
