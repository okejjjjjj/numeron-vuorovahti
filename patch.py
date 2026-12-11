#!/usr/bin/env python3
# Numeron Vuorovahti - Taustalla jatkuva menneiden merkintöjen haku, Peruuta-nappi, yläpalkki ja poistumisen esto (patch.py)
#
# 1. ShiftSyncCoordinator.kt:
#    - Sisältää säieturvallisuus- ja kaatumiskorjauksen (`PAST_FETCH_CONCURRENCY = 4`,
#      `synchronized(collectorLock)` välimuisti- ja jaksosaldokirjoituksille, `try / catch`).
#    - Keskitetty tilahallinta (`PastFetchUiState`, `startPastHistoryFetch`, `cancelPastHistoryFetch`,
#      `isPastHistoryFetchRunning`, `addPastFetchListener` / `removePastFetchListener`), jolloin haku
#      jatkuu taustalla vaikka asetuksista poistutaan.
# 2. NumeronParser.kt:
#    - Suojaa rinnakkaisen kommenttiviikkojen haun `try / catch`-lohkolla.
# 3. activity_main.xml & MainActivity.kt:
#    - Lisää demotilan palkin paikalle `bannerPastFetch`-yläpalkin (edistymisteksti + "Peruuta"-nappi).
#    - Estää sovelluksesta poistumisen takaisin-painikkeella haun ollessa käynnissä (näyttää ilmoituksen).
# 4. SettingsConnectionTabBuilder.kt:
#    - Vaihtaa "Hae nyt" -napin haun ajaksi "Peruuta"-napiksi ja pitää tilan synkassa myös asetuksiin palatessa.
#    - Asetusdialogin sulkeminen vain irrottaa UI-kuuntelijan eikä peruuta käynnissä olevaa hakua.
# 5. values/strings.xml & values-fi/strings.xml:
#    - Lisää tekstit: `past_fetch_cancel_btn` ("Peruuta" / "Cancel"), `past_fetch_cancelled`, `past_fetch_exit_blocked`.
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


