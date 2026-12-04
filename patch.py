#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti korjaus-, suorituskyky- ja yhdistelypatch (patch.py)
# - ShiftReminderReceiver.kt:
#   * Poistaa käyttämättömän import kotlinx.coroutines.launch -rivin
# - ShiftDomainUtils.kt:
#   * Lisää keskitetyn vuoroluokittelun (ShiftCategory + classifyShift), 3 viikon jaksologiikan
#     (PeriodRange + resolvePeriodRange), viikonpäivätaulukot (FI_WEEKDAYS/EN_WEEKDAYS) sekä
#     atomisen tiedostokirjoituksen (writeFileAtomically)
# - SessionCookieStore.kt & BackgroundAuthHelper.kt:
#   * Yhdistää Set-Cookie-parsinnan yhteen SessionCookieStore.applySetCookieHeadersToMap-funktioon
# - NumeronCacheStore.kt, NumeronApiClient.kt & QuickStampActivity.kt:
#   * Päivittää WebView-varapolun vahvistaman leimaussuunnan välimuistiin (updateCachedNextDirection)
#     ennen widgetin ja QS-tilen päivitystä
#   * Siirtää QuickStampGreetingHelper.buildGreeting-kutsun pois pääsäikeeltä taustasäikeeseen
# - SettingsDialogHelper.kt:
#   * Suojaa myös "Hae ja päivitä työvuorot nyt" (btnSync) ja "Hallitse kalenterimuutoksia"
#     (btnChanges) -painikkeet tallentamattomien muutosten varmistusdialogilla
# - CalendarSyncHelper.kt:
#   * Lisää lastModified/length-tarkistuksen loadCachedShifts-metodiin (ei turhaa levylukua muistiosumalla)
#   * Käyttää ShiftDomainUtils.writeFileAtomically- ja classifyShift-apumetodeja
# - ShiftWidgetProvider.kt:
#   * Siirtää pääsäikeestä tulevat updateAllWidgets-kutsut AppCoroutines.launchIo-taustasäikeeseen
#   * Käyttää ShiftDomainUtils.classifyShift- ja viikonpäivätaulukoita
# - NumeronParser.kt:
#   * Poistaa erillisen 4 säikeen ThreadPoolExecutorin (commentFetchPool) ja muuttaa
#     enrichShiftsWithListCommentsFromCircleDates-funktion suspend-korutiiniksi (Dispatchers.IO)
# - NativeShiftsView.kt & NativeRequestsView.kt:
#   * Lisää onDetachedFromWindow()-peruutukset loadJob/prefetchJob-korutiineille
#   * Delegoi jaksologiikan, vuoroluokittelun ja viikonpäivätaulukot ShiftDomainUtilsiin
# - PeriodBalanceManager.kt, ScheduleShareHelper.kt, NativeStampView.kt ym.:
#   * Keskittää atominen kirjoitus, jaksologiikka, vuoroluokittelu ja viikonpäivät ShiftDomainUtilsiin
#   * Siivoaa redundantit täydet pakettipolut normaaleiksi importeiksi
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


