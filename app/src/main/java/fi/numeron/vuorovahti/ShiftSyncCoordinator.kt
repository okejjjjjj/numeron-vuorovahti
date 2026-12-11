package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object ShiftSyncCoordinator {

    const val PREF_LAST_EXTENDED_LEAVE_SYNC_MS = "last_extended_leave_sync_ms"
    private const val PREF_LEGACY_PAST_SYNC_UNTIL = "past_sync_until_date"
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4
    private const val MAX_PAST_FETCH_MONTHS = 60
    private const val PAST_FETCH_CONCURRENCY = 4
    private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 24L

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

    enum class PastFetchStatus {
        IDLE,
        RUNNING,
        DONE,
        CANCELLED,
        FAILED
    }

    data class PastFetchUiState(
        val status: PastFetchStatus = PastFetchStatus.IDLE,
        val done: Int = 0,
        val total: Int = 0,
        val phaseComments: Boolean = false,
        val commentDatesCount: Int = 0
    )

    private val pastFetchStateLock = Any()
    @Volatile
    private var activePastFetchJob: Job? = null
    @Volatile
    private var currentPastFetchState: PastFetchUiState = PastFetchUiState()
    private val pastFetchListeners = CopyOnWriteArraySet<(PastFetchUiState) -> Unit>()

    fun isPastHistoryFetchRunning(): Boolean =
        currentPastFetchState.status == PastFetchStatus.RUNNING && activePastFetchJob?.isActive == true

    fun getPastHistoryFetchState(): PastFetchUiState = currentPastFetchState

    fun addPastFetchListener(listener: (PastFetchUiState) -> Unit) {
        pastFetchListeners.add(listener)
        listener(currentPastFetchState)
    }

    fun removePastFetchListener(listener: (PastFetchUiState) -> Unit) {
        pastFetchListeners.remove(listener)
    }

    private fun updatePastFetchState(newState: PastFetchUiState) {
        currentPastFetchState = newState
        for (listener in pastFetchListeners) {
            try {
                listener(newState)
            } catch (_: Throwable) {
            }
        }
    }

    fun cancelPastHistoryFetch() {
        val jobToCancel: Job?
        synchronized(pastFetchStateLock) {
            jobToCancel = activePastFetchJob
            activePastFetchJob = null
            if (currentPastFetchState.status == PastFetchStatus.RUNNING) {
                updatePastFetchState(PastFetchUiState(status = PastFetchStatus.CANCELLED))
            }
        }
        jobToCancel?.cancel()
    }

    fun startPastHistoryFetch(
        context: Context,
        baseUrl: String,
        fromDate: LocalDate
    ) {
        val appCtx = context.applicationContext
        synchronized(pastFetchStateLock) {
            if (activePastFetchJob?.isActive == true) return
            updatePastFetchState(
                PastFetchUiState(
                    status = PastFetchStatus.RUNNING,
                    done = 0,
                    total = 1,
                    phaseComments = false
                )
            )
            activePastFetchJob = AppCoroutines.launchIo {
                try {
                    val result = fetchPastHistoryMonths(
                        context = appCtx,
                        baseUrl = baseUrl,
                        fromDate = fromDate,
                        onProgress = { done, total, phaseComments ->
                            if (currentPastFetchState.status == PastFetchStatus.RUNNING) {
                                updatePastFetchState(
                                    PastFetchUiState(
                                        status = PastFetchStatus.RUNNING,
                                        done = done,
                                        total = total,
                                        phaseComments = phaseComments
                                    )
                                )
                            }
                        }
                    )
                    synchronized(pastFetchStateLock) {
                        activePastFetchJob = null
                        if (currentPastFetchState.status == PastFetchStatus.CANCELLED) return@launchIo
                        if (result.authOrNetworkFailed && result.fetchedMonths == 0) {
                            updatePastFetchState(PastFetchUiState(status = PastFetchStatus.FAILED))
                        } else {
                            updatePastFetchState(
                                PastFetchUiState(
                                    status = PastFetchStatus.DONE,
                                    done = result.fetchedMonths,
                                    total = result.totalMonths,
                                    phaseComments = false,
                                    commentDatesCount = result.commentDatesCount
                                )
                            )
                        }
                    }
                } catch (_: CancellationException) {
                    synchronized(pastFetchStateLock) {
                        activePastFetchJob = null
                        updatePastFetchState(PastFetchUiState(status = PastFetchStatus.CANCELLED))
                    }
                } catch (_: Throwable) {
                    synchronized(pastFetchStateLock) {
                        activePastFetchJob = null
                        updatePastFetchState(PastFetchUiState(status = PastFetchStatus.FAILED))
                    }
                }
            }
        }
    }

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
     * Käyttää säieturvallista liukuvaa rinnakkaisuutta (4 samanaikaista pyyntöä) ja
     * serialisoi välimuisti- ja jaksosaldokirjoitukset lukolla kaatumisten estämiseksi.
     * Ei koske Google-kalenteriin eikä jää kuormittamaan taustasynkronointia.
     */
    /**
     * Hakee valitun vuoden puuttuvat kuukaudet (esim. edellisen vuoden vuosikoostetta varten)
     * paikalliseen kuukausivälimuistiin ja työvuorovälimuistiin. Ei koske Google-kalenteriin.
     */
    suspend fun fetchYearMonths(
        context: Context,
        baseUrl: String,
        year: Int,
        months: List<Int>,
        onProgress: (done: Int, total: Int) -> Unit
    ): PastFetchResult = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) {
            return@withContext PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }

        try {
            val appCtx = context.applicationContext
            val nowYm = YearMonth.now()
            val balanceCutoffYm = nowYm.minusMonths(BALANCE_SNAPSHOT_MAX_AGE_MONTHS)
            val targetMonths = months
                .filter { it in 1..12 }
                .distinct()
                .sorted()
                .map { YearMonth.of(year, it) }
                .filter { !it.isAfter(nowYm) }

            if (targetMonths.isEmpty()) {
                return@withContext PastFetchResult(0, 0, 0, authOrNetworkFailed = false)
            }

            val totalMonths = targetMonths.size
            val collectorLock = Any()
            val fetchedMonths = LinkedHashSet<YearMonth>(totalMonths)
            val rawShifts = mutableListOf<WorkShift>()
            val processedCounter = AtomicInteger(0)
            val hadNetworkFailure = AtomicBoolean(false)

            onProgress(0, totalMonths)

            if (SessionCookieStore.getCookieMap(appCtx, baseUrl).isEmpty()) {
                if (!BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)) {
                    return@withContext PastFetchResult(
                        fetchedMonths = 0,
                        totalMonths = totalMonths,
                        commentDatesCount = 0,
                        authOrNetworkFailed = true
                    )
                }
            }

            val semaphore = Semaphore(PAST_FETCH_CONCURRENCY)
            coroutineScope {
                targetMonths.map { ym ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            try {
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(appCtx, listOf(buildMonthUrl(baseUrl, ym)))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) {
                                    val doc = Jsoup.parse(html)
                                    val parsed = NumeronParser.parseCalendarDoc(doc)
                                    if (parsed != null) {
                                        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
                                        val shouldRecordBalance = !ym.isBefore(balanceCutoffYm)
                                        synchronized(collectorLock) {
                                            if (displayData != null) {
                                                NumeronCacheStore.saveMonthDisplayCache(appCtx, displayData)
                                                if (shouldRecordBalance) {
                                                    PeriodBalanceManager.recordMonthSnapshot(appCtx, displayData)
                                                }
                                            }
                                            fetchedMonths.add(ym)
                                            rawShifts.addAll(parsed)
                                        }
                                    }
                                } else {
                                    hadNetworkFailure.set(true)
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                hadNetworkFailure.set(true)
                            } finally {
                                onProgress(processedCounter.incrementAndGet(), totalMonths)
                            }
                        }
                    }
                }.awaitAll()
            }

            if (fetchedMonths.isEmpty()) {
                return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
            }

            val merged = NumeronParser.mergeConsecutiveLeaves(rawShifts)
            CalendarSyncHelper.mergeAndSaveCachedShifts(
                context = appCtx,
                fetchedMonths = fetchedMonths,
                newShifts = merged,
                updateWidgets = false
            )

            PastFetchResult(
                fetchedMonths = fetchedMonths.size,
                totalMonths = totalMonths,
                commentDatesCount = 0,
                authOrNetworkFailed = hadNetworkFailure.get() && fetchedMonths.isEmpty()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }
    }

    suspend fun fetchPastHistoryMonths(
        context: Context,
        baseUrl: String,
        fromDate: LocalDate,
        onProgress: (done: Int, total: Int, phaseComments: Boolean) -> Unit
    ): PastFetchResult = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) {
            return@withContext PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }

        try {
            val appCtx = context.applicationContext
            val nowYm = YearMonth.now()
            val earliestAllowedYm = nowYm.minusMonths((MAX_PAST_FETCH_MONTHS - 1).toLong())
            val requestedStartYm = YearMonth.from(fromDate)
            val startYm = if (requestedStartYm.isBefore(earliestAllowedYm)) earliestAllowedYm else requestedStartYm
            val balanceCutoffYm = nowYm.minusMonths(BALANCE_SNAPSHOT_MAX_AGE_MONTHS)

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
            val collectorLock = Any()
            val fetchedMonths = LinkedHashSet<YearMonth>(totalMonths)
            val circleDates = mutableSetOf<LocalDate>()
            val rawShifts = mutableListOf<WorkShift>()
            val processedCounter = AtomicInteger(0)
            val hadNetworkFailure = AtomicBoolean(false)

            onProgress(0, totalMonths, false)

            if (SessionCookieStore.getCookieMap(appCtx, baseUrl).isEmpty()) {
                if (!BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)) {
                    return@withContext PastFetchResult(
                        fetchedMonths = 0,
                        totalMonths = totalMonths,
                        commentDatesCount = 0,
                        authOrNetworkFailed = true
                    )
                }
            }

            val semaphore = Semaphore(PAST_FETCH_CONCURRENCY)
            coroutineScope {
                targetMonths.map { ym ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            try {
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(appCtx, listOf(buildMonthUrl(baseUrl, ym)))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) {
                                    val doc = Jsoup.parse(html)
                                    val parsed = NumeronParser.parseCalendarDoc(doc)
                                    if (parsed != null) {
                                        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
                                        val localCircles = if (displayData != null) {
                                            displayData.days.values
                                                .filter { it.hasCommentCircle }
                                                .mapTo(mutableSetOf()) { it.date }
                                        } else {
                                            NumeronParser.extractCircleDatesFromDoc(doc).toMutableSet()
                                        }
                                        val shouldRecordBalance = !ym.isBefore(balanceCutoffYm)
                                        synchronized(collectorLock) {
                                            if (displayData != null) {
                                                NumeronCacheStore.saveMonthDisplayCache(appCtx, displayData)
                                                if (shouldRecordBalance) {
                                                    PeriodBalanceManager.recordMonthSnapshot(appCtx, displayData)
                                                }
                                            }
                                            fetchedMonths.add(ym)
                                            rawShifts.addAll(parsed)
                                            circleDates.addAll(localCircles)
                                        }
                                    }
                                } else {
                                    hadNetworkFailure.set(true)
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                hadNetworkFailure.set(true)
                            } finally {
                                onProgress(processedCounter.incrementAndGet(), totalMonths, false)
                            }
                        }
                    }
                }.awaitAll()
            }

            if (fetchedMonths.isEmpty()) {
                return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
            }

            val relevantCircleDates = circleDates.filter { !it.isBefore(fromDate) }.toSet()
            val enriched = if (relevantCircleDates.isNotEmpty() && rawShifts.isNotEmpty()) {
                try {
                    NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                        context = appCtx,
                        baseUrl = baseUrl,
                        circleDates = relevantCircleDates,
                        shifts = rawShifts,
                        maxConcurrency = PAST_FETCH_CONCURRENCY,
                        onProgress = { cDone, cTotal -> onProgress(cDone, cTotal, true) }
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    rawShifts
                }
            } else {
                rawShifts
            }

            val merged = NumeronParser.mergeConsecutiveLeaves(enriched)
            CalendarSyncHelper.mergeAndSaveCachedShifts(
                context = appCtx,
                fetchedMonths = fetchedMonths,
                newShifts = merged,
                updateWidgets = false
            )

            PastFetchResult(
                fetchedMonths = fetchedMonths.size,
                totalMonths = totalMonths,
                commentDatesCount = relevantCircleDates.size,
                authOrNetworkFailed = hadNetworkFailure.get() && fetchedMonths.isEmpty()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }
    }
}