NEW_SHIFT_SYNC_COORDINATOR_KT = r'''package fi.numeron.vuorovahti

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
    private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 15L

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
'''
NEW_PAST_FETCH_CARD_UI = r'''        val pastFetchCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.past_fetch_card_title))
        pastFetchCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.past_fetch_card_desc)
                textSize = 12f
                setTextColor(ui.mutedTextColor)
                setPadding(0, 0, 0, dp(8))
            }
        )
        val todayForPast = java.time.LocalDate.now()
        var selectedPastFromDate = if (todayForPast.monthValue <= 2) {
            todayForPast.minusMonths(3).withDayOfMonth(1)
        } else {
            todayForPast.withDayOfYear(1)
        }
        val pastDateFmt = java.time.format.DateTimeFormatter.ofPattern("d.M.yyyy")

        val pastFetchStatusTv = TextView(context).apply {
            text = ""
            textSize = 12.5f
            setTextColor(ui.mutedTextColor)
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }

        val pastFetchBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPickPastFrom = Button(context).apply {
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                DatePickerDialog(
                    context,
                    { _, y, m, d ->
                        selectedPastFromDate = java.time.LocalDate.of(y, m + 1, d)
                        text = DemoModeHelper.str(context, R.string.past_fetch_from_btn, selectedPastFromDate.format(pastDateFmt))
                    },
                    selectedPastFromDate.year,
                    selectedPastFromDate.monthValue - 1,
                    selectedPastFromDate.dayOfMonth
                ).apply {
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            }
        }
        btnPickPastFrom.text = DemoModeHelper.str(context, R.string.past_fetch_from_btn, selectedPastFromDate.format(pastDateFmt))

        val btnRunPastFetch = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }

        fun applyPastFetchUiState(state: ShiftSyncCoordinator.PastFetchUiState) {
            if (isDialogDismissedProvider()) return
            when (state.status) {
                ShiftSyncCoordinator.PastFetchStatus.IDLE -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    ui.styleButton(btnRunPastFetch, themeInfoBg, themeInfoBd, themeInfoFg)
                }
                ShiftSyncCoordinator.PastFetchStatus.RUNNING -> {
                    btnPickPastFrom.isEnabled = false
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_cancel_btn)
                    ui.styleButton(btnRunPastFetch, themeNegBg, themeNegBd, themeNegFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.accentColor)
                    pastFetchStatusTv.text = if (state.phaseComments) {
                        if (state.total > 0) {
                            DemoModeHelper.str(context, R.string.past_fetch_progress_comments_count, state.done, state.total)
                        } else {
                            DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                        }
                    } else {
                        DemoModeHelper.str(context, R.string.past_fetch_progress_months, state.done, state.total)
                    }
                }
                ShiftSyncCoordinator.PastFetchStatus.DONE -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    ui.styleButton(btnRunPastFetch, themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.posTextColor)
                    pastFetchStatusTv.text = if (state.commentDatesCount > 0) {
                        DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done_with_comments,
                            state.done,
                            state.total,
                            state.commentDatesCount
                        )
                    } else {
                        DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done,
                            state.done,
                            state.total
                        )
                    }
                }
                ShiftSyncCoordinator.PastFetchStatus.CANCELLED -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    ui.styleButton(btnRunPastFetch, themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.mutedTextColor)
                    pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_cancelled)
                }
                ShiftSyncCoordinator.PastFetchStatus.FAILED -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    ui.styleButton(btnRunPastFetch, themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.negTextColor)
                    pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_failed)
                }
            }
        }

        val pastFetchUiListener: (ShiftSyncCoordinator.PastFetchUiState) -> Unit = { st ->
            pastFetchStatusTv.post { applyPastFetchUiState(st) }
        }
        ShiftSyncCoordinator.addPastFetchListener(pastFetchUiListener)

        btnRunPastFetch.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            if (ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                ShiftSyncCoordinator.cancelPastHistoryFetch()
                return@setOnClickListener
            }

            val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())
            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val savedUrlNow = UrlNormalizer.getSavedBaseUrl(context)
            val isDemoNow = DemoModeHelper.isDemoEnabled(context)
            val unsavedCredsChange = isDemoNow ||
                normalizedUrl.isEmpty() ||
                normalizedUrl != savedUrlNow ||
                typedPass.isNotEmpty() ||
                typedUser.isEmpty()

            if (unsavedCredsChange) {
                pastFetchStatusTv.visibility = View.VISIBLE
                pastFetchStatusTv.setTextColor(ui.negTextColor)
                pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_save_first)
                return@setOnClickListener
            }

            ShiftSyncCoordinator.startPastHistoryFetch(
                context = context.applicationContext,
                baseUrl = savedUrlNow,
                fromDate = selectedPastFromDate
            )
        }

        pastFetchBtnRow.addView(
            btnPickPastFrom,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        pastFetchBtnRow.addView(
            btnRunPastFetch,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        pastFetchCard.addView(pastFetchBtnRow)
        pastFetchCard.addView(pastFetchStatusTv)

        fun updatePastFetchVisibility() {
            val u = editUser.text.toString().trim()
            val p = editPass.text.toString()
            val o = editOrg.text.toString().trim()
            val hasCreds = u.isNotEmpty() || p.isNotEmpty() || existingPasswordProvider().isNotEmpty()
            val isDemoCreds = o.isEmpty() || UrlNormalizer.isDemoInput(o) || DemoModeHelper.isDemoCredentials(o, u, p)
            pastFetchCard.visibility = if (hasCreds && !isDemoCreds) View.VISIBLE else View.GONE
        }
        updatePastFetchVisibility()
        editOrg.doAfterTextChanged { updatePastFetchVisibility() }
        editUser.doAfterTextChanged { updatePastFetchVisibility() }
        editPass.doAfterTextChanged { updatePastFetchVisibility() }
'''

EN_STRINGS = [
    ("past_fetch_cancel_btn", "Cancel"),
    ("past_fetch_cancelled", "Fetch cancelled."),
    ("past_fetch_exit_blocked", "Past entries fetch is running. Wait or cancel it first."),
]