SHIFT_DOMAIN_UTILS_KT = """package fi.numeron.vuorovahti

import android.content.Context
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Keskitetty domain-logiikka vuorojen kestoille ja luokittelulle, kotiosastotarkistukselle,
 * 3 viikon jaksologiikalle, toiverajoille, viikonpäiville, tiedostokirjoitukselle ja HTTP UA:lle.
 */
internal object ShiftDomainUtils {

    enum class ShiftCategory { MORNING, EVENING, NIGHT }

    data class PeriodRange(
        val index: Long,
        val start: LocalDate,
        val end: LocalDate
    )

    const val PREFS_NAME = "NumeronPrefs"
    const val PERIOD_DAYS = 21L
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    val FI_WEEKDAYS = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
    val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\\\s+")
    private val fileIoLock = Any()

    fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
    }

    fun classifyShift(
        startMinutes: Int,
        endMinutes: Int,
        crossesMidnight: Boolean = endMinutes < startMinutes
    ): ShiftCategory = when {
        crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> ShiftCategory.NIGHT
        startMinutes >= 11 * 60 + 30 -> ShiftCategory.EVENING
        else -> ShiftCategory.MORNING
    }

    fun classifyShift(shift: CalendarDisplayShift): ShiftCategory =
        classifyShift(shift.startMinutes, shift.endMinutes, shift.endMinutes < shift.startMinutes)

    fun classifyShift(shift: WorkShift): ShiftCategory {
        val startMin = shift.start.hour * 60 + shift.start.minute
        val endMin = shift.end.hour * 60 + shift.end.minute
        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMin < startMin
        return classifyShift(startMin, endMin, crossesMidnight)
    }

    fun shiftDurationMinutes(startMinutes: Int, endMinutes: Int): Int =
        if (endMinutes >= startMinutes) {
            endMinutes - startMinutes
        } else {
            (24 * 60 - startMinutes) + endMinutes
        }

    fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        shiftDurationMinutes(shift.startMinutes, shift.endMinutes)

    fun normalizeUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")
    }

    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeUnitToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = candidatesRaw
            .map { normalizeUnitToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false
        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()
        return isOtherLocation(homeUnitRaw, *candidatesRaw)
    }

    fun resolvePeriodAnchorMonday(context: Context): LocalDate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsedAnchor = try {
            LocalDate.parse(rawAnchor)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsedAnchor.with(DayOfWeek.MONDAY)
    }

    fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val monday = date.with(DayOfWeek.MONDAY)
        val idx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, monday), PERIOD_DAYS)
        val start = anchorMonday.plusDays(idx * PERIOD_DAYS)
        return PeriodRange(idx, start, start.plusDays(PERIOD_DAYS - 1L))
    }

    fun resolvePeriodRange(context: Context, date: LocalDate): PeriodRange =
        resolvePeriodRange(date, resolvePeriodAnchorMonday(context))

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
        return when {
            targetIdx < currentIdx -> if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
            targetIdx == currentIdx -> if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            else -> null
        }
    }

    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
        return targetIdx < currentIdx + 2L
    }

    fun writeFileAtomically(file: File, content: String) {
        synchronized(fileIoLock) {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
                tmp.delete()
                try {
                    file.writeText(content, Charsets.UTF_8)
                } catch (_: Exception) {
                }
            }
        }
    }
}
"""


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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, _ = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
    write_text_keep_nl(path, content, nl)
    return True


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def replace_outside_imports(text: str, old: str, new: str) -> str:
    lines = text.splitlines()
    out = []
    for line in lines:
        if line.lstrip().startswith("import ") or line.lstrip().startswith("package "):
            out.append(line)
        else:
            out.append(line.replace(old, new))
    res = "\n".join(out)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def prune_unused_imports(text: str) -> str:
    lines = text.splitlines()
    body = "\n".join(
        l for l in lines if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    kept = []
    for line in lines:
        m = re.match(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?\s*$", line.strip())
        if m and not m.group(1).endswith(".*"):
            sym = m.group(2) or m.group(1).split(".")[-1]
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        kept.append(line)
    res = "\n".join(kept)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace("import kotlinx.coroutines.launch\n", "")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: poistettu käyttämätön kotlinx.coroutines.launch -import")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_merge = """    fun mergeFromSetCookieHeaders(
        context: Context,
        baseUrl: String,
        rawHeaders: Collection<String>
    ) {
        if (rawHeaders.isEmpty()) return
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(context)
            var changed = false
            if (cachedHost.isNotEmpty() && cachedHost != host) {
                cachedCookies.clear()
                sessionEpoch++
                changed = true
            }
            cachedHost = host
            for (raw in rawHeaders) {
                val pair = raw.substringBefore(";").trim()
                val eqIdx = pair.indexOf('=')
                if (eqIdx <= 0) continue
                val name = pair.substring(0, eqIdx).trim()
                val value = pair.substring(eqIdx + 1).trim()
                val attrs = raw.substringAfter(";", "")
                val expiredByMaxAge = attrs.split(";").any { attr ->
                    val trimmed = attr.trim()
                    trimmed.equals("Max-Age=0", ignoreCase = true) ||
                        trimmed.startsWith("Max-Age=-", ignoreCase = true)
                }
                if (value.isEmpty() || expiredByMaxAge) {
                    if (cachedCookies.remove(name) != null) changed = true
                } else if (cachedCookies[name] != value) {
                    cachedCookies[name] = value
                    changed = true
                }
            }
            if (changed) {
                persistLocked(context)
            }
        }
    }"""

    new_merge = """    fun applySetCookieHeadersToMap(
        target: MutableMap<String, String>,
        rawHeaders: Collection<String>
    ): Boolean {
        var changed = false
        for (raw in rawHeaders) {
            val pair = raw.substringBefore(";").trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            val attrs = raw.substringAfter(";", "")
            val expiredByMaxAge = attrs.split(";").any { attr ->
                val trimmed = attr.trim()
                trimmed.equals("Max-Age=0", ignoreCase = true) ||
                    trimmed.startsWith("Max-Age=-", ignoreCase = true)
            }
            if (value.isEmpty() || expiredByMaxAge) {
                if (target.remove(name) != null) changed = true
            } else if (target[name] != value) {
                target[name] = value
                changed = true
            }
        }
        return changed
    }

    fun mergeFromSetCookieHeaders(
        context: Context,
        baseUrl: String,
        rawHeaders: Collection<String>
    ) {
        if (rawHeaders.isEmpty()) return
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(context)
            var changed = false
            if (cachedHost.isNotEmpty() && cachedHost != host) {
                cachedCookies.clear()
                sessionEpoch++
                changed = true
            }
            cachedHost = host
            if (applySetCookieHeadersToMap(cachedCookies, rawHeaders)) {
                changed = true
            }
            if (changed) {
                persistLocked(context)
            }
        }
    }"""

    if "fun applySetCookieHeadersToMap(" not in text and old_merge in text:
        text = text.replace(old_merge, new_merge, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: yhteinen applySetCookieHeadersToMap-parsinta")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cookies = """                conn.headerFields
                    .filterKeys { it != null && it.equals("Set-Cookie", ignoreCase = true) }
                    .values
                    .flatten()
                    .forEach { rawCookie ->
                        val pair = rawCookie.substringBefore(";").trim()
                        val eqIndex = pair.indexOf('=')
                        if (eqIndex > 0) {
                            val name = pair.substring(0, eqIndex).trim()
                            val value = pair.substring(eqIndex + 1).trim()
                            val attrs = rawCookie.substringAfter(";", "")
                            val expired = attrs.split(";").any { attr ->
                                val trimmed = attr.trim()
                                trimmed.equals("Max-Age=0", ignoreCase = true) ||
                                    trimmed.startsWith("Max-Age=-", ignoreCase = true)
                            }
                            if (value.isNotEmpty() && !expired) {
                                cookieStore[name] = value
                            } else {
                                cookieStore.remove(name)
                            }
                        }
                    }"""

    new_cookies = """                val setCookies = conn.headerFields
                    .filterKeys { it != null && it.equals("Set-Cookie", ignoreCase = true) }
                    .values
                    .flatten()
                if (setCookies.isNotEmpty()) {
                    SessionCookieStore.applySetCookieHeadersToMap(cookieStore, setCookies)
                }"""

    if old_cookies in text:
        text = text.replace(old_cookies, new_cookies, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: Set-Cookie-parsinta delegoitu SessionCookieStoreen")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_write = """    private fun writeFileAtomically(file: File, content: String) {
        synchronized(cacheIoLock) {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
                tmp.delete()
                try {
                    file.writeText(content, Charsets.UTF_8)
                } catch (_: Exception) {
                }
            }
        }
    }"""

    new_write = """    private fun writeFileAtomically(file: File, content: String) {
        synchronized(cacheIoLock) {
            ShiftDomainUtils.writeFileAtomically(file, content)
        }
    }

    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) {
        val nextDir = if (stampedIn) "OUT" else "IN"
        val btnText = if (stampedIn) "Ulos" else "Sisään"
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
    }"""

    if "fun updateCachedNextDirection(" not in text and old_write in text:
        text = text.replace(old_write, new_write, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: updateCachedNextDirection ja ShiftDomainUtils.writeFileAtomically")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.LocalDateTime")
    text = replace_outside_imports(text, "java.time.LocalDateTime.of(date, time)", "LocalDateTime.of(date, time)")

    old_delegate = """    fun loadCachedStampingState(context: Context): StampingPageState? =
        NumeronCacheStore.loadCachedStampingState(context)"""
    new_delegate = """    fun loadCachedStampingState(context: Context): StampingPageState? =
        NumeronCacheStore.loadCachedStampingState(context)

    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) =
        NumeronCacheStore.updateCachedNextDirection(context, stampedIn)"""

    if "fun updateCachedNextDirection(" not in text and old_delegate in text:
        text = text.replace(old_delegate, new_delegate, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: updateCachedNextDirection-delegaatti ja LocalDateTime-import")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_jobs = """    private var activeJob: Job? = null
    private var timeoutRunnable: Runnable? = null"""
    new_jobs = """    private var activeJob: Job? = null
    private var greetingJob: Job? = null
    private var lastFinalStyle: ResultStyle? = null
    private var timeoutRunnable: Runnable? = null"""
    if "private var greetingJob: Job? = null" not in text and old_jobs in text:
        text = text.replace(old_jobs, new_jobs, 1)

    old_new_intent = """            isCompleted = false
            isClosing = false
            sessionRetried = false
            activeJob?.cancel()"""
    new_new_intent = """            isCompleted = false
            isClosing = false
            sessionRetried = false
            lastFinalStyle = null
            activeJob?.cancel()
            greetingJob?.cancel()"""
    if "lastFinalStyle = null" not in text and old_new_intent in text:
        text = text.replace(old_new_intent, new_new_intent, 1)

    old_show_final = """        if (isCompleted || isFinishing || isDestroyed) return
        isCompleted = true
        cancelTimeout()"""
    new_show_final = """        if (isCompleted || isFinishing || isDestroyed) return
        isCompleted = true
        lastFinalStyle = style
        cancelTimeout()"""
    if "lastFinalStyle = style" not in text and old_show_final in text:
        text = text.replace(old_show_final, new_show_final, 1)

    old_greeting_start = """        val finalGreeting = QuickStampGreetingHelper.buildGreeting(this, isEnding)
        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = if (en) "Have a great workday!" else "Hyvää työpäivää!",
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    if (en) "Confirming stamp (test)…" else "Vahvistetaan leimausta (testi)…"
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                    subtitle = if (en) "$targetText • at $nowTime (Test – not saved)" else "$targetText • klo $nowTime (Testi – ei tallennettu)",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = true)"""

    new_greeting_start = """        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = if (en) "Have a great workday!" else "Hyvää työpäivää!",
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                val finalGreeting = withContext(Dispatchers.IO) {
                    QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
                }
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    if (en) "Confirming stamp (test)…" else "Vahvistetaan leimausta (testi)…"
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                    subtitle = if (en) "$targetText • at $nowTime (Test – not saved)" else "$targetText • klo $nowTime (Testi – ei tallennettu)",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        greetingText.visibility = View.GONE
        greetingJob?.cancel()
        greetingJob = scope.launch {
            val payload = withContext(Dispatchers.IO) {
                QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
            }
            if (isFinishing || isDestroyed || isClosing) return@launch
            val finalStyle = lastFinalStyle
            if (finalStyle == ResultStyle.WARNING || finalStyle == ResultStyle.ERROR) return@launch
            applyGreetingPayload(payload, forceNeutralWhileLoading = !isCompleted)
            if (isCompleted && finalStyle == ResultStyle.SUCCESS) {
                styleGreetingBox(usePositiveStyle = true, animate = true)
            }
        }"""

    if "greetingJob = scope.launch {" not in text and old_greeting_start in text:
        text = text.replace(old_greeting_start, new_greeting_start, 1)

    old_wv_confirm = """                    CookieManager.getInstance().flush()
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)"""

    new_wv_confirm = """                    CookieManager.getInstance().flush()
                    val appCtx = applicationContext
                    ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
                    AppCoroutines.launchIo {
                        SessionCookieStore.importFromWebViewCookieManager(appCtx, baseUrl)
                        NumeronApiClient.updateCachedNextDirection(appCtx, stampedIn = wantIn)
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)
                    }"""

    if "NumeronApiClient.updateCachedNextDirection(appCtx, stampedIn = wantIn)" not in text and old_wv_confirm in text:
        text = text.replace(old_wv_confirm, new_wv_confirm, 1)

    old_destroy = """        activeJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)"""
    new_destroy = """        activeJob?.cancel()
        greetingJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)"""
    if "activeJob?.cancel()\n        greetingJob?.cancel()\n        mainHandler" not in text and old_destroy in text:
        text = text.replace(old_destroy, new_destroy, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: taustasäikeen tervehdys ja WebView-varapolun välimuistipäivitys")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_close_fn = """        var unsavedConfirmShowing = false
        fun handleRequestClose() {
            if (!hasUnsavedChanges()) {
                dialog.dismiss()
                return
            }
            if (unsavedConfirmShowing) return
            unsavedConfirmShowing = true"""

    new_close_fn = """        var unsavedConfirmShowing = false
        var pendingAfterSaveAction: (() -> Unit)? = null
        fun handleRequestClose(afterClose: (() -> Unit)? = null) {
            if (!hasUnsavedChanges()) {
                dialog.dismiss()
                afterClose?.invoke()
                return
            }
            if (unsavedConfirmShowing) return
            unsavedConfirmShowing = true"""

    if "var pendingAfterSaveAction: (() -> Unit)? = null" not in text and old_close_fn in text:
        text = text.replace(old_close_fn, new_close_fn, 1)

    old_discard = """                setOnClickListener {
                    sheet.dismiss()
                    dialog.dismiss()
                }
            }
            val bSaveNow = Button(context).apply {
                text = if (en) "Save" else "Tallenna"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    sheet.dismiss()
                    btnSave.performClick()
                }"""

    new_discard = """                setOnClickListener {
                    sheet.dismiss()
                    dialog.dismiss()
                    afterClose?.invoke()
                }
            }
            val bSaveNow = Button(context).apply {
                text = if (en) "Save" else "Tallenna"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    pendingAfterSaveAction = afterClose
                    sheet.dismiss()
                    btnSave.performClick()
                }"""

    if "pendingAfterSaveAction = afterClose" not in text and old_discard in text:
        text = text.replace(old_discard, new_discard, 1)

    old_sync_changes = """        btnSync.setOnClickListener {
            dialog.dismiss()
            onManualSync()
        }
        btnChanges.setOnClickListener {
            dialog.dismiss()
            onManageChanges()
        }"""

    new_sync_changes = """        btnSync.setOnClickListener {
            handleRequestClose { onManualSync() }
        }
        btnChanges.setOnClickListener {
            handleRequestClose { onManageChanges() }
        }"""

    if old_sync_changes in text:
        text = text.replace(old_sync_changes, new_sync_changes, 1)

    old_finish_save = """            fun finishSave(forceSync: Boolean = false) {
                dialog.dismiss()
                onSaved()
                if ((shouldTriggerSync || forceSync) && !isDemo && savedUser.isNotEmpty() && savedPass.isNotEmpty() && normalizedUrl.isNotEmpty()) {
                    ShiftReminderReceiver.triggerImmediateSync(context)
                }
            }"""

    new_finish_save = """            fun finishSave(forceSync: Boolean = false) {
                val followUp = pendingAfterSaveAction
                pendingAfterSaveAction = null
                dialog.dismiss()
                onSaved()
                if (followUp != null) {
                    followUp.invoke()
                } else if ((shouldTriggerSync || forceSync) && !isDemo && savedUser.isNotEmpty() && savedPass.isNotEmpty() && normalizedUrl.isNotEmpty()) {
                    ShiftReminderReceiver.triggerImmediateSync(context)
                }
            }"""

    if "val followUp = pendingAfterSaveAction" not in text and old_finish_save in text:
        text = text.replace(old_finish_save, new_finish_save, 1)

    old_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            collapsibleAnimators.values.toList()"""
    new_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            pendingAfterSaveAction = null
            collapsibleAnimators.values.toList()"""
    if old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: btnSync ja btnChanges käyttävät tallentamattomien muutosten varmistusta")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cache_vars = """    private val cacheLock = Any()
    @Volatile
    private var cachedShiftsRawJson: String? = null
    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null"""

    new_cache_vars = """    private val cacheLock = Any()
    @Volatile
    private var cachedShiftsModMs: Long = -1L
    @Volatile
    private var cachedShiftsFileLen: Long = -1L
    @Volatile
    private var cachedShiftsRawJson: String? = null
    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null"""

    if "private var cachedShiftsModMs: Long = -1L" not in text and old_cache_vars in text:
        text = text.replace(old_cache_vars, new_cache_vars, 1)

    old_pick_color = """        val startMinutes = shift.start.hour * 60 + shift.start.minute
        val endMinutes = shift.end.hour * 60 + shift.end.minute
        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMinutes < startMinutes

        return when {
            crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> keys.purpleKey
            startMinutes >= 11 * 60 + 30 -> keys.orangeKey
            else -> keys.greenKey
        }"""

    new_pick_color = """        return when (ShiftDomainUtils.classifyShift(shift)) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> keys.purpleKey
            ShiftDomainUtils.ShiftCategory.EVENING -> keys.orangeKey
            ShiftDomainUtils.ShiftCategory.MORNING -> keys.greenKey
        }"""

    if old_pick_color in text:
        text = text.replace(old_pick_color, new_pick_color, 1)

    old_io_re = re.compile(
        r"    private fun writeShiftsFileAtomicallyLocked\(file: File, content: String\) \{[\s\S]*?"
        r"        if \(raw == null\) return null"
    )

    new_io_block = """    fun clearCachedShifts(context: Context) {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            cachedShiftsModMs = -1L
            cachedShiftsFileLen = -1L
            cachedShiftsRawJson = null
            cachedShiftsList = null
            try {
                shiftsCacheFile(appCtx).delete()
            } catch (_: Exception) {
            }
        }
        try {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("cached_work_shifts_json")
                .apply()
        } catch (_: Exception) {
        }
    }

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
        val appCtx = context.applicationContext
        val zone = ZoneId.systemDefault()
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                if (shift.isAllDayLeave) {
                    put("startDate", shift.start.toLocalDate().toString())
                    put("endDate", shift.end.toLocalDate().toString())
                    put("startMs", shift.start.toInstant(ZoneOffset.UTC).toEpochMilli())
                    put("endMs", shift.end.toInstant(ZoneOffset.UTC).toEpochMilli())
                } else {
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }
        val raw = arr.toString()
        val snapshot = shifts.toList()
        synchronized(cacheLock) {
            val file = shiftsCacheFile(appCtx)
            ShiftDomainUtils.writeFileAtomically(file, raw)
            cachedShiftsRawJson = raw
            cachedShiftsList = snapshot
            cachedShiftsModMs = file.lastModified()
            cachedShiftsFileLen = file.length()
        }
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("cached_work_shifts_json")) {
            prefs.edit().remove("cached_work_shifts_json").apply()
        }
        if (updateWidgets) {
            ShiftWidgetProvider.updateAllWidgets(appCtx)
        }
    }

    fun hasCachedShifts(context: Context): Boolean {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            if (!cachedShiftsRawJson.isNullOrBlank()) return true
        }
        val file = shiftsCacheFile(appCtx)
        if (file.exists() && file.length() > 2L) return true
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !legacyRaw.isNullOrBlank()
    }

    fun loadCachedShifts(context: Context): List<WorkShift>? {
        val appCtx = context.applicationContext
        var loadedModMs = -1L
        var loadedFileLen = -1L
        val raw: String? = synchronized(cacheLock) {
            val file = shiftsCacheFile(appCtx)
            if (file.exists()) {
                val modMs = file.lastModified()
                val fileLen = file.length()
                val mem = cachedShiftsList
                if (mem != null && modMs > 0L && modMs == cachedShiftsModMs && fileLen == cachedShiftsFileLen) {
                    return mem
                }
                loadedModMs = modMs
                loadedFileLen = fileLen
                val diskRaw = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
                if (diskRaw != null) {
                    if (diskRaw == cachedShiftsRawJson && mem != null) {
                        cachedShiftsModMs = modMs
                        cachedShiftsFileLen = fileLen
                        return mem
                    }
                    diskRaw
                } else {
                    null
                }
            } else {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            }
        }
        if (raw == null) return null"""

    if "var loadedModMs = -1L" not in text and old_io_re.search(text):
        text = old_io_re.sub(new_io_block, text, count=1)

    old_store_mem = """        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
            }
        }"""
    new_store_mem = """        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
                cachedShiftsModMs = loadedModMs
                cachedShiftsFileLen = loadedFileLen
            }
        }"""
    if "cachedShiftsModMs = loadedModMs" not in text and old_store_mem in text:
        text = text.replace(old_store_mem, new_store_mem, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: lastModified-muistivälimuisti, writeFileAtomically ja classifyShift")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.os.Looper")

    text = text.replace('        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")\n', "")
    text = text.replace('        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")\n', "")
    text = text.replace("(if (en) EN_DOW else FI_DOW)", "(if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)")

    old_upd = """        fun updateAllWidgets(context: Context) {
            try {
                val appCtx = context.applicationContext
                val manager = AppWidgetManager.getInstance(appCtx)
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, ShiftWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val snapshot = buildSnapshot(appCtx)
                for (id in ids) {
                    applySnapshot(appCtx, manager, id, snapshot)
                }
            } catch (_: Exception) {
            }
        }"""

    new_upd = """        private fun updateAllWidgetsSync(appCtx: Context) {
            try {
                val manager = AppWidgetManager.getInstance(appCtx)
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, ShiftWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val snapshot = buildSnapshot(appCtx)
                for (id in ids) {
                    applySnapshot(appCtx, manager, id, snapshot)
                }
            } catch (_: Exception) {
            }
        }

        fun updateAllWidgets(context: Context) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                AppCoroutines.launchIo {
                    updateAllWidgetsSync(appCtx)
                }
            } else {
                updateAllWidgetsSync(appCtx)
            }
        }"""

    if "private fun updateAllWidgetsSync(" not in text and old_upd in text:
        text = text.replace(old_upd, new_upd, 1)

    old_pick = """            val startMin = shift.start.hour * 60 + shift.start.minute
            val endMin = shift.end.hour * 60 + shift.end.minute
            val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMin < startMin
            return when {
                crossesMidnight || startMin >= 20 * 60 || startMin < 4 * 60 -> nightRgb
                startMin >= 11 * 60 + 30 -> eveningRgb
                else -> morningRgb
            }"""

    new_pick = """            return when (ShiftDomainUtils.classifyShift(shift)) {
                ShiftDomainUtils.ShiftCategory.NIGHT -> nightRgb
                ShiftDomainUtils.ShiftCategory.EVENING -> eveningRgb
                ShiftDomainUtils.ShiftCategory.MORNING -> morningRgb
            }"""

    if old_pick in text:
        text = text.replace(old_pick, new_pick, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftWidgetProvider.kt: taustasäikeen updateAllWidgets ja ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] ShiftWidgetProvider.kt")
    return False


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_pool = """    private val commentFetchPool = ThreadPoolExecutor(
        4,
        4,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue()
    ).apply {
        allowCoreThreadTimeOut(true)
    }

