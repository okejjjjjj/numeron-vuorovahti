#!/usr/bin/env python3
# Numeron Vuorovahti - Nopeutettu menneiden merkintöjen kertahaku (patch.py)
#
# 1. ShiftSyncCoordinator.kt:
#    - Korvaa `chunked(3)`-aallot liukuvalla 6-kertaisella rinnakkaisuudella (`Semaphore(6)`)
#      ja rinnakkaisella Jsoup-parsinnalla + levytallennuksella.
#    - Ohittaa yli 2 kk vanhat jo paikallisessa välimuistissa olevat kuukaudet ja jo haetut
#      vanhat Numeron-kommentit, jolloin uusintahaku tai aikavälin laajennus menee sekunneissa.
# 2. NumeronParser.kt:
#    - Lisää `fetchAndCacheListCommentsFromCircleDates`-funktion liukuvalla 6-kertaisella
#      rinnakkaisuudella ja edistymisseurannalla, ja käyttää sitä `enrichShiftsWithListCommentsFromCircleDates`-
#      metodissa (taaksepäin yhteensopiva oletusparametreilla).
# 3. SettingsConnectionTabBuilder.kt & values/strings.xml & values-fi/strings.xml:
#    - Näyttää edistymisen myös kommenttivaiheessa: `Haetaan Numeronin kommentteja (X/Y)…`.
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


NEW_ENRICH_BLOCK = r'''    suspend fun fetchAndCacheListCommentsFromCircleDates(
        context: Context,
        baseUrl: String,
        circleDates: Set<LocalDate>,
        maxConcurrency: Int = 6,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): Map<Pair<LocalDate, LocalTime?>, String> {
        if (baseUrl.isBlank() || circleDates.isEmpty()) return emptyMap()

        val weekSampleDates = circleDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }
            .sorted()
        if (weekSampleDates.isEmpty()) return emptyMap()

        val urls = weekSampleDates.map { buildListUrl(baseUrl, it) }
        val total = urls.size
        val commentsMap = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()
        val safeConcurrency = maxConcurrency.coerceIn(1, 8)

        if (total <= safeConcurrency) {
            onProgress?.invoke(0, total)
            val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls).orEmpty()
            for (listHtml in pages) {
                if (!listHtml.isNullOrBlank()) {
                    commentsMap.putAll(parseListCommentsHtml(listHtml))
                }
            }
            onProgress?.invoke(total, total)
        } else {
            onProgress?.invoke(0, total)
            val semaphore = Semaphore(safeConcurrency)
            val doneCounter = AtomicInteger(0)
            val perWeekMaps = coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val html = BackgroundAuthHelper
                                .fetchAuthenticatedPagesAllowPartial(context, listOf(url))
                                ?.firstOrNull()
                            val parsed = if (!html.isNullOrBlank()) parseListCommentsHtml(html) else emptyMap()
                            onProgress?.invoke(doneCounter.incrementAndGet(), total)
                            parsed
                        }
                    }
                }.awaitAll()
            }
            for (m in perWeekMaps) {
                commentsMap.putAll(m)
            }
        }

        if (commentsMap.isNotEmpty()) {
            val byDate = LinkedHashMap<LocalDate, MutableList<String>>()
            for ((dateKey, txt) in commentsMap) {
                val cleaned = txt.trim()
                if (cleaned.isNotEmpty()) {
                    val list = byDate.getOrPut(dateKey.first) { mutableListOf() }
                    if (cleaned !in list) list.add(cleaned)
                }
            }
            if (byDate.isNotEmpty()) {
                NumeronCacheStore.saveNumeronCommentStrings(context, byDate)
            }
        }

        return commentsMap
    }

    suspend fun enrichShiftsWithListCommentsFromCircleDates(
        context: Context,
        baseUrl: String,
        circleDates: Set<LocalDate>,
        shifts: List<WorkShift>,
        maxConcurrency: Int = 6,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty() || circleDates.isEmpty()) return shifts

        val relevantDates = shifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        if (relevantDates.isEmpty()) return shifts

        val commentsMap = fetchAndCacheListCommentsFromCircleDates(
            context = context,
            baseUrl = baseUrl,
            circleDates = relevantDates,
            maxConcurrency = maxConcurrency,
            onProgress = onProgress
        )
        if (commentsMap.isEmpty()) return shifts

        return shifts.map { shift ->
            if (shift.isAllDayLeave) {
                shift
            } else {
                val shiftDate = shift.start.toLocalDate()
                val shiftTime = shift.start.toLocalTime()
                val comment = commentsMap[shiftDate to shiftTime] ?: commentsMap[shiftDate to null]
                if (!comment.isNullOrBlank() && !shift.description.contains(comment, ignoreCase = true)) {
                    val newDesc = if (shift.description.isNotBlank()) {
                        "${shift.description}\n$comment"
                    } else {
                        comment
                    }
                    shift.copy(description = newDesc)
                } else {
                    shift
                }
            }
        }
    }'''