FI_STRINGS = [
    ("past_fetch_cancel_btn", "Peruuta"),
    ("past_fetch_cancelled", "Haku peruutettu."),
    ("past_fetch_exit_blocked", "Menneiden merkintöjen haku on kesken. Odota tai peruuta haku."),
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


def patch_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    norm_new = NEW_SHIFT_SYNC_COORDINATOR_KT.replace("\r\n", "\n")
    if text == norm_new:
        print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
        return False
    write_text_keep_nl(path, norm_new, nl)
    print("  [PÄIVITETTY] ShiftSyncCoordinator.kt")
    return True


def patch_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "catch (ce: kotlinx.coroutines.CancellationException)" in text or (
        "import kotlinx.coroutines.CancellationException" in text
        and "catch (ce: CancellationException)" in text
    ):
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False

    old_block = """                        semaphore.withPermit {
                            val html = BackgroundAuthHelper
                                .fetchAuthenticatedPagesAllowPartial(context, listOf(url))
                                ?.firstOrNull()
                            val parsed = if (!html.isNullOrBlank()) parseListCommentsHtml(html) else emptyMap()
                            onProgress?.invoke(doneCounter.incrementAndGet(), total)
                            parsed
                        }"""

    new_block = """                        semaphore.withPermit {
                            try {
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(context, listOf(url))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) parseListCommentsHtml(html) else emptyMap()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                emptyMap()
                            } finally {
                                onProgress?.invoke(doneCounter.incrementAndGet(), total)
                            }
                        }"""

    if old_block not in text:
        print("  [OK - ei tarvetta / jo suojattu] NumeronParser.kt")
        return False

    text = text.replace(old_block, new_block, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
        return True
    return False


def patch_activity_main_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "bannerPastFetch" in text:
        print("  [OK - jo sovellettu] activity_main.xml")
        return False

    anchor = """        android:paddingVertical="4dp"
        android:visibility="gone" />"""

    banner_xml = """        android:paddingVertical="4dp"
        android:visibility="gone" />

    <LinearLayout
        android:id="@+id/bannerPastFetch"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="#1982C4"
        android:orientation="horizontal"
        android:gravity="center_vertical"
        android:paddingHorizontal="12dp"
        android:paddingVertical="4dp"
        android:visibility="gone">

        <TextView
            android:id="@+id/bannerPastFetchText"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            android:textColor="#FFFFFF"
            android:textSize="12sp"
            android:textStyle="bold"
            android:singleLine="true"
            android:ellipsize="end" />

        <TextView
            android:id="@+id/bannerPastFetchCancel"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="@string/past_fetch_cancel_btn"
            android:textColor="#FFFFFF"
            android:textSize="12sp"
            android:textStyle="bold"
            android:paddingHorizontal="10dp"
            android:paddingVertical="2dp"
            android:background="?attr/selectableItemBackground"
            android:clickable="true"
            android:focusable="true" />
    </LinearLayout>"""

    if anchor not in text:
        print("  [VIRHE] bannerDemoMode-ankkuria ei löytynyt: activity_main.xml")
        return False
    text = text.replace(anchor, banner_xml, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] activity_main.xml")
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "bannerPastFetch" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    # 1. Fields
    old_field = "    private lateinit var bannerDemoMode: TextView\n"
    new_fields = (
        "    private lateinit var bannerDemoMode: TextView\n"
        "    private lateinit var bannerPastFetch: LinearLayout\n"
        "    private lateinit var bannerPastFetchText: TextView\n"
        "    private lateinit var bannerPastFetchCancel: TextView\n"
        "    private var pastFetchBannerListener: ((ShiftSyncCoordinator.PastFetchUiState) -> Unit)? = null\n"
    )
    if old_field not in text:
        print("  [VIRHE] bannerDemoMode-kenttää ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_field, new_fields, 1)

    # 2. findViewById + listener registration in onCreate
    old_find = "        bannerDemoMode = findViewById(R.id.bannerDemoMode)\n"
    new_find = """        bannerDemoMode = findViewById(R.id.bannerDemoMode)
        bannerPastFetch = findViewById(R.id.bannerPastFetch)
        bannerPastFetchText = findViewById(R.id.bannerPastFetchText)
        bannerPastFetchCancel = findViewById(R.id.bannerPastFetchCancel)
        bannerPastFetchCancel.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            ShiftSyncCoordinator.cancelPastHistoryFetch()
        }
        val pfListener: (ShiftSyncCoordinator.PastFetchUiState) -> Unit = { st ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    updatePastFetchBanner(st)
                }
            }
        }
        pastFetchBannerListener = pfListener
        ShiftSyncCoordinator.addPastFetchListener(pfListener)
"""
    if old_find not in text:
        print("  [VIRHE] findViewById(R.id.bannerDemoMode)-ankkuria ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_find, new_find, 1)

    # 3. updatePastFetchBanner method right after updateDemoBanner
    old_demo_fn = """    private fun updateDemoBanner() {
        val isDemo = DemoModeHelper.isDemoEnabled(this)
        bannerDemoMode.visibility = if (isDemo) View.VISIBLE else View.GONE
        bannerDemoMode.text = DemoModeHelper.str(this, R.string.demo_banner_text)
        btnNavStamp.text = DemoModeHelper.str(this, R.string.nav_stamp)
        btnNavRequests.text = DemoModeHelper.str(this, R.string.nav_requests)
        btnNavShifts.text = DemoModeHelper.str(this, R.string.nav_shifts)
        btnNavSettings.text = DemoModeHelper.str(this, R.string.nav_settings)
    }"""

    new_demo_fn = old_demo_fn + """

    private fun updatePastFetchBanner(state: ShiftSyncCoordinator.PastFetchUiState) {
        if (state.status == ShiftSyncCoordinator.PastFetchStatus.RUNNING) {
            bannerPastFetch.visibility = View.VISIBLE
            bannerPastFetchCancel.text = DemoModeHelper.str(this, R.string.past_fetch_cancel_btn)
            bannerPastFetchText.text = if (state.phaseComments) {
                if (state.total > 0) {
                    DemoModeHelper.str(this, R.string.past_fetch_progress_comments_count, state.done, state.total)
                } else {
                    DemoModeHelper.str(this, R.string.past_fetch_progress_comments)
                }
            } else {
                DemoModeHelper.str(this, R.string.past_fetch_progress_months, state.done, state.total)
            }
        } else {
            bannerPastFetch.visibility = View.GONE
        }
    }"""
    if old_demo_fn not in text:
        print("  [VIRHE] updateDemoBanner-metodia ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_demo_fn, new_demo_fn, 1)

    # 4. Block exiting app via Back button while fetch is running
    old_back_stamp = """                        Tab.STAMP -> {
                            finishAndRemoveTask()
                        }"""
    new_back_stamp = """                        Tab.STAMP -> {
                            if (ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                                Toast.makeText(
                                    this@MainActivity,
                                    DemoModeHelper.str(this@MainActivity, R.string.past_fetch_exit_blocked),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                finishAndRemoveTask()
                            }
                        }"""
    if old_back_stamp not in text:
        print("  [VIRHE] Tab.STAMP finishAndRemoveTask-ankkuria ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_back_stamp, new_back_stamp, 1)

    # 5. Remove listener in onDestroy
    old_destroy = """    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }"""
    new_destroy = """    override fun onDestroy() {
        pastFetchBannerListener?.let { ShiftSyncCoordinator.removePastFetchListener(it) }
        pastFetchBannerListener = null
        scope.cancel()
        super.onDestroy()
    }"""
    if old_destroy not in text:
        print("  [VIRHE] onDestroy-ankkuria ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_destroy, new_destroy, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ShiftSyncCoordinator.startPastHistoryFetch(" in text:
        print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
        return False

    pat = re.compile(
        r'        val pastFetchCard = ui\.createSectionCard\(secConn, DemoModeHelper\.str\(context, R\.string\.past_fetch_card_title\)\).*?        editPass\.doAfterTextChanged \{ updatePastFetchVisibility\(\) \}\n',
        re.DOTALL,
    )
    if not pat.search(text):
        print("  [VIRHE] pastFetchCard-lohkoa ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = pat.sub(lambda _m: NEW_PAST_FETCH_CARD_UI, text, count=1)

    old_cancel_ret = "            cancelPastFetchJob = { pastFetchJob?.cancel() },"
    new_cancel_ret = "            cancelPastFetchJob = { ShiftSyncCoordinator.removePastFetchListener(pastFetchUiListener) },"
    if old_cancel_ret not in text:
        print("  [VIRHE] cancelPastFetchJob-palautusta ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(old_cancel_ret, new_cancel_ret, 1)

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

    xml_main = root / "app/src/main/res/layout/activity_main.xml"
    if not xml_main.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: activity_main.xml")
        return 1
    if patch_activity_main_xml(xml_main):
        changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("ShiftSyncCoordinator.kt", patch_sync_coordinator),
        ("NumeronParser.kt", patch_parser),
        ("MainActivity.kt", patch_main_activity),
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