"""
    if old_pool in text:
        text = text.replace(old_pool, "", 1)

    old_enrich_sig = "    fun enrichShiftsWithListCommentsFromCircleDates("
    new_enrich_sig = "    suspend fun enrichShiftsWithListCommentsFromCircleDates("
    if "suspend fun enrichShiftsWithListCommentsFromCircleDates(" not in text and old_enrich_sig in text:
        text = text.replace(old_enrich_sig, new_enrich_sig, 1)

    old_enrich_body = """        } else {
            val tasks = weekSampleDates.map { sampleDate ->
                Callable {
                    val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, sampleDate), cookieHeader)
                    if (listHtml != null) parseListCommentsHtml(listHtml) else emptyMap()
                }
            }
            for (future in commentFetchPool.invokeAll(tasks)) {
                try {
                    commentsMap.putAll(future.get())
                } catch (_: Exception) {
                }
            }
        }"""

    new_enrich_body = """        } else {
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

    if old_enrich_body in text:
        text = text.replace(old_enrich_body, new_enrich_body, 1)
        text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
        text = ensure_import_exact(text, "import kotlinx.coroutines.async")
        text = ensure_import_exact(text, "import kotlinx.coroutines.awaitAll")
        text = ensure_import_exact(text, "import kotlinx.coroutines.coroutineScope")

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: ThreadPoolExecutor korvattu suspend + Dispatchers.IO korutiineilla")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("    private const val PERIOD_DAYS = 21L\n", "")
    text = text.replace("start.plusDays(PERIOD_DAYS - 1L)", "start.plusDays(ShiftDomainUtils.PERIOD_DAYS - 1L)")

    old_anchor = """    fun resolveAnchorMonday(context: Context): LocalDate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsed = try {
            LocalDate.parse(raw)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsed.with(DayOfWeek.MONDAY)
    }

    fun getPeriodBoundsForDate(context: Context, date: LocalDate): Pair<LocalDate, LocalDate> {
        val anchor = resolveAnchorMonday(context)
        val monday = date.with(DayOfWeek.MONDAY)
        val daysFromAnchor = ChronoUnit.DAYS.between(anchor, monday)
        val periodIdx = Math.floorDiv(daysFromAnchor, PERIOD_DAYS)
        val start = anchor.plusDays(periodIdx * PERIOD_DAYS)
        val end = start.plusDays(PERIOD_DAYS - 1L)
        return start to end
    }"""

    new_anchor = """    fun resolveAnchorMonday(context: Context): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

    fun getPeriodBoundsForDate(context: Context, date: LocalDate): Pair<LocalDate, LocalDate> {
        val range = ShiftDomainUtils.resolvePeriodRange(context, date)
        return range.start to range.end
    }"""

    if old_anchor in text:
        text = text.replace(old_anchor, new_anchor, 1)

    old_write = """            val file = storageFile(context)
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            val jsonText = root.toString()
            tmp.writeText(jsonText, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(jsonText, Charsets.UTF_8)
                tmp.delete()
            }"""

    new_write = """            ShiftDomainUtils.writeFileAtomically(storageFile(context), root.toString())"""

    if old_write in text:
        text = text.replace(old_write, new_write, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: ShiftDomainUtils jaksologiikka ja writeFileAtomically")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace('    private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")\n', "")
    text = text.replace('    private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")\n', "")
    text = text.replace("val dows = if (en) EN_DOW else FI_DOW", "val dows = if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS")

    old_cls = """                    val crossesMidnight = shift.endMinutes < shift.startMinutes
                    val bgRgb = when {
                        crossesMidnight || shift.startMinutes >= 20 * 60 || shift.startMinutes < 4 * 60 -> {
                            nightCount++
                            nightRgb
                        }
                        shift.startMinutes >= 11 * 60 + 30 -> {
                            eveningCount++
                            eveningRgb
                        }
                        else -> {
                            morningCount++
                            morningRgb
                        }
                    }"""

    new_cls = """                    val bgRgb = when (ShiftDomainUtils.classifyShift(shift)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> {
                            nightCount++
                            nightRgb
                        }
                        ShiftDomainUtils.ShiftCategory.EVENING -> {
                            eveningCount++
                            eveningRgb
                        }
                        ShiftDomainUtils.ShiftCategory.MORNING -> {
                            morningCount++
                            morningRgb
                        }
                    }"""

    if old_cls in text:
        text = text.replace(old_cls, new_cls, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt: ShiftDomainUtils viikonpäivät ja vuoroluokittelu")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.graphics.drawable.Drawable")
    text = ensure_import_exact(text, "import android.graphics.drawable.LayerDrawable")

    text = text.replace(
        '        internal val FI_WEEKDAYS = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")\n'
        '        internal val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")',
        '        internal val FI_WEEKDAYS get() = ShiftDomainUtils.FI_WEEKDAYS\n'
        '        internal val EN_WEEKDAYS get() = ShiftDomainUtils.EN_WEEKDAYS',
    )

    old_period_helpers = """    internal fun resolvePeriodAnchorMonday(): LocalDate {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsed = try {
            LocalDate.parse(raw)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsed.with(DayOfWeek.MONDAY)
    }

    internal fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val monday = date.with(DayOfWeek.MONDAY)
        val idx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, monday), PERIOD_DAYS)
        val start = anchorMonday.plusDays(idx * PERIOD_DAYS)
        return PeriodRange(idx, start, start.plusDays(PERIOD_DAYS - 1L))
    }

    internal fun classifyShift(shift: CalendarDisplayShift): ShiftKind {
        val crossesMidnight = shift.endMinutes < shift.startMinutes
        return when {
            crossesMidnight || shift.startMinutes >= 20 * 60 || shift.startMinutes < 4 * 60 -> ShiftKind.NIGHT
            shift.startMinutes >= 11 * 60 + 30 -> ShiftKind.EVENING
            else -> ShiftKind.MORNING
        }
    }"""

    new_period_helpers = """    internal fun resolvePeriodAnchorMonday(): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

    internal fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val r = ShiftDomainUtils.resolvePeriodRange(date, anchorMonday)
        return PeriodRange(r.index, r.start, r.end)
    }

    internal fun classifyShift(shift: CalendarDisplayShift): ShiftKind = when (ShiftDomainUtils.classifyShift(shift)) {
        ShiftDomainUtils.ShiftCategory.NIGHT -> ShiftKind.NIGHT
        ShiftDomainUtils.ShiftCategory.EVENING -> ShiftKind.EVENING
        ShiftDomainUtils.ShiftCategory.MORNING -> ShiftKind.MORNING
    }"""

    if old_period_helpers in text:
        text = text.replace(old_period_helpers, new_period_helpers, 1)

    old_wrap = """    internal fun wrapOtherLocationDrawable(
        context: Context,
        baseDrawable: android.graphics.drawable.Drawable,
        radiusDp: Float
    ): android.graphics.drawable.Drawable {
        val r = UiStyleHelper.dpF(context, radiusDp)
        val stroke = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))
    }"""

    new_wrap = """    internal fun wrapOtherLocationDrawable(
        context: Context,
        baseDrawable: Drawable,
        radiusDp: Float
    ): Drawable {
        val r = UiStyleHelper.dpF(context, radiusDp)
        val stroke = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(Color.TRANSPARENT)
            setStroke(UiStyleHelper.dp(context, 2), Color.parseColor("#F59E0B"))
        }
        return LayerDrawable(arrayOf(baseDrawable, stroke))
    }"""

    if old_wrap in text:
        text = text.replace(old_wrap, new_wrap, 1)

    text = replace_outside_imports(text, "java.time.YearMonth.from(reqStart)", "YearMonth.from(reqStart)")

    old_end = """    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}"""
    new_end = """    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        prefetchJob?.cancel()
        gridContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}"""
    if "override fun onDetachedFromWindow()" not in text and old_end in text:
        text = text.replace(old_end, new_end, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: onDetachedFromWindow, ShiftDomainUtils ja FQN-siivous")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.app.DatePickerDialog",
        "import android.app.TimePickerDialog",
        "import android.text.Editable",
        "import android.text.InputFilter",
        "import android.text.TextWatcher",
        "import android.view.MotionEvent",
        "import android.widget.EditText",
        "import android.widget.Switch",
    ]:
        text = ensure_import_exact(text, imp)

    text = text.replace('        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")\n', "")
    text = text.replace('        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")\n', "")
    text = text.replace("(if (en) EN_DOW else FI_DOW)", "(if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)")

    for fqn, short in [
        ("android.view.MotionEvent", "MotionEvent"),
        ("android.widget.Switch", "Switch"),
        ("android.app.TimePickerDialog", "TimePickerDialog"),
        ("android.app.DatePickerDialog", "DatePickerDialog"),
        ("android.widget.EditText", "EditText"),
        ("android.text.InputFilter", "InputFilter"),
        ("android.text.TextWatcher", "TextWatcher"),
        ("android.text.Editable", "Editable"),
    ]:
        text = replace_outside_imports(text, fqn, short)

    old_end = """    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)

}"""
    new_end = """    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        listContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}"""
    if "override fun onDetachedFromWindow()" not in text and old_end in text:
        text = text.replace(old_end, new_end, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: onDetachedFromWindow, ShiftDomainUtils ja FQN-siivous")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.graphics.drawable.Drawable")
    text = ensure_import_exact(text, "import java.time.YearMonth")

    text = text.replace('        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")\n', "")
    text = text.replace('        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")\n', "")
    text = text.replace("(if (en) EN_DOW else FI_DOW)", "(if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)")
    text = replace_outside_imports(text, "finalDrawable: android.graphics.drawable.Drawable", "finalDrawable: Drawable")
    text = replace_outside_imports(text, "java.time.YearMonth.from(", "YearMonth.from(")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: ShiftDomainUtils viikonpäivät ja FQN-siivous")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_calendar_change_tracker_fqn(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "kotlin.math.abs(java.time.Duration.between(" in text:
        text = ensure_import_exact(text, "import java.time.Duration")
        text = ensure_import_exact(text, "import kotlin.math.abs")
        text = replace_outside_imports(text, "kotlin.math.abs(java.time.Duration.between(", "abs(Duration.between(")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt: FQN-siivous (Duration, abs)")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


def patch_native_shifts_week_list_fqn(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val weekFields = java.time.temporal.WeekFields.ISO" in text or "android.view.KeyEvent.KEYCODE_BACK" in text:
        text = ensure_import_exact(text, "import android.view.KeyEvent")
        text = ensure_import_exact(text, "import java.time.temporal.WeekFields")
        text = replace_outside_imports(text, "java.time.temporal.WeekFields.ISO", "WeekFields.ISO")
        text = replace_outside_imports(text, "android.view.KeyEvent.", "KeyEvent.")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: FQN-siivous (WeekFields, KeyEvent)")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_native_stamp_form_sheet_fqn(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "android.app.DatePickerDialog(" in text or "android.app.TimePickerDialog(" in text:
        text = ensure_import_exact(text, "import android.app.DatePickerDialog")
        text = ensure_import_exact(text, "import android.app.TimePickerDialog")
        text = replace_outside_imports(text, "android.app.DatePickerDialog(", "DatePickerDialog(")
        text = replace_outside_imports(text, "android.app.TimePickerDialog(", "TimePickerDialog(")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: FQN-siivous (DatePickerDialog, TimePickerDialog)")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    sdu_path = pkg / "ShiftDomainUtils.kt"
    if write_if_changed(sdu_path, SHIFT_DOMAIN_UTILS_KT):
        print(f"  [PÄIVITETTY] {sdu_path}")
        changed += 1
    else:
        print(f"  [OK - jo ajantasalla] {sdu_path}")

    tasks = [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
        ("NumeronParser.kt", patch_numeron_parser),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker_fqn),
        ("NativeShiftsWeekListSheet.kt", patch_native_shifts_week_list_fqn),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet_fqn),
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
