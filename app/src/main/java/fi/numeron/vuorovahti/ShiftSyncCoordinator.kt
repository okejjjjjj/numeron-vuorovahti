package fi.numeron.vuorovahti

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
