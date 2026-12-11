#!/usr/bin/env python3
# Numeron Vuorovahti - Kertakäyttöinen menneiden merkintöjen haku + vanhan taustasynkronointiasetuksen poisto (patch.py)
#
# 1. ShiftSyncCoordinator.kt:
#    - Poistaa `past_sync_until_date`-logiikan kokonaan taustasynkronoinnista (`fetchAndParseMonths`)
#      ja siivoaa mahdollisen vanhan `past_sync_until_date`-avaimen pois `SharedPreferences`-asetuksista.
#    - Lisää erillisen kertakäyttöisen `fetchPastHistoryMonths`-metodin, joka hakee menneet kuukaudet
#      ja niiden `.circle`-kommentit paikalliseen välimuistiin erissä edistymisseurannalla koskematta
#      Google-kalenteriin.
# 2. SettingsConnectionTabBuilder.kt:
#    - Korvaa aiemman "Synkronoi menneet merkinnät päivään" -asetuskortin kertakäyttöisellä
#      "Hae menneet merkinnät" -kortilla (päivämäärävalitsin + "Hae nyt" -nappi + tilateksti).
#    - Poistaa `getSelectedPastUntilIso`-kentän ja lisää `cancelPastFetchJob`-peruutuksen.
# 3. SettingsDialogHelper.kt:
#    - Poistaa `past_sync_until_date`-tallennuksen ja korvaa sen eksplisiittisellä `.remove("past_sync_until_date")`-
#      siivouksella sekä kutsuu `connTab.cancelPastFetchJob()` dialogin sulkeutuessa.
# 4. SettingsBackupManager.kt:
#    - Poistaa `"past_sync_until_date"`-avaimen `SAFE_PREF_KEYS`-joukosta.
# 5. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidut tekstit kertakäyttöiselle haulle (FI/EN).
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
'''
PAST_FETCH_CARD_UI = r'''        val pastFetchCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.past_fetch_card_title))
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

        var pastFetchJob: Job? = null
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
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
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

                isEnabled = false
                btnPickPastFrom.isEnabled = false
                pastFetchStatusTv.visibility = View.VISIBLE
                pastFetchStatusTv.setTextColor(ui.accentColor)
                pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_progress_months, 0, 1)

                val appCtx = context.applicationContext
                val targetFromDate = selectedPastFromDate
                pastFetchJob?.cancel()
                pastFetchJob = AppCoroutines.launchIo {
                    val result = ShiftSyncCoordinator.fetchPastHistoryMonths(
                        context = appCtx,
                        baseUrl = savedUrlNow,
                        fromDate = targetFromDate,
                        onProgress = { done, total, phaseComments ->
                            pastFetchStatusTv.post {
                                if (isDialogDismissedProvider()) return@post
                                pastFetchStatusTv.text = if (phaseComments) {
                                    DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                                } else {
                                    DemoModeHelper.str(context, R.string.past_fetch_progress_months, done, total)
                                }
                            }
                        }
                    )
                    withContext(Dispatchers.Main) {
                        if (isDialogDismissedProvider()) return@withContext
                        isEnabled = true
                        btnPickPastFrom.isEnabled = true
                        if (result.authOrNetworkFailed && result.fetchedMonths == 0) {
                            pastFetchStatusTv.setTextColor(ui.negTextColor)
                            pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_failed)
                        } else {
                            pastFetchStatusTv.setTextColor(ui.posTextColor)
                            pastFetchStatusTv.text = if (result.commentDatesCount > 0) {
                                DemoModeHelper.str(
                                    context,
                                    R.string.past_fetch_done_with_comments,
                                    result.fetchedMonths,
                                    result.totalMonths,
                                    result.commentDatesCount
                                )
                            } else {
                                DemoModeHelper.str(
                                    context,
                                    R.string.past_fetch_done,
                                    result.fetchedMonths,
                                    result.totalMonths
                                )
                            }
                        }
                    }
                }
            }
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
    ("past_fetch_card_title", "Fetch past entries"),
    ("past_fetch_card_desc", "Fetches past shifts and Numeron comments into local cache from the selected date to today (one-time fetch, does not add to Google Calendar)."),
    ("past_fetch_from_btn", "From: %1$s"),
    ("past_fetch_run_btn", "Fetch now"),
    ("past_fetch_save_first", "Save your credentials first before fetching past entries."),
    ("past_fetch_progress_months", "Fetching months (%1$d/%2$d)…"),
    ("past_fetch_progress_comments", "Fetching Numeron comments…"),
    ("past_fetch_done", "Done! Fetched %1$d/%2$d months."),
    ("past_fetch_done_with_comments", "Done! Fetched %1$d/%2$d months (comments on %3$d days)."),
    ("past_fetch_failed", "Fetch failed. Check your network connection and credentials."),
]