NEW_SHIFT_SYNC_COORDINATOR_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object ShiftSyncCoordinator {

    const val PREF_LAST_EXTENDED_LEAVE_SYNC_MS = "last_extended_leave_sync_ms"
    private const val PREF_LEGACY_PAST_SYNC_UNTIL = "past_sync_until_date"
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4
    private const val MAX_PAST_FETCH_MONTHS = 60
    private const val PAST_FETCH_CONCURRENCY = 6
    private const val PAST_CACHE_SKIP_OLDER_MONTHS = 2L

    data class SyncResult(
        val shifts: List<WorkShift>,
        val fetchedMonths: Set<YearMonth>
    )

    data class PastFetchResult(
        val fetchedMonths: Int,
        val totalMonths: Int,
        val commentDatesCount: Int,
        val authOrNetworkFailed: Boolean
    )

    fun isExtendedLeaveSyncDue(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastMs = context.numeronPrefs()
            .getLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, 0L)
        return lastMs <= 0L || (nowMs - lastMs) >= EXTENDED_SYNC_INTERVAL_MS
    }

    fun invalidateExtendedLeaveSync(context: Context) {
        context.numeronPrefs()
            .edit()
            .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, 0L)
            .apply()
    }

    private fun buildMonthUrl(baseUrl: String, ym: YearMonth): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/Calendar/Month?month=${ym.monthValue}&year=${ym.year}"
    }

    private fun processMonthDoc(
        context: Context,
        doc: Document,
        recordEmptyMonthBalance: Boolean,
        circleDates: MutableSet<LocalDate>
    ) {
        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
        if (displayData != null) {
            NumeronCacheStore.saveMonthDisplayCache(context, displayData)
            if (recordEmptyMonthBalance || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                PeriodBalanceManager.recordMonthSnapshot(context, displayData)
            }
            displayData.days.values.forEach { day ->
                if (day.hasCommentCircle) circleDates.add(day.date)
            }
        } else {
            circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
        }
    }

    private fun hasBoundaryCrossingLeave(shifts: List<WorkShift>, boundaryMonth: YearMonth): Boolean {
        val nextMonthFirstDay = boundaryMonth.plusMonths(1).atDay(1)
        return shifts.any { sh ->
            if (!sh.isAllDayLeave) return@any false
            val endExcl = sh.end.toLocalDate()
            !endExcl.isBefore(nextMonthFirstDay)
        }
    }

    suspend fun fetchAndParseMonths(
        context: Context,
        baseUrl: String,
        includeExtendedLeaves: Boolean
    ): SyncResult? = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) return@withContext null

        val prefs = context.numeronPrefs()
        if (prefs.contains(PREF_LEGACY_PAST_SYNC_UNTIL)) {
            prefs.edit().remove(PREF_LEGACY_PAST_SYNC_UNTIL).apply()
        }

        val nowYm = YearMonth.now()
        val monthsAhead = if (includeExtendedLeaves) EXTENDED_MONTHS_AHEAD else NORMAL_MONTHS_AHEAD
        val targetMonths = (0..monthsAhead).map { nowYm.plusMonths(it.toLong()) }
        val urls = targetMonths.map { buildMonthUrl(baseUrl, it) }

        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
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
            processMonthDoc(context, doc, recordEmptyMonthBalance = isNearMonth, circleDates = circleDates)

            fetchedMonths.add(targetMonths[i])
            rawShifts.addAll(parsed)
        }

        if (fetchedMonths.isEmpty()) return@withContext null

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma, haetaan +1 lisäkuukausi
        // jotta kuukausirajan ylittävä loma tallentuu kalenteriin kerralla täytenä.
        val lastYm = fetchedMonths.last()
        if (hasBoundaryCrossingLeave(rawShifts, lastYm)) {
            val extraYm = lastYm.plusMonths(1)
            val extraPages = BackgroundAuthHelper.fetchAuthenticatedPages(
                context,
                listOf(buildMonthUrl(baseUrl, extraYm))
            )
            val extraHtml = extraPages?.firstOrNull()
            if (extraHtml != null) {
                val extraDoc = Jsoup.parse(extraHtml)
                val extraParsed = NumeronParser.parseCalendarDoc(extraDoc)
                if (extraParsed != null) {
                    processMonthDoc(context, extraDoc, recordEmptyMonthBalance = false, circleDates = circleDates)
                    rawShifts.addAll(extraParsed)
                    fetchedMonths.add(extraYm)
                }
            }
        }

        val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
            context = context,
            baseUrl = baseUrl,
            circleDates = circleDates,
            shifts = rawShifts
        )
        val merged = NumeronParser.mergeConsecutiveLeaves(enriched)

        if (includeExtendedLeaves && allExtendedSucceeded) {
            prefs.edit()
                .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, System.currentTimeMillis())
                .apply()
        }

        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths
        )
    }

    /**
     * Kertaluontoinen menneiden merkintöjen ja kommenttien haku paikalliseen välimuistiin.
     * Käyttää liukuvaa rinnakkaisuutta (6 samanaikaista pyyntöä + rinnakkainen Jsoup-parsinta)
     * ja ohittaa yli 2 kk vanhat jo välimuistissa olevat kuukaudet.
     * Ei koske Google-kalenteriin eikä jää kuormittamaan taustasynkronointia.
     */
    suspend fun fetchPastHistoryMonths(
        context: Context,
        baseUrl: String,
        fromDate: LocalDate,
        onProgress: (done: Int, total: Int, phaseComments: Boolean) -> Unit
    ): PastFetchResult = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) {
            return@withContext PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }

        val appCtx = context.applicationContext
        val nowYm = YearMonth.now()
        val earliestAllowedYm = nowYm.minusMonths((MAX_PAST_FETCH_MONTHS - 1).toLong())
        val requestedStartYm = YearMonth.from(fromDate)
        val startYm = if (requestedStartYm.isBefore(earliestAllowedYm)) earliestAllowedYm else requestedStartYm

        val targetMonths = ArrayList<YearMonth>()
        var curYm = startYm
        while (!curYm.isAfter(nowYm)) {
            targetMonths.add(curYm)
            curYm = curYm.plusMonths(1)
        }
        if (targetMonths.isEmpty()) {
            targetMonths.add(nowYm)
        }

        val totalMonths = targetMonths.size
        val cacheSkipCutoffYm = nowYm.minusMonths(PAST_CACHE_SKIP_OLDER_MONTHS)
        val collectorLock = Any()
        val fetchedMonths = LinkedHashSet<YearMonth>(totalMonths)
        val circleDates = mutableSetOf<LocalDate>()
        val rawShifts = mutableListOf<WorkShift>()
        val monthsToFetch = ArrayList<YearMonth>(totalMonths)
        val processedCounter = AtomicInteger(0)
        var cachedSkipCount = 0

        onProgress(0, totalMonths, false)

        for (ym in targetMonths) {
            if (ym.isBefore(cacheSkipCutoffYm)) {
                val cached = NumeronCacheStore.loadMonthDisplayCache(appCtx, ym.year, ym.monthValue)
                if (cached != null) {
                    cached.days.values.forEach { day ->
                        if (day.hasCommentCircle) circleDates.add(day.date)
                    }
                    cachedSkipCount++
                    processedCounter.incrementAndGet()
                    continue
                }
            }
            monthsToFetch.add(ym)
        }

        if (cachedSkipCount > 0) {
            onProgress(processedCounter.get(), totalMonths, false)
        }

        val hadNetworkFailure = AtomicBoolean(false)
        if (monthsToFetch.isNotEmpty()) {
            if (SessionCookieStore.getCookieMap(appCtx, baseUrl).isEmpty()) {
                if (!BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)) {
                    return@withContext PastFetchResult(
                        fetchedMonths = cachedSkipCount,
                        totalMonths = totalMonths,
                        commentDatesCount = 0,
                        authOrNetworkFailed = true
                    )
                }
            }

            val semaphore = Semaphore(PAST_FETCH_CONCURRENCY)
            coroutineScope {
                monthsToFetch.map { ym ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val html = BackgroundAuthHelper
                                .fetchAuthenticatedPagesAllowPartial(appCtx, listOf(buildMonthUrl(baseUrl, ym)))
                                ?.firstOrNull()
                            if (!html.isNullOrBlank()) {
                                val doc = Jsoup.parse(html)
                                val parsed = NumeronParser.parseCalendarDoc(doc)
                                if (parsed != null) {
                                    val localCircles = mutableSetOf<LocalDate>()
                                    processMonthDoc(
                                        appCtx,
                                        doc,
                                        recordEmptyMonthBalance = true,
                                        circleDates = localCircles
                                    )
                                    synchronized(collectorLock) {
                                        fetchedMonths.add(ym)
                                        rawShifts.addAll(parsed)
                                        circleDates.addAll(localCircles)
                                    }
                                }
                            } else {
                                hadNetworkFailure.set(true)
                            }
                            onProgress(processedCounter.incrementAndGet(), totalMonths, false)
                        }
                    }
                }.awaitAll()
            }
        }

        val totalReadyMonths = fetchedMonths.size + cachedSkipCount
        if (totalReadyMonths == 0) {
            return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
        }

        val existingComments = NumeronCacheStore.loadNumeronComments(appCtx)
        val relevantCircleDates = circleDates.filter { d ->
            !d.isBefore(fromDate) && (!YearMonth.from(d).isBefore(cacheSkipCutoffYm) || d !in existingComments)
        }.toSet()

        val enriched = if (relevantCircleDates.isNotEmpty()) {
            if (rawShifts.isNotEmpty()) {
                NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                    context = appCtx,
                    baseUrl = baseUrl,
                    circleDates = relevantCircleDates,
                    shifts = rawShifts,
                    maxConcurrency = PAST_FETCH_CONCURRENCY,
                    onProgress = { cDone, cTotal -> onProgress(cDone, cTotal, true) }
                )
            } else {
                NumeronParser.fetchAndCacheListCommentsFromCircleDates(
                    context = appCtx,
                    baseUrl = baseUrl,
                    circleDates = relevantCircleDates,
                    maxConcurrency = PAST_FETCH_CONCURRENCY,
                    onProgress = { cDone, cTotal -> onProgress(cDone, cTotal, true) }
                )
                rawShifts
            }
        } else {
            rawShifts
        }

        if (fetchedMonths.isNotEmpty()) {
            val merged = NumeronParser.mergeConsecutiveLeaves(enriched)
            CalendarSyncHelper.mergeAndSaveCachedShifts(
                context = appCtx,
                fetchedMonths = fetchedMonths,
                newShifts = merged,
                updateWidgets = false
            )
        }

        PastFetchResult(
            fetchedMonths = totalReadyMonths,
            totalMonths = totalMonths,
            commentDatesCount = relevantCircleDates.size,
            authOrNetworkFailed = hadNetworkFailure.get() && totalReadyMonths == 0
        )
    }
}
'''

EN_STRINGS = [
    ("past_fetch_progress_comments_count", "Fetching Numeron comments (%1$d/%2$d)…"),
]

FI_STRINGS = [
    ("past_fetch_progress_comments_count", "Haetaan Numeronin kommentteja (%1$d/%2$d)…"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun fetchAndCacheListCommentsFromCircleDates(" in text:
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False

    needed_imports = [
        "import kotlinx.coroutines.Dispatchers",
        "import kotlinx.coroutines.async",
        "import kotlinx.coroutines.awaitAll",
        "import kotlinx.coroutines.coroutineScope",
        "import kotlinx.coroutines.sync.Semaphore",
        "import kotlinx.coroutines.sync.withPermit",
        "import java.util.concurrent.atomic.AtomicInteger",
    ]
    missing_imports = [imp for imp in needed_imports if imp not in text]
    if missing_imports:
        anchor_imp = "import android.content.Context\n"
        if anchor_imp not in text:
            anchor_imp = "import org.jsoup.Jsoup\n"
        text = text.replace(anchor_imp, anchor_imp + "\n".join(missing_imports) + "\n", 1)

    pat = re.compile(
        r'    suspend fun enrichShiftsWithListCommentsFromCircleDates\([\s\S]*?\n    \}\n\n(?=    fun mergeConsecutive)',
    )
    if not pat.search(text):
        print("  [VIRHE] enrichShiftsWithListCommentsFromCircleDates-lohkoa ei löytynyt: NumeronParser.kt")
        return False
    text = pat.sub(lambda _m: NEW_ENRICH_BLOCK + "\n\n", text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
        return True
    return False


def patch_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    norm_new = NEW_SHIFT_SYNC_COORDINATOR_KT.replace("\r\n", "\n")
    if text == norm_new:
        print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
        return False
    write_text_keep_nl(path, norm_new, nl)
    print("  [PÄIVITETTY] ShiftSyncCoordinator.kt")
    return True


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "R.string.past_fetch_progress_comments_count" in text:
        print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
        return False

    old_prog = """                                pastFetchStatusTv.text = if (phaseComments) {
                                    DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                                } else {"""
    new_prog = """                                pastFetchStatusTv.text = if (phaseComments) {
                                    if (total > 0) {
                                        DemoModeHelper.str(context, R.string.past_fetch_progress_comments_count, done, total)
                                    } else {
                                        DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                                    }
                                } else {"""
    if old_prog not in text:
        print("  [HUOM] pastFetchStatusTv-edistymislohkoa ei löytynyt (ohitetaan): SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(old_prog, new_prog, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsConnectionTabBuilder.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("NumeronParser.kt", patch_parser),
        ("ShiftSyncCoordinator.kt", patch_sync_coordinator),
        ("SettingsConnectionTabBuilder.kt", patch_connection_tab),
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
