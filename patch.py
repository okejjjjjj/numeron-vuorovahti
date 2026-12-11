#!/usr/bin/env python3
# Numeron Vuorovahti - Viikkonäkymän kuluvan päivän korostus, vuosikoosteen tietojen haku & 24 kk säilytys (patch.py)
#
# 1. NativeShiftsWeekListSheet.kt:
#    - Korostaa kuluvan päivän (`isToday`) selkeästi `todayCellHex`-taustalla, `accentHex`-reunuksella
#      ja päivämäärän viereisellä "Tänään"-pillerillä (`R.string.ui_0f2d125f`).
#    - Korostaa valitun muun päivän (`isSelectedDay`) selkeämmin `todayCellHex`-taustalla ja vahvalla
#      kulmakorostuksella, ja vierittää automaattisesti kuluvaan päivään kun viikkoa selataan.
# 2. ShiftSyncCoordinator.kt & YearlyReportHelper.kt:
#    - Lisää `ShiftSyncCoordinator.fetchYearMonths(...)`, joka hakee valitun vuoden puuttuvat kuukaudet
#      rinnakkaisesti (4 säiettä) paikalliseen välimuistiin koskematta Google-kalenteriin.
#    - Sallii vuosikoosteessa selaamisen edellisiin vuosiin (5 vuoden ikkuna) myös ilman aiempaa välimuistia.
#    - Näyttää vuosikoosteessa "Hae vuoden YYYY tiedot" / "Hae puuttuvat kuukaudet (X kk)" -napin,
#      jolla puuttuvat kuukaudet voi hakea suoraan koosteesta edistymisnäytöllä.
# 3. 24 kuukauden säilytysaika sovelluksen laajuisesti:
#    - ShiftReminderReceiver.kt: kuukausivälimuistien siivousraja 12 kk -> 24 kk.
#    - NativeShiftsSearchSheet.kt: kalenterihaun latausikkuna -12L..5L -> -24L..5L.
#    - PeriodBalanceManager.kt: jäädytettyjen jaksoyhteenvetojen säilytys 450 pv -> 730 pv (24 kk).
#    - ShiftSyncCoordinator.kt: `BALANCE_SNAPSHOT_MAX_AGE_MONTHS` 15L -> 24L.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää vuosikoosteen hakupainikkeen, edistymisen ja virheen tekstit (FI/EN).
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


FETCH_YEAR_MONTHS_KT = r'''    /**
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
'''

EN_STRINGS = [
    ("yearly_fetch_year_btn", "Fetch %1$d data from Numeron"),
    ("yearly_fetch_missing_btn", "Fetch missing months (%1$d mo)"),
    ("yearly_fetch_progress", "Fetching %1$d (%2$d/%3$d)…"),
    ("yearly_fetch_failed", "Could not fetch data from Numeron."),
]