FI_STRINGS = [
    ("past_fetch_card_title", "Hae menneet merkinnät"),
    ("past_fetch_card_desc", "Hakee menneet työvuorot ja Numeronin kommentit paikalliseen välimuistiin valitusta päivästä nykyhetkeen (kertaluontoinen haku, ei lisää Google-kalenteriin)."),
    ("past_fetch_from_btn", "Alkaen: %1$s"),
    ("past_fetch_run_btn", "Hae nyt"),
    ("past_fetch_save_first", "Tallenna ensin tunnukset ennen menneiden merkintöjen hakua."),
    ("past_fetch_progress_months", "Haetaan kuukausia (%1$d/%2$d)…"),
    ("past_fetch_progress_comments", "Haetaan Numeronin kommentteja…"),
    ("past_fetch_done", "Valmis! Haettu %1$d/%2$d kk."),
    ("past_fetch_done_with_comments", "Valmis! Haettu %1$d/%2$d kk (kommentit %3$d pv)."),
    ("past_fetch_failed", "Haku epäonnistui. Tarkista verkkoyhteys ja tunnukset."),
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


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "val pastFetchCard =" in text and "pastUntilCard" not in text and "getSelectedPastUntilIso" not in text:
        print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
        return False

    if "import android.app.DatePickerDialog" not in text:
        text = text.replace(
            "import android.app.Activity\n",
            "import android.app.Activity\nimport android.app.DatePickerDialog\n",
            1,
        )

    # Poista aiempi pastUntilCard-lohko, jos edellinen patch oli ajettu
    old_block_pat = re.compile(
        r'        val pastUntilCard = ui\.createSectionCard\(secConn, DemoModeHelper\.str\(context, R\.string\.sync_past_until_label\)\).*?        editPass\.doAfterTextChanged \{ updatePastUntilVisibility\(\) \}\n\n',
        re.DOTALL,
    )
    if old_block_pat.search(text):
        text = old_block_pat.sub("", text, count=1)

    # Poista mahdollinen vanha secConn.addView(pastUntilCard)
    text = text.replace("        secConn.addView(pastUntilCard)\n", "")

    # Poista vanha getSelectedPastUntilIso-kenttä
    text = text.replace("    val getSelectedPastUntilIso: () -> String,\n", "")
    text = text.replace("            getSelectedPastUntilIso = { selectedPastUntilIso },\n", "")

    # Lisää uusi kertakäyttöinen pastFetchCard ennen btnTestCredentials-nappia
    if "val pastFetchCard =" not in text:
        anchor = "        authCard.addView(btnTestCredentials)"
        if anchor not in text:
            print("  [VIRHE] btnTestCredentials-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
            return False
        text = text.replace(anchor, PAST_FETCH_CARD_UI + anchor, 1)

    if "secConn.addView(pastFetchCard)" not in text:
        add_anchor = "        secConn.addView(authCard)\n"
        if add_anchor not in text:
            print("  [VIRHE] secConn.addView(authCard)-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
            return False
        text = text.replace(add_anchor, add_anchor + "        secConn.addView(pastFetchCard)\n", 1)

    if "val cancelPastFetchJob: () -> Unit" not in text:
        res_anchor = "    val cancelTestCredentialsJob: () -> Unit\n)"
        if res_anchor not in text:
            print("  [VIRHE] SettingsConnectionTabResult-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
            return False
        text = text.replace(
            res_anchor,
            "    val cancelPastFetchJob: () -> Unit,\n    val cancelTestCredentialsJob: () -> Unit\n)",
            1,
        )

    if "cancelPastFetchJob = { pastFetchJob?.cancel() }" not in text:
        ret_anchor = "            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }\n        )"
        if ret_anchor not in text:
            print("  [VIRHE] return SettingsConnectionTabResult-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
            return False
        text = text.replace(
            ret_anchor,
            "            cancelPastFetchJob = { pastFetchJob?.cancel() },\n            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }\n        )",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsConnectionTabBuilder.kt")
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Poista vanha pastSyncUntilIso-luku (jos edellinen patch oli ajettu)
    text = re.sub(
        r'\n            val pastSyncUntilIso = [^\n]+',
        "",
        text,
    )

    # 2. Korvaa vanha putString("past_sync_until_date", ...) -> .remove("past_sync_until_date")
    text = re.sub(
        r'\.putString\("past_sync_until_date",[^\n]+\)',
        '.remove("past_sync_until_date")',
        text,
    )

    # Jos .remove("past_sync_until_date") ei vielä ole tallennuksessa, lisää se calendar_user_tag-rivin jälkeen
    if '.remove("past_sync_until_date")' not in text:
        anchor_save = '                    .putString("calendar_user_tag", userTag)'
        if anchor_save not in text:
            print("  [VIRHE] calendar_user_tag-ankkuria ei löytynyt: SettingsDialogHelper.kt")
            return False
        text = text.replace(
            anchor_save,
            anchor_save + '\n                    .remove("past_sync_until_date")',
            1,
        )

    # 3. Peruuta pastFetchJob dialogin sulkeutuessa
    if "connTab.cancelPastFetchJob()" not in text:
        anchor_cancel = "            connTab.cancelTestCredentialsJob()"
        if anchor_cancel not in text:
            print("  [VIRHE] cancelTestCredentialsJob-ankkuria ei löytynyt: SettingsDialogHelper.kt")
            return False
        text = text.replace(
            anchor_cancel,
            anchor_cancel + "\n            connTab.cancelPastFetchJob()",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if '"past_sync_until_date"' not in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    text = re.sub(r'[ \t]*"past_sync_until_date",?\n', "", text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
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
        ("ShiftSyncCoordinator.kt", patch_sync_coordinator),
        ("SettingsConnectionTabBuilder.kt", patch_connection_tab),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("SettingsBackupManager.kt", patch_backup_manager),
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
