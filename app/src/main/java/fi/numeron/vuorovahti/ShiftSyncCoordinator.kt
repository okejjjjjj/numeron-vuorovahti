package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object ShiftSyncCoordinator {

    const val PREF_LAST_EXTENDED_LEAVE_SYNC_MS = "last_extended_leave_sync_ms"
    const val PREF_PAST_FETCHED_FROM_ISO = PrefKeys.PAST_HISTORY_FETCHED_FROM_ISO
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4
    private const val PAST_FETCH_CONCURRENCY = 4
    private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 24L
    private const val SHIFT_CACHE_RETENTION_MONTHS = 24L
    private const val MAX_CONSECUTIVE_EMPTY_PAST_MONTHS = 24
    val MIN_PAST_FETCH_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    private val CACHE_MONTH_FILE_REGEX = ShiftDomainUtils.MONTH_CACHE_FILE_REGEX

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
        val stoppedEarlyEmpty: Boolean = false,
        val isFullHistoryScan: Boolean = false
    )

    private val pastFetchStateLock = Any()
    @Volatile
    private var activePastFetchJob: Job? = null
    @Volatile
    private var currentPastFetchState: PastFetchUiState = PastFetchUiState()
    @Volatile
    private var pendingSyncAfterPastFetch: Boolean = false

    fun defaultPastHistoryFromDate(today: LocalDate = LocalDate.now()): LocalDate {
        val candidate = today.minusYears(2).withDayOfYear(1)
        return if (candidate.isBefore(MIN_PAST_FETCH_DATE)) MIN_PAST_FETCH_DATE else candidate
    }

    fun requestSyncAfterPastFetch(context: Context) {
        val appCtx = context.applicationContext
        val runNow = synchronized(pastFetchStateLock) {
            if (activePastFetchJob?.isActive == true) {
                pendingSyncAfterPastFetch = true
                false
            } else {
                pendingSyncAfterPastFetch = false
                true
            }
        }
        if (runNow) {
            ShiftReminderReceiver.triggerImmediateSync(appCtx)
        }
    }
    private val pastFetchListeners = CopyOnWriteArraySet<(PastFetchUiState) -> Unit>()
    private val attemptedUnitEnrichDates = ConcurrentHashMap.newKeySet<LocalDate>()

    fun clearAttemptedUnitEnrichCache() {
        attemptedUnitEnrichDates.clear()
    }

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
            pendingSyncAfterPastFetch = false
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
        val isFullScan = !fromDate.isAfter(MIN_PAST_FETCH_DATE)
        synchronized(pastFetchStateLock) {
            if (activePastFetchJob?.isActive == true) return
            updatePastFetchState(
                PastFetchUiState(
                    status = PastFetchStatus.RUNNING,
                    done = 0,
                    total = 1,
                    phaseComments = false,
                    isFullHistoryScan = isFullScan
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
                                        phaseComments = phaseComments,
                                        isFullHistoryScan = isFullScan
                                    )
                                )
                            }
                        }
                    )
                    val triggerFollowupSync: Boolean
                    val shouldUpdateWidgets: Boolean
                    synchronized(pastFetchStateLock) {
                        activePastFetchJob = null
                        triggerFollowupSync = pendingSyncAfterPastFetch
                        pendingSyncAfterPastFetch = false
                        if (currentPastFetchState.status == PastFetchStatus.CANCELLED) return@launchIo
                        if (result.authOrNetworkFailed && result.fetchedMonths == 0) {
                            shouldUpdateWidgets = false
                            updatePastFetchState(PastFetchUiState(status = PastFetchStatus.FAILED))
                        } else {
                            shouldUpdateWidgets = result.fetchedMonths > 0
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
                    if (shouldUpdateWidgets) {
                        try {
                            ShiftWidgetProvider.updateAllWidgets(appCtx)
                            QuickStampTileService.requestTileUpdate(appCtx)
                        } catch (_: Exception) {
                        }
                    }
                    if (triggerFollowupSync && !DemoModeHelper.isDemoEnabled(appCtx)) {
                        try {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        } catch (_: Exception) {
                        }
                        try {
                            NumeronRequestsApi.fetchRequests(appCtx, "active")
                        } catch (_: Throwable) {
                        }
                        try {
                            NumeronRequestsApi.prefetchNewRequestFormTemplate(appCtx)
                        } catch (_: Throwable) {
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

    fun hasSubstantialPastHistoryFetched(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        val raw = context.applicationContext.numeronPrefs()
            .getString(PREF_PAST_FETCHED_FROM_ISO, "")
            ?.trim()
            .orEmpty()
        if (raw.isEmpty()) return false
        return try {
            val fetchedFrom = LocalDate.parse(raw)
            !fetchedFrom.isAfter(today.minusMonths(11).withDayOfMonth(1))
        } catch (_: Exception) {
            false
        }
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
        circleDates: MutableSet<LocalDate>,
        missingUnitDates: MutableSet<LocalDate>? = null
    ): MonthDisplayData? {
        val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
        if (displayData != null) {
            NumeronCacheStore.saveMonthDisplayCache(context, displayData)
            if (recordEmptyMonthBalance || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                PeriodBalanceManager.recordMonthSnapshot(context, displayData)
            }
            displayData.days.values.forEach { day ->
                if (day.hasCommentCircle) circleDates.add(day.date)
            }
            missingUnitDates?.addAll(NumeronParser.findDatesNeedingShiftUnitEnrichment(displayData))
        } else {
            circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
        }
        return displayData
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
        today: LocalDate = LocalDate.now(),
        cachedPastMonths: Set<YearMonth> = emptySet()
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
            val isOngoingPeriod = !period.start.isAfter(today) && !period.end.isBefore(today)
            if (startYm !in fetchedMonths && startYm == ym.minusMonths(1)) {
                val needFuturePrev = !startYm.isBefore(nowYm) && !period.start.isBefore(today)
                val needOngoingPrev = isOngoingPeriod &&
                    startYm == nowYm.minusMonths(1) &&
                    startYm !in cachedPastMonths
                if (needFuturePrev || needOngoingPrev) {
                    extra.add(startYm)
                }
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
        val missingUnitDates = mutableSetOf<LocalDate>()
        val displayDataByYm = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Boolean>>()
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
            val md = processMonthDoc(
                context = context,
                doc = doc,
                recordEmptyMonthBalance = isNearMonth,
                circleDates = circleDates,
                missingUnitDates = missingUnitDates
            )
            if (md != null) {
                displayDataByYm[targetMonths[i]] = md to isNearMonth
            }

            fetchedMonths.add(targetMonths[i])
            rawShifts.addAll(parsed)
        }

        if (fetchedMonths.isEmpty()) return@withContext null

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma tai uusi 3 viikon
        // työvuorojakso ylittää kuukausirajan, haetaan lisäkuukausi samassa ajossa.
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val prevYm = nowYm.minusMonths(1)
        val cachedPastMonths = if (NumeronCacheStore.loadMonthDisplayCache(context, prevYm.year, prevYm.monthValue) != null) {
            setOf(prevYm)
        } else {
            emptySet()
        }
        val extraMonths = resolveBoundaryExtraMonths(
            shifts = rawShifts,
            fetchedMonths = fetchedMonths,
            anchorMonday = anchorMonday,
            cachedPastMonths = cachedPastMonths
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
                    val extraMd = processMonthDoc(
                        context = context,
                        doc = extraDoc,
                        recordEmptyMonthBalance = false,
                        circleDates = circleDates,
                        missingUnitDates = missingUnitDates
                    )
                    if (extraMd != null) {
                        displayDataByYm[extraMonths[i]] = extraMd to false
                    }
                    rawShifts.addAll(extraParsed)
                    fetchedMonths.add(extraMonths[i])
                }
            }
        }

        for (sh in rawShifts) {
            if (!sh.isAllDayLeave && (sh.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(sh.location))) {
                missingUnitDates.add(sh.start.toLocalDate())
            }
        }

        val relevantCommentDates = rawShifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        val listEnrich = if (relevantCommentDates.isNotEmpty() || missingUnitDates.isNotEmpty()) {
            NumeronParser.fetchListEnrichmentForDates(
                context = context,
                baseUrl = baseUrl,
                commentDates = relevantCommentDates,
                missingUnitDates = missingUnitDates
            )
        } else {
            NumeronParser.DayListEnrichmentResult()
        }
        if (listEnrich.shiftsByDate.isNotEmpty()) {
            for ((_, pair) in displayDataByYm) {
                val (md, recEmpty) = pair
                val updatedMd = NumeronParser.applyEnrichedShiftsToMonthDisplay(md, listEnrich.shiftsByDate)
                if (updatedMd !== md) {
                    NumeronCacheStore.saveMonthDisplayCache(context, updatedMd)
                    if (recEmpty || updatedMd.days.values.any { it.shifts.isNotEmpty() }) {
                        PeriodBalanceManager.recordMonthSnapshot(context, updatedMd)
                    }
                }
            }
        }
        val shiftsWithUnits = NumeronParser.applyEnrichedListShiftsToWorkShifts(rawShifts, listEnrich.shiftsByDate)
        val enriched = NumeronParser.applyCommentsToWorkShifts(shiftsWithUnits, listEnrich.commentsByShift)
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
            val missingUnitDates = LinkedHashSet<LocalDate>()
            val displayByYm = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Boolean>>()
            val rawShifts = mutableListOf<WorkShift>()
            val processedCounter = AtomicInteger(0)
            val hadNetworkFailure = AtomicBoolean(false)

            onProgress(0, totalMonths)

            if (!BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)) {
                return@withContext PastFetchResult(
                    fetchedMonths = 0,
                    totalMonths = totalMonths,
                    commentDatesCount = 0,
                    authOrNetworkFailed = true
                )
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
                                                displayByYm[ym] = displayData to isRecentMonth
                                                missingUnitDates.addAll(NumeronParser.findDatesNeedingShiftUnitEnrichment(displayData))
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

            val finalRawShifts = if (missingUnitDates.isNotEmpty()) {
                val enrich = try {
                    NumeronParser.fetchListEnrichmentForDates(
                        context = appCtx,
                        baseUrl = baseUrl,
                        commentDates = emptySet(),
                        missingUnitDates = missingUnitDates,
                        maxConcurrency = PAST_FETCH_CONCURRENCY
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    NumeronParser.DayListEnrichmentResult()
                }
                if (enrich.shiftsByDate.isNotEmpty()) {
                    val archiveUpdates = ArrayList<MonthDisplayData>()
                    for ((_, pair) in displayByYm) {
                        val (md, isRecentMonth) = pair
                        val updatedMd = NumeronParser.applyEnrichedShiftsToMonthDisplay(md, enrich.shiftsByDate)
                        if (updatedMd !== md) {
                            if (isRecentMonth) {
                                NumeronCacheStore.saveMonthDisplayCache(appCtx, updatedMd)
                                PeriodBalanceManager.recordMonthSnapshot(appCtx, updatedMd)
                            } else {
                                archiveUpdates.add(updatedMd)
                            }
                        }
                    }
                    if (archiveUpdates.isNotEmpty()) {
                        YearlyArchiveStore.archiveMonthsBatch(appCtx, archiveUpdates, onlyCompletedPast = true)
                    }
                    NumeronParser.applyEnrichedListShiftsToWorkShifts(rawShifts, enrich.shiftsByDate)
                } else {
                    rawShifts
                }
            } else {
                rawShifts
            }

            val merged = NumeronParser.mergeConsecutiveLeaves(finalRawShifts)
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
            val failedMonths = ArrayList<YearMonth>()
            val pastMissingUnitDates = LinkedHashSet<LocalDate>()
            val pastLoadedByYm = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Boolean>>()

            suspend fun fetchSinglePastMonth(ym: YearMonth): PastMonthFetchOutcome {
                if (ym.isBefore(recentCacheCutoffYm) && ym in alreadyArchived) {
                    return PastMonthFetchOutcome(ym = ym, ok = true, skippedArchived = true)
                }
                val html = BackgroundAuthHelper
                    .fetchAuthenticatedPagesAllowPartial(appCtx, listOf(buildMonthUrl(baseUrl, ym)))
                    ?.firstOrNull()
                if (!html.isNullOrBlank()) {
                    val doc = Jsoup.parse(html)
                    val parsed = NumeronParser.parseCalendarDoc(doc)
                    val displayData = if (parsed != null) NumeronParser.parseMonthForDisplayDoc(doc) else null
                    if (parsed != null && displayData != null) {
                        val isRecent = !ym.isBefore(recentCacheCutoffYm)
                        val localCircles = if (!isRecent) {
                            emptySet()
                        } else {
                            displayData.days.values
                                .filter { it.hasCommentCircle }
                                .mapTo(mutableSetOf()) { it.date }
                        }
                        return PastMonthFetchOutcome(
                            ym = ym,
                            ok = true,
                            parsed = parsed,
                            displayData = displayData,
                            localCircles = localCircles
                        )
                    }
                }
                return PastMonthFetchOutcome(ym = ym, ok = false)
            }

            fun recordSuccessfulOutcome(
                out: PastMonthFetchOutcome,
                pendingArchiveBatch: MutableList<MonthDisplayData>
            ) {
                val ym = out.ym
                val displayData = out.displayData
                val isRecent = !ym.isBefore(recentCacheCutoffYm)
                if (displayData != null) {
                    val missingOnMonth = NumeronParser.findDatesNeedingShiftUnitEnrichment(displayData)
                    if (missingOnMonth.isNotEmpty()) {
                        pastMissingUnitDates.addAll(missingOnMonth)
                        pastLoadedByYm[ym] = displayData to isRecent
                    }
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
            }

            for (batch in targetMonths.chunked(PAST_FETCH_CONCURRENCY)) {
                val pendingArchiveBatch = ArrayList<MonthDisplayData>()
                val outcomes = coroutineScope {
                    batch.map { ym ->
                        async(Dispatchers.IO) {
                            try {
                                fetchSinglePastMonth(ym)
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
                        failedMonths.add(out.ym)
                        continue
                    }
                    recordSuccessfulOutcome(out, pendingArchiveBatch)

                    if (!out.skippedArchived) {
                        val hasEntries = out.parsed.isNotEmpty() ||
                            (out.displayData?.days?.values?.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() } == true)
                        if (hasEntries) {
                            consecutiveEmptyMonths = 0
                        } else {
                            consecutiveEmptyMonths++
                        }
                        if (consecutiveEmptyMonths >= MAX_CONSECUTIVE_EMPTY_PAST_MONTHS && out.ym != startYm) {
                            stoppedEarlyEmpty = true
                            break
                        }
                    }
                }
                if (pendingArchiveBatch.isNotEmpty()) {
                    YearlyArchiveStore.archiveMonthsBatch(appCtx, pendingArchiveBatch, onlyCompletedPast = true)
                }
                if (stoppedEarlyEmpty) break
            }

            // Yritetään epäonnistuneet kuukaudet enintään kahdesti uudelleen peräkkäin tuoreella istunnolla
            // ja lyhyellä viiveellä, jotta rinnakkaisen haun istuntokierto tai lyhyt verkkokatko ei jätä aukkoja.
            var pendingRetries = failedMonths.toList()
            val retryDelaysMs = longArrayOf(450L, 1200L)
            for (delayMs in retryDelaysMs) {
                if (pendingRetries.isEmpty()) break
                delay(delayMs)
                val retryArchiveBatch = ArrayList<MonthDisplayData>()
                val stillFailed = ArrayList<YearMonth>()
                BackgroundAuthHelper.ensureAuthenticatedSession(appCtx, forceRefresh = true)
                for (retryYm in pendingRetries) {
                    val retryOut = try {
                        fetchSinglePastMonth(retryYm)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        PastMonthFetchOutcome(ym = retryYm, ok = false)
                    }
                    if (retryOut.ok) {
                        recordSuccessfulOutcome(retryOut, retryArchiveBatch)
                    } else {
                        stillFailed.add(retryYm)
                    }
                }
                if (retryArchiveBatch.isNotEmpty()) {
                    YearlyArchiveStore.archiveMonthsBatch(appCtx, retryArchiveBatch, onlyCompletedPast = true)
                }
                pendingRetries = stillFailed
            }
            val remainingFailedCount = pendingRetries.size

            if (fetchedMonths.isEmpty()) {
                return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
            }

            val earliestYm = earliestCheckedYm
            if (earliestYm != null && remainingFailedCount == 0) {
                val recordedFrom = if (!stoppedEarlyEmpty && earliestYm == startYm) {
                    clampedFromDate
                } else {
                    earliestYm.atDay(1)
                }
                recordEarliestFetchedDate(appCtx, recordedFrom)
            }

            val commentCutoffDate = maxOf(clampedFromDate, recentCacheCutoffYm.atDay(1))
            val relevantCircleDates = circleDates.filter { !it.isBefore(commentCutoffDate) }.toSet()
            val enrichedRecent = if (relevantCircleDates.isNotEmpty() || pastMissingUnitDates.isNotEmpty()) {
                val listEnrich = try {
                    NumeronParser.fetchListEnrichmentForDates(
                        context = appCtx,
                        baseUrl = baseUrl,
                        commentDates = relevantCircleDates,
                        missingUnitDates = pastMissingUnitDates,
                        maxConcurrency = PAST_FETCH_CONCURRENCY,
                        onProgress = { cDone, cTotal -> onProgress(cDone, cTotal, true) }
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    NumeronParser.DayListEnrichmentResult()
                }
                if (listEnrich.shiftsByDate.isNotEmpty()) {
                    val archiveUpdates = ArrayList<MonthDisplayData>()
                    for ((_, pair) in pastLoadedByYm) {
                        val (md, isDiskCache) = pair
                        val updatedMd = NumeronParser.applyEnrichedShiftsToMonthDisplay(md, listEnrich.shiftsByDate)
                        if (updatedMd !== md) {
                            if (isDiskCache) {
                                NumeronCacheStore.saveMonthDisplayCache(appCtx, updatedMd)
                            } else {
                                archiveUpdates.add(updatedMd)
                            }
                        }
                    }
                    if (archiveUpdates.isNotEmpty()) {
                        YearlyArchiveStore.archiveMonthsBatch(appCtx, archiveUpdates, onlyCompletedPast = true)
                    }
                    NumeronParser.applyEnrichedListShiftsToWorkShifts(recentShifts, listEnrich.shiftsByDate)
                } else {
                    recentShifts
                }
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

    /**
     * Paikkaa valitun vuoden kuukausivälimuistista ja pysyvästä vuosiarkistosta päivät,
     * joilla Numeronin kuukausinäkymä palautti pelkän monivuorotiivistelmän ("2 työtä") ilman
     * oikeaa työpistettä. Jokainen päivämäärä tarkistetaan verkosta enintään kerran istunnossa.
     */
    suspend fun enrichMissingShiftUnitsForYear(
        context: Context,
        baseUrl: String,
        year: Int
    ): Boolean = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || DemoModeHelper.isDemoEnabled(context)) return@withContext false
        val appCtx = context.applicationContext
        val missingDates = LinkedHashSet<LocalDate>()
        val loadedByYm = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Boolean>>()
        for (month in 1..12) {
            val diskMd = NumeronCacheStore.loadMonthDisplayCache(appCtx, year, month)
            val md = diskMd ?: YearlyArchiveStore.loadArchivedMonth(appCtx, year, month)
            if (md != null) {
                val monthMissing = NumeronParser.findDatesNeedingShiftUnitEnrichment(md)
                    .filter { it !in attemptedUnitEnrichDates }
                if (monthMissing.isNotEmpty()) {
                    missingDates.addAll(monthMissing)
                    loadedByYm[YearMonth.of(year, month)] = md to (diskMd != null)
                }
            }
        }
        if (missingDates.isEmpty()) return@withContext false

        attemptedUnitEnrichDates.addAll(missingDates)
        val enrich = try {
            NumeronParser.fetchListEnrichmentForDates(
                context = appCtx,
                baseUrl = baseUrl,
                commentDates = emptySet(),
                missingUnitDates = missingDates,
                maxConcurrency = PAST_FETCH_CONCURRENCY
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return@withContext false
        }
        if (enrich.shiftsByDate.isEmpty()) return@withContext false

        var updatedAny = false
        val archiveUpdates = ArrayList<MonthDisplayData>()
        for ((_, pair) in loadedByYm) {
            val (md, isDiskCache) = pair
            val updatedMd = NumeronParser.applyEnrichedShiftsToMonthDisplay(md, enrich.shiftsByDate)
            if (updatedMd !== md) {
                updatedAny = true
                if (isDiskCache) {
                    NumeronCacheStore.saveMonthDisplayCache(appCtx, updatedMd)
                } else {
                    archiveUpdates.add(updatedMd)
                }
            }
        }
        if (archiveUpdates.isNotEmpty()) {
            YearlyArchiveStore.archiveMonthsBatch(appCtx, archiveUpdates, onlyCompletedPast = true)
        }
        updatedAny
    }
}
