package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.YearMonth

internal object ShiftSyncCoordinator {

    private const val PREFS_NAME = "NumeronPrefs"
    const val PREF_LAST_EXTENDED_LEAVE_SYNC_MS = "last_extended_leave_sync_ms"
    private const val EXTENDED_SYNC_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val NORMAL_MONTHS_AHEAD = 1
    private const val EXTENDED_MONTHS_AHEAD = 4

    data class SyncResult(
        val shifts: List<WorkShift>,
        val fetchedMonths: Set<YearMonth>,
        val extendedIncluded: Boolean
    )

    fun isExtendedLeaveSyncDue(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastMs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, 0L)
        return lastMs <= 0L || (nowMs - lastMs) >= EXTENDED_SYNC_INTERVAL_MS
    }

    fun invalidateExtendedLeaveSync(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, 0L)
            .apply()
    }

    private fun buildMonthUrl(baseUrl: String, ym: YearMonth): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/Calendar/Month?month=${ym.monthValue}&year=${ym.year}"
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
            val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
            if (displayData != null) {
                NumeronCacheStore.saveMonthDisplayCache(context, displayData)
                if (isNearMonth || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                    PeriodBalanceManager.recordMonthSnapshot(context, displayData)
                }
                displayData.days.values.forEach { day ->
                    if (day.hasCommentCircle) circleDates.add(day.date)
                }
            } else {
                circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
            }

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
                    val extraDisplay = NumeronParser.parseMonthForDisplayDoc(extraDoc)
                    if (extraDisplay != null) {
                        NumeronCacheStore.saveMonthDisplayCache(context, extraDisplay)
                        if (extraDisplay.days.values.any { it.shifts.isNotEmpty() }) {
                            PeriodBalanceManager.recordMonthSnapshot(context, extraDisplay)
                        }
                        extraDisplay.days.values.forEach { day ->
                            if (day.hasCommentCircle) circleDates.add(day.date)
                        }
                    } else {
                        circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(extraDoc))
                    }
                    rawShifts.addAll(extraParsed)
                    fetchedMonths.add(extraYm)
                }
            }
        }

        val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
        val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
            baseUrl = baseUrl,
            cookieHeader = cookies,
            circleDates = circleDates,
            shifts = rawShifts
        )
        val merged = NumeronParser.mergeConsecutiveLeaves(enriched)

        if (includeExtendedLeaves && allExtendedSucceeded) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, System.currentTimeMillis())
                .apply()
        }

        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths,
            extendedIncluded = allExtendedSucceeded
        )
    }
}
