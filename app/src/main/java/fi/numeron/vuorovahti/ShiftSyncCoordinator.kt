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
    const val PREF_PAST_FETCHED_FROM_ISO = "past_history_fetched_from_iso"
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4
    private const val PAST_FETCH_CONCURRENCY = 4
    private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 24L
    private const val SHIFT_CACHE_RETENTION_MONTHS = 24L
    private const val MAX_CONSECUTIVE_EMPTY_PAST_MONTHS = 24
    val MIN_PAST_FETCH_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    private val CACHE_MONTH_FILE_REGEX = Regex("^vv_month_(\\d{4})_(\\d{1,2})\\.json$")

    data class SyncResult(
        val shifts: List<WorkShift>,
        val fetchedMonths: Set<YearMonth>
    )

    data class PastFetchResult(
        val fetchedMonths: Int,
        val totalMonths: Int,
        val commentDatesCount: Int,
        val authOrNetworkFailed: Boolean,
        val stoppedEarlyEmpty: Boolean = false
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
        val commentDatesCount: Int = 0,
        val stoppedEarlyEmpty: Boolean = false
    )

    private val pastFetchStateLock = Any()
    @Volatile
    private var activePastFetchJob: Job? = null
    @Volatile
    private var currentPastFetchState: PastFetchUiState = PastFetchUiState()
    private val pastFetchListeners = CopyOnWriteArraySet<(PastFetchUiState) -> Unit>()

    fun isPastHistoryFetchRunning(): Boolean =
        currentPastFetchState.status == PastFetchStatus.RUNNING && activePastFetchJob?.isActive == true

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
                                    commentDatesCount = result.commentDatesCount,
                                    stoppedEarlyEmpty = result.stoppedEarlyEmpty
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

    internal fun buildPastFetchTargetMonths(
        fromDate: LocalDate,
        nowYm: YearMonth = YearMonth.now()
    ): List<YearMonth> {
        val minYm = YearMonth.from(MIN_PAST_FETCH_DATE)
        val requestedStartYm = YearMonth.from(fromDate)
        val startYm = when {
            requestedStartYm.isBefore(minYm) -> minYm
            requestedStartYm.isAfter(nowYm) -> nowYm
            else -> requestedStartYm
        }
        val months = ArrayList<YearMonth>()
        var cur = nowYm
        while (!cur.isBefore(startYm)) {
            months.add(cur)
            cur = cur.minusMonths(1)
        }
        if (months.isEmpty()) {
            months.add(nowYm)
        }
        return months
    }

    fun getEarliestFetchedDate(context: Context): LocalDate? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val appCtx = context.applicationContext
        var earliest: LocalDate? = null

        fun consider(candidate: LocalDate?) {
            if (candidate == null || candidate.isBefore(MIN_PAST_FETCH_DATE)) return
            if (earliest == null || candidate.isBefore(earliest)) {
                earliest = candidate
            }
        }

        val savedIso = appCtx.numeronPrefs().getString(PREF_PAST_FETCHED_FROM_ISO, null)?.trim()
        if (!savedIso.isNullOrEmpty()) {
            try {
                consider(LocalDate.parse(savedIso))
            } catch (_: Exception) {
            }
        }

        consider(YearlyArchiveStore.getEarliestArchivedMonth(appCtx)?.atDay(1))

        try {
            appCtx.cacheDir?.listFiles()?.forEach { f ->
                if (!f.isFile || f.length() <= 32L) return@forEach
                val m = CACHE_MONTH_FILE_REGEX.matchEntire(f.name) ?: return@forEach
                val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
                if (y in 2000..2100 && mo in 1..12) {
                    consider(LocalDate.of(y, mo, 1))
                }
            }
        } catch (_: Exception) {
        }

        return earliest
    }

    private fun recordEarliestFetchedDate(context: Context, date: LocalDate) {
        val clamped = if (date.isBefore(MIN_PAST_FETCH_DATE)) MIN_PAST_FETCH_DATE else date
        val prefs = context.applicationContext.numeronPrefs()
        val existing = try {
            prefs.getString(PREF_PAST_FETCHED_FROM_ISO, null)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                LocalDate.parse(it)
            }
        } catch (_: Exception) {
            null
        }
        if (existing == null || clamped.isBefore(existing)) {
            prefs.edit().putString(PREF_PAST_FETCHED_FROM_ISO, clamped.toString()).apply()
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

    internal fun resolveBoundaryExtraMonths(
        shifts: List<WorkShift>,
        fetchedMonths: Set<YearMonth>,
        anchorMonday: LocalDate,
        today: LocalDate = LocalDate.now()
    ): Set<YearMonth> {
        if (fetchedMonths.isEmpty()) return emptySet()
        val nowYm = YearMonth.from(today)
        val extra = LinkedHashSet<YearMonth>()
        val lastYm = fetchedMonths.maxOrNull() ?: return emptySet()
        if (hasBoundaryCrossingLeave(shifts, lastYm)) {
            val nextYm = lastYm.plusMonths(1)
            if (nextYm !in fetchedMonths) extra.add(nextYm)
        }
        for (sh in shifts) {
            if (sh.isAllDayLeave) continue
            val d = sh.start.toLocalDate()
            if (d.isBefore(today)) continue
            val ym = YearMonth.from(d)
            if (ym !in fetchedMonths) continue
            val period = ShiftDomainUtils.resolvePeriodRange(d, anchorMonday)
            val startYm = YearMonth.from(period.start)
            val endYm = YearMonth.from(period.end)
            if (endYm !in fetchedMonths && endYm == ym.plusMonths(1)) {
                extra.add(endYm)
            }
            if (startYm !in fetchedMonths &&
                startYm == ym.minusMonths(1) &&
                !startYm.isBefore(nowYm) &&
                !period.start.isBefore(today)
            ) {
                extra.add(startYm)
            }
        }
        return extra
    }

    suspend fun fetchAndParseMonths(
        context: Context,
        baseUrl: String,
        includeExtendedLeaves: Boolean
    ): SyncResult? = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) return@withContext null

        val prefs = context.numeronPrefs()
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

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma tai uusi 3 viikon
        // työvuorojakso ylittää kuukausirajan, haetaan lisäkuukausi samassa ajossa.
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val extraMonths = resolveBoundaryExtraMonths(
            shifts = rawShifts,
            fetchedMonths = fetchedMonths,
            anchorMonday = anchorMonday
        ).toList()
        if (extraMonths.isNotEmpty()) {
            val extraPages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(
                context,
                extraMonths.map { buildMonthUrl(baseUrl, it) }
            )
            if (extraPages != null) {
                for (i in extraMonths.indices) {
                    val extraHtml = extraPages.getOrNull(i) ?: continue
                    val extraDoc = Jsoup.parse(extraHtml)
                    val extraParsed = NumeronParser.parseCalendarDoc(extraDoc) ?: continue
                    processMonthDoc(context, extraDoc, recordEmptyMonthBalance = false, circleDates = circleDates)
                    rawShifts.addAll(extraParsed)
                    fetchedMonths.add(extraMonths[i])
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
                                        val isRecentMonth = !ym.isBefore(balanceCutoffYm)
                                        synchronized(collectorLock) {
                                            if (displayData != null) {
                                                if (isRecentMonth) {
                                                    NumeronCacheStore.saveMonthDisplayCache(appCtx, displayData)
                                                    PeriodBalanceManager.recordMonthSnapshot(appCtx, displayData)
                                                } else {
                                                    YearlyArchiveStore.archiveMonth(appCtx, displayData, onlyCompletedPast = true)
                                                }
                                            }
                                            fetchedMonths.add(ym)
                                            if (isRecentMonth) {
                                                rawShifts.addAll(parsed)
                                            }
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

    private data class PastMonthFetchOutcome(
        val ym: YearMonth,
        val ok: Boolean,
        val parsed: List<WorkShift> = emptyList(),
        val displayData: MonthDisplayData? = null,
        val localCircles: Set<LocalDate> = emptySet(),
        val skippedArchived: Boolean = false
    )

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
            val clampedFromDate = if (fromDate.isBefore(MIN_PAST_FETCH_DATE)) MIN_PAST_FETCH_DATE else fromDate
            val targetMonths = buildPastFetchTargetMonths(clampedFromDate, nowYm)
            val startYm = targetMonths.last()
            val recentCacheCutoffYm = nowYm.minusMonths(SHIFT_CACHE_RETENTION_MONTHS)
            val balanceCutoffYm = nowYm.minusMonths(BALANCE_SNAPSHOT_MAX_AGE_MONTHS)

            val totalMonths = targetMonths.size
            val fetchedMonths = LinkedHashSet<YearMonth>(totalMonths)
            val recentFetchedMonths = LinkedHashSet<YearMonth>()
            val circleDates = mutableSetOf<LocalDate>()
            val recentShifts = mutableListOf<WorkShift>()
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

            var consecutiveEmptyMonths = 0
            var stoppedEarlyEmpty = false
            var earliestCheckedYm: YearMonth? = null
            val alreadyArchived = YearlyArchiveStore.getArchivedYearMonths(appCtx).toHashSet()

            for (batch in targetMonths.chunked(PAST_FETCH_CONCURRENCY)) {
                val pendingArchiveBatch = ArrayList<MonthDisplayData>()
                val outcomes = coroutineScope {
                    batch.map { ym ->
                        async(Dispatchers.IO) {
                            try {
                                if (ym.isBefore(recentCacheCutoffYm) && ym in alreadyArchived) {
                                    return@async PastMonthFetchOutcome(ym = ym, ok = true, skippedArchived = true)
                                }
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(appCtx, listOf(buildMonthUrl(baseUrl, ym)))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) {
                                    val doc = Jsoup.parse(html)
                                    val parsed = NumeronParser.parseCalendarDoc(doc)
                                    if (parsed != null) {
                                        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
                                        val isRecent = !ym.isBefore(recentCacheCutoffYm)
                                        val localCircles = if (!isRecent) {
                                            emptySet()
                                        } else if (displayData != null) {
                                            displayData.days.values
                                                .filter { it.hasCommentCircle }
                                                .mapTo(mutableSetOf()) { it.date }
                                        } else {
                                            NumeronParser.extractCircleDatesFromDoc(doc)
                                        }
                                        PastMonthFetchOutcome(
                                            ym = ym,
                                            ok = true,
                                            parsed = parsed,
                                            displayData = displayData,
                                            localCircles = localCircles
                                        )
                                    } else {
                                        PastMonthFetchOutcome(ym = ym, ok = false)
                                    }
                                } else {
                                    PastMonthFetchOutcome(ym = ym, ok = false)
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                PastMonthFetchOutcome(ym = ym, ok = false)
                            } finally {
                                onProgress(processedCounter.incrementAndGet(), totalMonths, false)
                            }
                        }
                    }.awaitAll()
                }

                for (out in outcomes) {
                    if (!out.ok) {
                        hadNetworkFailure.set(true)
                        continue
                    }
                    val ym = out.ym
                    val displayData = out.displayData
                    val isRecent = !ym.isBefore(recentCacheCutoffYm)
                    if (displayData != null) {
                        if (isRecent) {
                            NumeronCacheStore.saveMonthDisplayCache(appCtx, displayData)
                            if (!ym.isBefore(balanceCutoffYm)) {
                                PeriodBalanceManager.recordMonthSnapshot(appCtx, displayData)
                            }
                        } else {
                            pendingArchiveBatch.add(displayData)
                        }
                    }
                    fetchedMonths.add(ym)
                    if (isRecent) {
                        recentFetchedMonths.add(ym)
                        recentShifts.addAll(out.parsed)
                        circleDates.addAll(out.localCircles)
                    }
                    val curEarliest = earliestCheckedYm
                    if (curEarliest == null || ym.isBefore(curEarliest)) {
                        earliestCheckedYm = ym
                    }

                    if (!out.skippedArchived) {
                        val hasEntries = out.parsed.isNotEmpty() ||
                            (displayData?.days?.values?.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() } == true)
                        if (hasEntries) {
                            consecutiveEmptyMonths = 0
                        } else {
                            consecutiveEmptyMonths++
                        }
                        if (consecutiveEmptyMonths >= MAX_CONSECUTIVE_EMPTY_PAST_MONTHS && ym != startYm) {
                            stoppedEarlyEmpty = true
                            break
                        }
                    }
                }
                if (pendingArchiveBatch.isNotEmpty()) {
                    YearlyArchiveStore.archiveMonthsBatch(appCtx, pendingArchiveBatch, onlyCompletedPast = true)
                }
                earliestCheckedYm?.let { curE ->
                    recordEarliestFetchedDate(appCtx, if (curE == startYm && !stoppedEarlyEmpty) clampedFromDate else curE.atDay(1))
                }
                if (stoppedEarlyEmpty) break
            }

            if (fetchedMonths.isEmpty()) {
                return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
            }

            val earliestYm = earliestCheckedYm
            if (earliestYm != null) {
                val recordedFrom = if (!stoppedEarlyEmpty && earliestYm == startYm) {
                    clampedFromDate
                } else {
                    earliestYm.atDay(1)
                }
                recordEarliestFetchedDate(appCtx, recordedFrom)
            }

            val commentCutoffDate = maxOf(clampedFromDate, recentCacheCutoffYm.atDay(1))
            val relevantCircleDates = circleDates.filter { !it.isBefore(commentCutoffDate) }.toSet()
            val enrichedRecent = if (relevantCircleDates.isNotEmpty()) {
                try {
                    NumeronParser.fetchAndCacheListCommentsFromCircleDates(
                        context = appCtx,
                        baseUrl = baseUrl,
                        circleDates = relevantCircleDates,
                        maxConcurrency = PAST_FETCH_CONCURRENCY,
                        onProgress = { cDone, cTotal -> onProgress(cDone, cTotal, true) }
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
                recentShifts
            } else {
                recentShifts
            }

            if (recentFetchedMonths.isNotEmpty()) {
                val mergedRecent = NumeronParser.mergeConsecutiveLeaves(enrichedRecent)
                CalendarSyncHelper.mergeAndSaveCachedShifts(
                    context = appCtx,
                    fetchedMonths = recentFetchedMonths,
                    newShifts = mergedRecent,
                    updateWidgets = false
                )
            }

            PastFetchResult(
                fetchedMonths = fetchedMonths.size,
                totalMonths = if (stoppedEarlyEmpty) fetchedMonths.size else totalMonths,
                commentDatesCount = relevantCircleDates.size,
                authOrNetworkFailed = hadNetworkFailure.get() && fetchedMonths.isEmpty(),
                stoppedEarlyEmpty = stoppedEarlyEmpty
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PastFetchResult(0, 0, 0, authOrNetworkFailed = true)
        }
    }
}