FI_STRINGS = [
    ("yearly_fetch_year_btn", "Hae vuoden %1$d tiedot Numeronista"),
    ("yearly_fetch_missing_btn", "Hae puuttuvat kuukaudet (%1$d kk)"),
    ("yearly_fetch_progress", "Haetaan %1$d (%2$d/%3$d)…"),
    ("yearly_fetch_failed", "Tietojen haku Numeronista epäonnistui."),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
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
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "val isToday = entry.date == today" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    old_loop = """        val entryShiftsByDate = entries.associate { it.date to it.shifts }
        for (entry in entries) {
            val isSelectedDay = entry.date == focusDate
            val dayCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = if (isSelectedDay) {
                    UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = cardHex,
                        radiusDp = 14f,
                        accentHex = accentHex,
                        strong = true
                    )
                } else {
                    UiStyleHelper.hairlineBg(context, altBg, 14f)
                }
                setPadding(dp(13), dp(11), dp(13), dp(11))
            }
            if (entry.date == focusDate) {
                targetView = dayCard
            }

            val dow = ShiftDomainUtils.getWeekdaysShort(context)[entry.date.dayOfWeek.value - 1]
            val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, entry.date) else null

            val dayHeaderRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dayHeaderRow.addView(
                TextView(context).apply {
                    text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"
                    setTextColor(if (isSelectedDay) accentColor else primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )"""

    new_loop = """        val today = LocalDate.now()
        val todayBgHex = UiStyleHelper.todayCellHex(context)
        val (todayPillBgHex, todayPillBdHex, todayPillFgHex) = UiStyleHelper.infoColors(context)
        val entryShiftsByDate = entries.associate { it.date to it.shifts }
        for (entry in entries) {
            val isToday = entry.date == today
            val isSelectedDay = entry.date == focusDate
            val dayCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = when {
                    isToday -> UiStyleHelper.roundedBg(context, todayBgHex, accentHex, 14f, 1)
                    isSelectedDay -> UiStyleHelper.cardCornerAccentBg(
                        context = context,
                        fillHex = todayBgHex,
                        radiusDp = 14f,
                        accentHex = accentHex,
                        strong = true
                    )
                    else -> UiStyleHelper.hairlineBg(context, altBg, 14f)
                }
                setPadding(dp(13), dp(11), dp(13), dp(11))
            }
            if (isSelectedDay || (focusDate == null && isToday)) {
                targetView = dayCard
            }

            val dow = ShiftDomainUtils.getWeekdaysShort(context)[entry.date.dayOfWeek.value - 1]
            val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, entry.date) else null

            val dayHeaderRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dayHeaderRow.addView(
                TextView(context).apply {
                    text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"
                    setTextColor(if (isToday || isSelectedDay) accentColor else primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (isToday) {
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_0f2d125f)
                        setTextColor(UiStyleHelper.parseColorCached(todayPillFgHex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, todayPillBgHex, 99f, todayPillBdHex)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(8)
                    }
                )
            }"""

    if old_loop not in text:
        print("  [VIRHE] dayCard-silmukka-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False
    text = text.replace(old_loop, new_loop, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_shift_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 15L",
        "private const val BALANCE_SNAPSHOT_MAX_AGE_MONTHS = 24L",
    )

    if "suspend fun fetchYearMonths(" not in text:
        anchor = "    suspend fun fetchPastHistoryMonths("
        if anchor not in text:
            print("  [VIRHE] fetchPastHistoryMonths-ankkuria ei löytynyt: ShiftSyncCoordinator.kt")
            return False
        text = text.replace(anchor, FETCH_YEAR_MONTHS_KT + "\n" + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSyncCoordinator.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "R.string.yearly_fetch_year_btn" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Imports: YearMonth & Job
    if "import java.time.YearMonth" not in text:
        text = text.replace("import java.time.LocalDate\n", "import java.time.LocalDate\nimport java.time.YearMonth\n", 1)
    if "import kotlinx.coroutines.Job" not in text:
        text = text.replace("import kotlinx.coroutines.Dispatchers\n", "import kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.Job\n", 1)

    # 2. Add missingMonths to YearlyReportData
    old_data = """        val units: List<UnitStats>,
        val rows: List<ShiftLogRow>
    )"""
    new_data = """        val units: List<UnitStats>,
        val rows: List<ShiftLogRow>,
        val missingMonths: List<Int> = emptyList()
    )"""
    if old_data not in text:
        print("  [VIRHE] YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_data, new_data, 1)

    # 3. Track missingMonths in computeReport
    old_months_loop = """        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var coveredMonths = 0

        for (month in 1..12) {
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }
            if (md != null && md.days.isNotEmpty()) {
                coveredMonths++
                for ((d, day) in md.days) {
                    if (d.year == year) {
                        allDays[d] = day
                    }
                }
            }
        }"""

    new_months_loop = """        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var coveredMonths = 0
        val nowYm = YearMonth.now()
        val maxFetchableMonth = when {
            year < nowYm.year -> 12
            year == nowYm.year -> nowYm.monthValue
            else -> 0
        }
        val missingMonths = ArrayList<Int>()

        for (month in 1..12) {
            val diskCache = if (isDemo) null else NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null) {
                missingMonths.add(month)
            }
            if (md != null && md.days.isNotEmpty()) {
                coveredMonths++
                for ((d, day) in md.days) {
                    if (d.year == year) {
                        allDays[d] = day
                    }
                }
            }
        }"""

    if old_months_loop not in text:
        print("  [VIRHE] computeReport-kuukausisilmukkaa ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_months_loop, new_months_loop, 1)

    old_ret = """            units = units,
            rows = rows
        )"""
    new_ret = """            units = units,
            rows = rows,
            missingMonths = missingMonths
        )"""
    if old_ret not in text:
        print("  [VIRHE] YearlyReportData return-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_ret, new_ret, 1)

    # 4. Allow stepping back up to 4 previous years in resolveAvailableYears (non-demo)
    old_avail = """        } else {
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->"""
    new_avail = """        } else {
            for (yOff in 1..4) {
                years.add(maxYear - yOff)
            }
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->"""
    if old_avail not in text:
        print("  [VIRHE] resolveAvailableYears-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_avail, new_avail, 1)

    # 5. Add yearFetchJob state & onDismiss cleanup in showDialog
    old_seq = "        var loadSeq = 0\n"
    new_seq = "        var loadSeq = 0\n        var yearFetchJob: Job? = null\n"
    if old_seq not in text:
        print("  [VIRHE] loadSeq-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_seq, new_seq, 1)

    old_refresh_decl = "        var refreshYear: (() -> Unit)? = null\n"
    new_refresh_decl = "        dialog.setOnDismissListener { yearFetchJob?.cancel() }\n        var refreshYear: (() -> Unit)? = null\n"
    if old_refresh_decl not in text:
        print("  [VIRHE] refreshYear-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_refresh_decl, new_refresh_decl, 1)

    # 6. Show inline fetch button right below summaryBox when months are missing
    old_summary_add = "            contentHost.addView(summaryBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })\n"
    fetch_btn_block = old_summary_add + """
            val savedBaseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (!DemoModeHelper.isDemoEnabled(context) && report.missingMonths.isNotEmpty() && savedBaseUrl.isNotBlank()) {
                val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)
                val btnFetchYear = Button(context).apply {
                    text = if (report.coveredMonths == 0) {
                        DemoModeHelper.str(context, R.string.yearly_fetch_year_btn, report.year)
                    } else {
                        DemoModeHelper.str(context, R.string.yearly_fetch_missing_btn, report.missingMonths.size)
                    }
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(infoFgHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, infoBgHex, 12f, strokeHex = infoBdHex)
                    UiStyleHelper.applyTabularNums(this)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val targetYear = report.year
                        val toFetch = report.missingMonths
                        isEnabled = false
                        alpha = 0.78f
                        text = DemoModeHelper.str(context, R.string.yearly_fetch_progress, targetYear, 0, toFetch.size)
                        yearFetchJob?.cancel()
                        yearFetchJob = AppCoroutines.launchIo {
                            val res = ShiftSyncCoordinator.fetchYearMonths(
                                context = appCtx,
                                baseUrl = savedBaseUrl,
                                year = targetYear,
                                months = toFetch,
                                onProgress = { done, total ->
                                    post {
                                        if (dialog.isShowing && selectedYear == targetYear) {
                                            text = DemoModeHelper.str(context, R.string.yearly_fetch_progress, targetYear, done, total)
                                        }
                                    }
                                }
                            )
                            withContext(Dispatchers.Main) {
                                val hostAct = context as? Activity
                                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                                if (!dialog.isShowing || selectedYear != targetYear) return@withContext
                                if (res.fetchedMonths > 0) {
                                    refreshYear?.invoke()
                                } else {
                                    isEnabled = true
                                    alpha = 1f
                                    text = if (report.coveredMonths == 0) {
                                        DemoModeHelper.str(context, R.string.yearly_fetch_year_btn, report.year)
                                    } else {
                                        DemoModeHelper.str(context, R.string.yearly_fetch_missing_btn, report.missingMonths.size)
                                    }
                                    Toast.makeText(
                                        context,
                                        DemoModeHelper.str(context, R.string.yearly_fetch_failed),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
                contentHost.addView(
                    btnFetchYear,
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(10) }
                )
            }
"""
    if old_summary_add not in text:
        print("  [VIRHE] summaryBox-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_summary_add, fetch_btn_block, 1)

    # 7. Cancel yearFetchJob when switching years
    old_render_year = "        fun renderYear() {\n            val targetYear = selectedYear\n"
    new_render_year = "        fun renderYear() {\n            yearFetchJob?.cancel()\n            val targetYear = selectedYear\n"
    if old_render_year not in text:
        print("  [VIRHE] renderYear-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_render_year, new_render_year, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    reps = [
        ("val twelveMonthsAgo = LocalDate.now().minusMonths(12)", "val twentyFourMonthsAgo = LocalDate.now().minusMonths(24)"),
        ("// 2. Poista yli 12 kuukautta vanhat kuukausivälimuistit (vv_month_YYYY_M(M).json) ja vanhat .tmp-tiedostot", "// 2. Poista yli 24 kuukautta vanhat kuukausivälimuistit (vv_month_YYYY_M(M).json) ja vanhat .tmp-tiedostot"),
        ("if (ymDate != null && ymDate.isBefore(twelveMonthsAgo)) {", "if (ymDate != null && ymDate.isBefore(twentyFourMonthsAgo)) {"),
        ("// 3. Kaksitasoisen saldoseurannan huolto (60 pv jäädytys / 450 pv vanheneminen)", "// 3. Kaksitasoisen saldoseurannan huolto (60 pv jäädytys / 730 pv vanheneminen)"),
    ]
    for old, new in reps:
        if old in text:
            text = text.replace(old, new)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "for (mOff in -12L..5L)" in text:
        text = text.replace("for (mOff in -12L..5L)", "for (mOff in -24L..5L)", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    reps = [
        ("private const val FROZEN_SUMMARY_RETENTION_DAYS = 450L", "private const val FROZEN_SUMMARY_RETENTION_DAYS = 730L"),
        ("// 1. Poista yli 15 kk (450 pv) sitten päättyneet jaksot kokonaan", "// 1. Poista yli 24 kk (730 pv) sitten päättyneet jaksot kokonaan"),
    ]
    for old, new in reps:
        if old in text:
            text = text.replace(old, new)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    for fname, fn in [
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("ShiftSyncCoordinator.kt", patch_shift_sync_coordinator),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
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
