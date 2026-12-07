#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 1: Verkkokutsut, IntraCulture-varmistus & päivämääräparsinta (patch.py)
#
# 1. BackgroundAuthHelper.kt:
#    - Eriyttää IntraCulture-tarkistuksen ja synkronoinnin julkiseksi
#      ensureDesiredSessionCulture(context)-apumetodiksi ja käyttää sitä myös
#      fetchAuthenticatedPagesAllowPartial()-metodissa
# 2. NumeronRequestsApi.kt:
#    - Kutsuu BackgroundAuthHelper.ensureDesiredSessionCulture(context) fetchRequests()-
#      ja submitRequestForm()-metodeissa ennen AJAX-POST-kutsuja
# 3. NumeronParser.kt, NumeronApiClient.kt, ShiftSyncCoordinator.kt & NativeShiftsView.kt:
#    - Korvaa NumeronParser.fetchHtmlWithCookies()-putken BackgroundAuthHelper.fetchAuthenticatedPages*()-
#      kutsuilla (Accept-Language, IntraCulture ja automaattinen uudelleenkirjautuminen)
#    - Yhdistää parseListCommentsHtml()- ja parseDayListRangeHtml()-metodien duplikoidun
#      div.schedule-day-container[date] -jäsennyksen yhteen parseScheduleContainerDate()-apumetodiin
#    - Poistaa käyttämättömäksi jäävät importit NumeronParser.kt:stä
# 4. NativeRequestsFormSheet.kt:
#    - Yhtenäistää toivetyypin vaihdon päivämäärämuotoilun vastaamaan palvelinlomakkeen
#      formaattia (MM/dd/yyyy englanninkielisessä istunnossa, dd.MM.yyyy suomenkielisessä)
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


