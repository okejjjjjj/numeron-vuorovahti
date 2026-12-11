package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.YearMonth

internal object ShiftSyncCoordinator {

    const val PREF_LAST_EXTENDED_LEAVE_SYNC_MS = "last_extended_leave_sync_ms"
    private const val PREF_LEGACY_PAST_SYNC_UNTIL = "past_sync_until_date"
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4
    private const val MAX_PAST_FETCH_MONTHS = 60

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
        val fetchedMonths = LinkedHashSet<YearMonth>(totalMonths)
        val circleDates = mutableSetOf<LocalDate>()
        val rawShifts = mutableListOf<WorkShift>()
        var processedCount = 0

        onProgress(0, totalMonths, false)

        for (chunk in targetMonths.chunked(3)) {
            val urls = chunk.map { buildMonthUrl(baseUrl, it) }
            val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(appCtx, urls)
            if (pages == null) {
                return@withContext PastFetchResult(
                    fetchedMonths = fetchedMonths.size,
                    totalMonths = totalMonths,
                    commentDatesCount = 0,
                    authOrNetworkFailed = true
                )
            }
            for (idx in chunk.indices) {
                val ym = chunk[idx]
                val html = pages.getOrNull(idx)
                if (!html.isNullOrBlank()) {
                    val doc = Jsoup.parse(html)
                    val parsed = NumeronParser.parseCalendarDoc(doc)
                    if (parsed != null) {
                        processMonthDoc(appCtx, doc, recordEmptyMonthBalance = true, circleDates = circleDates)
                        fetchedMonths.add(ym)
                        rawShifts.addAll(parsed)
                    }
                }
                processedCount++
            }
            onProgress(processedCount, totalMonths, false)
        }

        if (fetchedMonths.isEmpty()) {
            return@withContext PastFetchResult(0, totalMonths, 0, authOrNetworkFailed = true)
        }

        val relevantCircleDates = circleDates.filter { !it.isBefore(fromDate) }.toSet()
        val enriched = if (relevantCircleDates.isNotEmpty() && rawShifts.isNotEmpty()) {
            onProgress(totalMonths, totalMonths, true)
            NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                context = appCtx,
                baseUrl = baseUrl,
                circleDates = relevantCircleDates,
                shifts = rawShifts
            )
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
            authOrNetworkFailed = false
        )
    }
}
