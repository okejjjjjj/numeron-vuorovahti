#!/usr/bin/env python3
# Numeron Vuorovahti - Palvelimen kielenvaihdon korjaus (Referer, Accept-Language,
# IntraCulture-tarkistus olemassa olevassa istunnossa) (patch.py)
#
# Korjaa syyt, joiden vuoksi Numeron palautti edelleen suomenkielisiä tekstejä
# englanninkielisessä tilassa:
# 1. SessionCookieStore.kt:
#    - Lisää matchesDesiredCulture(context, baseUrl, wantEn) -tarkistuksen IntraCulture-evästeelle
# 2. BackgroundAuthHelper.kt:
#    - Lisää executeRequest()-metodiin valinnaiset Referer- ja Accept-Language-otsikot
#    - Lähettää GET /Login/ChangeLanguage?lang=en|fi -kutsussa Referer- (/WorktimeStamping) ja
#      Accept-Language-otsikot, jotta ASP.NET-palvelin ei ohjaa pyyntöä /Login/Login-sivulle
#    - Varmistaa IntraCulture-evästeen (culture=en-US&uiculture=en-US / culture=fi-FI&uiculture=fi-FI)
#      ja tarkistaa automaattisesti fetchAuthenticatedPagesAllowPartial()-kutsussa, vastaako
#      olemassa olevan istunnon IntraCulture sovelluksen kieltä (korjaa myös tilanteen, jossa
#      englanti oli valittu jo ennen päivitystä)
# 3. NumeronApiClient.kt:
#    - Lisää Accept-Language-otsikon executeAjaxRequest()-kutsuihin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


# 1. SessionCookieStore.kt
def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """    fun isEnglishCulture(context: Context, baseUrl: String): Boolean {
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

    new_fn = """    fun isEnglishCulture(context: Context, baseUrl: String): Boolean {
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
    }

    fun matchesDesiredCulture(context: Context, baseUrl: String, wantEn: Boolean): Boolean {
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

    if "fun matchesDesiredCulture(" not in text and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: lisätty matchesDesiredCulture()")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


# 2. BackgroundAuthHelper.kt
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_apply = """    private fun desiredServerLangCode(context: Context): String =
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

    new_apply = """    private fun desiredServerLangCode(context: Context): String =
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
    }"""

    if "private fun ensureIntraCultureCookie(" not in text and old_apply in text:
        text = text.replace(old_apply, new_apply, 1)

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
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: Referer, Accept-Language & automaattinen IntraCulture-synkronointi")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 3. NumeronApiClient.kt
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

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
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: lisätty Accept-Language-otsikko AJAX-pyyntöihin")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("NumeronApiClient.kt", patch_numeron_api_client),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