# 1. BackgroundAuthHelper.kt
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_resolve_anchor = "    private fun resolveUrl(baseUrl: String, target: String): String {"
    new_ensure_culture = """    suspend fun ensureDesiredSessionCulture(context: Context): Boolean = withContext(Dispatchers.IO) {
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
            if (applyServerLanguageCookie(context, baseUrl, curStore)) {
                SessionCookieStore.replaceAll(context, baseUrl, curStore)
                true
            } else {
                ensureIntraCultureCookie(curStore, wantEn)
                SessionCookieStore.replaceAll(context, baseUrl, curStore)
                false
            }
        }
    }

    private fun resolveUrl(baseUrl: String, target: String): String {"""

    if "suspend fun ensureDesiredSessionCulture(" not in text and old_resolve_anchor in text:
        text = text.replace(old_resolve_anchor, new_ensure_culture, 1)

    old_inline_culture = """        } else if (!SessionCookieStore.matchesDesiredCulture(context, baseUrl, wantEn)) {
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

    new_inline_culture = """        } else if (!SessionCookieStore.matchesDesiredCulture(context, baseUrl, wantEn)) {
            ensureDesiredSessionCulture(context)
            cookies = readCookiesFromManager()
        }"""

    if old_inline_culture in text:
        text = text.replace(old_inline_culture, new_inline_culture, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: eriytetty ensureDesiredSessionCulture()")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 2. NumeronRequestsApi.kt
def patch_numeron_requests_api(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_submit_start = """        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59bcb5b4))
        }"""

    new_submit_start = """        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.ui_59bcb5b4))
        }
        BackgroundAuthHelper.ensureDesiredSessionCulture(context)"""

    if "BackgroundAuthHelper.ensureDesiredSessionCulture(context)" not in text and old_submit_start in text:
        text = text.replace(old_submit_start, new_submit_start, 1)

    old_fetch_auth = """            if (!NumeronApiClient.isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            }

            var json = executeRequestsPost(context, baseUrl, filter)"""

    new_fetch_auth = """            if (!NumeronApiClient.isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            } else {
                BackgroundAuthHelper.ensureDesiredSessionCulture(context)
            }

            var json = executeRequestsPost(context, baseUrl, filter)"""

    if old_fetch_auth in text:
        text = text.replace(old_fetch_auth, new_fetch_auth, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: ensureDesiredSessionCulture() toivehakuun & lähetykseen")
        return True
    print("  [OK - jo sovellettu] NumeronRequestsApi.kt")
    return False


# 3. NumeronParser.kt
def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.content.Context")

    old_comments_date = """    fun parseListCommentsHtml(listHtml: String): Map<Pair<LocalDate, LocalTime?>, String> {
        val doc = Jsoup.parse(listHtml)
        val comments = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()

        for (dayContainer in doc.select("div.schedule-day-container[date]")) {
            val dateAttr = dayContainer.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }"""

    new_comments_date = """    private fun parseScheduleContainerDate(rawDate: String): LocalDate? {
        val dateParts = rawDate.trim().split("-")
        if (dateParts.size != 3) return null
        val month = dateParts[0].toIntOrNull() ?: return null
        val day = dateParts[1].toIntOrNull() ?: return null
        val year = dateParts[2].toIntOrNull() ?: return null
        return try {
            LocalDate.of(year, month, day)
        } catch (_: Exception) {
            null
        }
    }

    fun parseListCommentsHtml(listHtml: String): Map<Pair<LocalDate, LocalTime?>, String> {
        val doc = Jsoup.parse(listHtml)
        val comments = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()

        for (dayContainer in doc.select("div.schedule-day-container[date]")) {
            val date = parseScheduleContainerDate(dayContainer.attr("date")) ?: continue"""

    if "private fun parseScheduleContainerDate(" not in text and old_comments_date in text:
        text = text.replace(old_comments_date, new_comments_date, 1)

    old_range_date = """        for (el in doc.select("div.schedule-day-container[date]")) {

            val dateAttr = el.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }"""

    new_range_date = """        for (el in doc.select("div.schedule-day-container[date]")) {
            val date = parseScheduleContainerDate(el.attr("date")) ?: continue"""

    if old_range_date in text:
        text = text.replace(old_range_date, new_range_date, 1)

    old_fetch_and_enrich = """    private fun fetchHtmlWithCookies(targetUrl: String, cookieHeader: String?): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                if (!cookieHeader.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
                setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)
            }
            val code = conn.responseCode
            if (code !in 200..299 || conn.url.toString().contains("/Login", ignoreCase = true)) {
                return null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun enrichShiftsWithListCommentsFromCircleDates(
        baseUrl: String,
        cookieHeader: String?,
        circleDates: Set<LocalDate>,
        shifts: List<WorkShift>
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty() || circleDates.isEmpty()) return shifts

        val relevantDates = shifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        if (relevantDates.isEmpty()) return shifts

        val weekSampleDates = relevantDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }

        val commentsMap = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()
        if (weekSampleDates.size == 1) {
            val listUrl = buildListUrl(baseUrl, weekSampleDates.first())
            val listHtml = fetchHtmlWithCookies(listUrl, cookieHeader)
            if (listHtml != null) {
                commentsMap.putAll(parseListCommentsHtml(listHtml))
            }
        } else {
            val results = coroutineScope {
                weekSampleDates.map { sampleDate ->
                    async(Dispatchers.IO) {
                        val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, sampleDate), cookieHeader)
                        if (listHtml != null) parseListCommentsHtml(listHtml) else emptyMap()
                    }
                }.awaitAll()
            }
            for (part in results) {
                commentsMap.putAll(part)
            }
        }"""

    new_enrich = """    suspend fun enrichShiftsWithListCommentsFromCircleDates(
        context: Context,
        baseUrl: String,
        circleDates: Set<LocalDate>,
        shifts: List<WorkShift>
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty() || circleDates.isEmpty()) return shifts

        val relevantDates = shifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        if (relevantDates.isEmpty()) return shifts

        val weekSampleDates = relevantDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }

        val urls = weekSampleDates.map { buildListUrl(baseUrl, it) }
        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls).orEmpty()
        val commentsMap = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()
        for (listHtml in pages) {
            if (!listHtml.isNullOrBlank()) {
                commentsMap.putAll(parseListCommentsHtml(listHtml))
            }
        }"""

    if old_fetch_and_enrich in text:
        text = text.replace(old_fetch_and_enrich, new_enrich, 1)

    old_fetch_day_list = """    fun fetchDayListRange(baseUrl: String, cookieHeader: String?, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, weekMonday), cookieHeader) ?: return emptyList()
        return parseDayListRangeHtml(listHtml)
            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }
            .sortedBy { it.date }
    }"""

    new_fetch_day_list = """    suspend fun fetchDayListRange(context: Context, baseUrl: String, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val listHtml = BackgroundAuthHelper.fetchAuthenticatedPages(
            context,
            listOf(buildListUrl(baseUrl, weekMonday))
        )?.firstOrNull() ?: return emptyList()
        return parseDayListRangeHtml(listHtml)
            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }
            .sortedBy { it.date }
    }"""

    if old_fetch_day_list in text:
        text = text.replace(old_fetch_day_list, new_fetch_day_list, 1)

    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: fetchHtmlWithCookies poistettu, BackgroundAuthHelper & parseScheduleContainerDate()")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


# 4. NumeronApiClient.kt, ShiftSyncCoordinator.kt, NativeShiftsView.kt & NativeRequestsFormSheet.kt
SIMPLE_REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "NumeronApiClient.kt",
        [
            (
                """                var cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                var liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                if (liveEntries.isEmpty() && BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                    cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                    liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                }""",
                """                val liveEntries = NumeronParser.fetchDayListRange(context, baseUrl, anchorDate)""",
            ),
        ],
    ),
    (
        "ShiftSyncCoordinator.kt",
        [
            (
                """        val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
        val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
            baseUrl = baseUrl,
            cookieHeader = cookies,
            circleDates = circleDates,
            shifts = rawShifts
        )""",
                """        val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
            context = context,
            baseUrl = baseUrl,
            circleDates = circleDates,
            shifts = rawShifts
        )""",
            ),
        ],
    ),
    (
        "NativeShiftsView.kt",
        [
            (
                """                                    val cookies = SessionCookieStore.getCookieHeader(appCtx, baseUrlForSync)
                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        baseUrl = baseUrlForSync,
                                        cookieHeader = cookies,
                                        circleDates = circleDates,
                                        shifts = parsedWorkShifts
                                    )""",
                """                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        context = appCtx,
                                        baseUrl = baseUrlForSync,
                                        circleDates = circleDates,
                                        shifts = parsedWorkShifts
                                    )""",
            ),
        ],
    ),
    (
        "NativeRequestsFormSheet.kt",
        [
            (
                """                            val fmtSwitchDmy = NativeRequestsView.FMT_DATE
                            val cachedTypeState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
                                context = context,
                                preselectedDate = dateFrom,
                                preselectedTypeId = opt.id
                            )
                            if (cachedTypeState != null) {
                                val endStr = if (cachedTypeState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                                    dateFrom.format(fmtSwitchDmy)
                                } else {
                                    dateTo.format(fmtSwitchDmy)
                                }
                                populateForm(
                                    cachedTypeState.copy(
                                        dateFromText = dateFrom.format(fmtSwitchDmy),
                                        dateToText = endStr,
                                        infoText = preservedInfo
                                    ),
                                    minAllowedDate,
                                    dateFrom
                                )
                            } else {
                                formBox.visibility = View.GONE
                                loadingBox.visibility = View.VISIBLE
                                activeFormJob?.cancel()
                                activeFormJob = scope.launch {
                                    val diskCached = withContext(Dispatchers.IO) {
                                        NumeronRequestsApi.getCachedNewRequestFormTemplate(
                                            context = context,
                                            preselectedDate = dateFrom,
                                            preselectedTypeId = opt.id
                                        )
                                    }
                                    val reloaded = diskCached ?: NumeronRequestsApi.fetchRequestFormState(
                                        context = context,
                                        requestId = null,
                                        preselectedDate = dateFrom,
                                        preselectedTypeId = opt.id
                                    )
                                    if (!dialog.isShowing) return@launch
                                    if (reloaded != null) {
                                        val endStr = if (reloaded.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                                            dateFrom.format(fmtSwitchDmy)
                                        } else {
                                            dateTo.format(fmtSwitchDmy)
                                        }
                                        populateForm(
                                            reloaded.copy(
                                                dateFromText = dateFrom.format(fmtSwitchDmy),
                                                dateToText = endStr,
                                                infoText = preservedInfo
                                            ),
                                            minAllowedDate,
                                            dateFrom
                                        )""",
                """                            fun applySwitchedTypeState(targetState: RequestFormState) {
                                val useUsFmt = targetState.dateFromText.contains("/") ||
                                    targetState.hiddenFields["SeriesDateFrom"]?.contains("/") == true
                                val fmtForState = if (useUsFmt) {
                                    DateTimeFormatter.ofPattern("MM/dd/yyyy")
                                } else {
                                    NativeRequestsView.FMT_DATE
                                }
                                val startStr = dateFrom.format(fmtForState)
                                val endStr = if (targetState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                                    startStr
                                } else {
                                    dateTo.format(fmtForState)
                                }
                                populateForm(
                                    targetState.copy(
                                        dateFromText = startStr,
                                        dateToText = endStr,
                                        infoText = preservedInfo
                                    ),
                                    minAllowedDate,
                                    dateFrom
                                )
                            }
                            val cachedTypeState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
                                context = context,
                                preselectedDate = dateFrom,
                                preselectedTypeId = opt.id
                            )
                            if (cachedTypeState != null) {
                                applySwitchedTypeState(cachedTypeState)
                            } else {
                                formBox.visibility = View.GONE
                                loadingBox.visibility = View.VISIBLE
                                activeFormJob?.cancel()
                                activeFormJob = scope.launch {
                                    val diskCached = withContext(Dispatchers.IO) {
                                        NumeronRequestsApi.getCachedNewRequestFormTemplate(
                                            context = context,
                                            preselectedDate = dateFrom,
                                            preselectedTypeId = opt.id
                                        )
                                    }
                                    val reloaded = diskCached ?: NumeronRequestsApi.fetchRequestFormState(
                                        context = context,
                                        requestId = null,
                                        preselectedDate = dateFrom,
                                        preselectedTypeId = opt.id
                                    )
                                    if (!dialog.isShowing) return@launch
                                    if (reloaded != null) {
                                        applySwitchedTypeState(reloaded)""",
            ),
        ],
    ),
]


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("NumeronRequestsApi.kt", patch_numeron_requests_api),
        ("NumeronParser.kt", patch_numeron_parser),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for fname, pairs in SIMPLE_REPLACEMENTS:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        if fname == "NativeRequestsFormSheet.kt":
            text = ensure_import_exact(text, "import java.time.format.DateTimeFormatter")
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)
        text = remove_unused_imports_in_text(text)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
