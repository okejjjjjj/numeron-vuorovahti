#!/usr/bin/env python3
# Numeron Vuorovahti - Muiden jättämät toiveet jaksoyhteenvedossa + Suomen lipun korjaus mitaleihin (patch.py)
#
# Toteuttaa pyydetyn näkymän 3 viikon jaksoyhteenvetoon (`showPeriodSummaryDialog`):
# 1. NumeronParser.kt:
#    - Lisää mallit `PeriodOtherRequestDay` (päivä + toiveiden kokonaismäärä) ja
#      `PeriodOtherRequestsSummary` (yksikön otsikko + päivät).
#    - Lisää `fetchPeriodOtherRequests(...)`, joka hakee jakson 3 viikon `/Calendar/List`-sivut
#      rinnakkain yhdellä `BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial`-kutsulla
#      ja summaa muiden jättämien toiveiden määrät päiväkohtaisesti (erittelemättä toivetyyppejä).
# 2. NumeronApiClient.kt:
#    - Lisää 5 minuutin muistivälimuistin (`getCachedPeriodOtherRequests` & `fetchPeriodOtherRequests`)
#      sekä demotilan esimerkkidatan julkaisemattomille tuleville jaksoille, jotta päivästä
#      takaisin jaksoyhteenvetoon palaaminen on välitöntä ilman uutta verkkopyyntöä.
# 3. NativeShiftsDialogs.kt:
#    - Näyttää julkaisemattomassa tulevassa/kuluvaan hetkeen ulottuvassa jaksossa (`stats.shiftCount == 0`)
#      kortin **MUIDEN TOIVEET JAKSOLLA**:
#      * Listaa vain ne päivät, joilla on muiden toiveita (ei yksittäisiä toivetyyppejä).
#      * Jokainen päivärivi on linkitetty suoraan kyseiseen päivään (`openTargetFromRequest`),
#        ja sulkemalla palaa takaisin jaksoyhteenvetoon.
#      * Korostaa selvästi päivät, joilla on huomattavan paljon toiveita (suhteellinen palkki +
#        värikorostus ja "Paljon"-tunniste; 3–4 toivetta varoitussävyllä, 5+ tai selvästi yli
#        jakson keskiarvon korostettuna punasävyllä).
# 4. HolidayMedalHelper.kt:
#    - Korjaa Itsenäisyyspäivä-mitalin Suomen lipun (`drawNordicCross`): käyttää valkoista
#      pohjaa (`Color.WHITE`, ei tummaa `cardColor`-taustaa), syvää Suomen lipun sinistä,
#      virallisia 18:11 / 5:3:10 / 4:3:4 -mittasuhteita, pyöristettyä rajausta sekä
#      hienoa reunaviivaa, jotta lippu erottuu terävästi kulta-, hopea- ja pronssimitaleissa.
# 5. values/strings.xml & values-fi/strings.xml:
#    - Lisää kaikki uudet merkkijonot suomeksi ja englanniksi (Android XML -suojattu).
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


EN_STRINGS = [
    ("period_other_req_header", "COLLEAGUE REQUESTS IN PERIOD"),
    ("period_other_req_days_pill", "%1$d d"),
    ("period_other_req_loading", "Checking colleague requests…"),
    ("period_other_req_empty", "No colleague requests logged for this period yet."),
    ("period_other_req_count_one", "1 request"),
    ("period_other_req_count_many", "%1$d requests"),
    ("period_other_req_busy_tag", "Busy"),
    ("period_other_req_tap_hint", "Tap a day to view details or submit a request."),
]

FI_STRINGS = [
    ("period_other_req_header", "MUIDEN TOIVEET JAKSOLLA"),
    ("period_other_req_days_pill", "%1$d pv"),
    ("period_other_req_loading", "Haetaan muiden toiveita…"),
    ("period_other_req_empty", "Ei vielä muiden jättämiä toiveita tälle jaksolle."),
    ("period_other_req_count_one", "1 toive"),
    ("period_other_req_count_many", "%1$d toivetta"),
    ("period_other_req_busy_tag", "Paljon"),
    ("period_other_req_tap_hint", "Napauta päivää avataksesi päivän tiedot."),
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


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "data class PeriodOtherRequestsSummary(" in text and "suspend fun fetchPeriodOtherRequests(" in text:
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False

    a_model = """data class MonthDisplayData(
    val year: Int,
    val month: Int,
    val days: Map<LocalDate, CalendarDisplayDay>
)"""
    new_models = a_model + """

data class PeriodOtherRequestDay(
    val date: LocalDate,
    val totalCount: Int
)

data class PeriodOtherRequestsSummary(
    val departmentTitle: String,
    val days: List<PeriodOtherRequestDay>
)"""
    if "data class PeriodOtherRequestsSummary(" not in text:
        if a_model not in text:
            print("  [VIRHE] MonthDisplayData-ankkuri puuttuu: NumeronParser.kt")
            return False
        text = text.replace(a_model, new_models, 1)

    a_fetch = """    suspend fun fetchDayListRange(context: Context, baseUrl: String, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val listHtml = BackgroundAuthHelper.fetchAuthenticatedPages(
            context,
            listOf(buildListUrl(baseUrl, weekMonday))
        )?.firstOrNull() ?: return emptyList()
        return parseDayListRangeHtml(listHtml)
            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }
            .sortedBy { it.date }
    }"""
    period_fetch_fn = a_fetch + """

    suspend fun fetchPeriodOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? {
        if (baseUrl.isBlank()) return null
        val mondays = ArrayList<LocalDate>(4)
        var mon = periodStart.with(DayOfWeek.MONDAY)
        while (!mon.isAfter(periodEnd)) {
            mondays.add(mon)
            mon = mon.plusWeeks(1)
        }
        val urls = mondays.map { buildListUrl(baseUrl, it) }
        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
            ?: return null

        val countsByDate = LinkedHashMap<LocalDate, Int>()
        var deptTitle = ""
        for (html in pages) {
            if (html.isNullOrBlank()) continue
            val entries = parseDayListRangeHtml(html)
            for (entry in entries) {
                if (entry.date.isBefore(periodStart) || entry.date.isAfter(periodEnd)) continue
                if (deptTitle.isEmpty() && entry.otherDepartmentTitle.isNotBlank()) {
                    deptTitle = entry.otherDepartmentTitle
                }
                val sum = entry.otherRequests.sumOf { it.count }
                if (sum > 0) {
                    countsByDate[entry.date] = maxOf(countsByDate[entry.date] ?: 0, sum)
                }
            }
        }
        val sortedDays = countsByDate.entries
            .sortedBy { it.key }
            .map { PeriodOtherRequestDay(date = it.key, totalCount = it.value) }
        return PeriodOtherRequestsSummary(
            departmentTitle = deptTitle,
            days = sortedDays
        )
    }"""
    if "suspend fun fetchPeriodOtherRequests(" not in text:
        if a_fetch not in text:
            print("  [VIRHE] fetchDayListRange-ankkuri puuttuu: NumeronParser.kt")
            return False
        text = text.replace(a_fetch, period_fetch_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
        return True
    return False


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun getCachedPeriodOtherRequests(" in text and "suspend fun fetchPeriodOtherRequests(" in text:
        print("  [OK - jo sovellettu] NumeronApiClient.kt")
        return False

    a_ttl = "    private const val STAMP_PREFETCH_COOLDOWN_MS = 10L * 60_000L\n"
    if "PERIOD_OTHER_REQ_TTL_MS" not in text:
        if a_ttl not in text:
            print("  [VIRHE] STAMP_PREFETCH_COOLDOWN_MS-ankkuri puuttuu: NumeronApiClient.kt")
            return False
        text = text.replace(
            a_ttl,
            a_ttl + "    private const val PERIOD_OTHER_REQ_TTL_MS = 5L * 60_000L\n",
            1,
        )

    a_cache = "    private val cachedReasonCodesByKey = LinkedHashMap<String, Pair<List<StampReasonCode>, Long>>()\n"
    if "periodOtherReqCache" not in text:
        if a_cache not in text:
            print("  [VIRHE] cachedReasonCodesByKey-ankkuri puuttuu: NumeronApiClient.kt")
            return False
        text = text.replace(
            a_cache,
            a_cache
            + "    private val periodOtherReqLock = Any()\n"
            + "    private val periodOtherReqCache = LinkedHashMap<String, Pair<PeriodOtherRequestsSummary, Long>>()\n",
            1,
        )

    a_end = "        }\n}\n"
    anchor_fetch_month = "    suspend fun fetchMonthCalendarHtml(context: Context, year: Int, month: Int): String? ="
    if anchor_fetch_month not in text:
        print("  [VIRHE] fetchMonthCalendarHtml-ankkuri puuttuu: NumeronApiClient.kt")
        return False

    api_methods = """    private fun periodOtherReqKey(context: Context, periodStart: LocalDate, periodEnd: LocalDate): String =
        "$periodStart|$periodEnd|${SessionCookieStore.sessionEpoch}|${DemoModeHelper.isDemoEnabled(context)}"

    private fun buildDemoPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary {
        val seed = (periodStart.toEpochDay() * 13L).toInt()
        val offsetsAndCounts = listOf(
            2L to 2,
            4L to 6,
            5L to 4,
            9L to 1,
            11L to 3,
            12L to 7,
            16L to 2,
            18L to 5
        )
        val days = ArrayList<PeriodOtherRequestDay>()
        for ((idx, pair) in offsetsAndCounts.withIndex()) {
            val d = periodStart.plusDays((pair.first + ((seed + idx) and 1)).coerceAtMost(20L))
            if (!d.isAfter(periodEnd) && days.none { it.date == d }) {
                days.add(PeriodOtherRequestDay(date = d, totalCount = pair.second))
            }
        }
        return PeriodOtherRequestsSummary(
            departmentTitle = DemoModeHelper.resolveHomeUnitName(context),
            days = days.sortedBy { it.date }
        )
    }

    fun getCachedPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return buildDemoPeriodOtherRequests(context, periodStart, periodEnd)
        }
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        val nowMs = System.currentTimeMillis()
        synchronized(periodOtherReqLock) {
            val entry = periodOtherReqCache[key] ?: return null
            if (nowMs - entry.second <= PERIOD_OTHER_REQ_TTL_MS) {
                return entry.first
            }
            periodOtherReqCache.remove(key)
            return null
        }
    }

    suspend fun fetchPeriodOtherRequests(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return@withContext buildDemoPeriodOtherRequests(context, periodStart, periodEnd)
        }
        getCachedPeriodOtherRequests(context, periodStart, periodEnd)?.let { return@withContext it }
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) {
            return@withContext null
        }
        val fetched = NumeronParser.fetchPeriodOtherRequests(context, baseUrl, periodStart, periodEnd)
            ?: return@withContext null
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        synchronized(periodOtherReqLock) {
            periodOtherReqCache[key] = fetched to System.currentTimeMillis()
            while (periodOtherReqCache.size > 12) {
                val oldest = periodOtherReqCache.keys.firstOrNull() ?: break
                periodOtherReqCache.remove(oldest)
            }
        }
        fetched
    }

"""
    text = text.replace(anchor_fetch_month, api_methods + anchor_fetch_month, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt")
        return True
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.string.period_other_req_header" in text and "NumeronApiClient.fetchPeriodOtherRequests(" in text:
        print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
        return False

    # 1. Tarvittavat importit
    extra_imps = [
        ("import android.content.res.ColorStateList", "import android.content.Context\n"),
        ("import android.text.TextUtils", "import android.content.Context\n"),
        ("import android.widget.ProgressBar", "import android.content.Context\n"),
        ("import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE", "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE\n"),
        ("import kotlinx.coroutines.Job", "import android.content.Context\n"),
        ("import kotlinx.coroutines.launch", "import android.content.Context\n"),
    ]
    for imp, anchor_imp in extra_imps:
        if imp not in text:
            if anchor_imp not in text:
                print(f"  [VIRHE] import-ankkuri puuttuu: {anchor_imp.strip()}")
                return False
            text = text.replace(anchor_imp, anchor_imp + imp + "\n", 1)

    # 2. Dismiss-kuuntelija peruuttaa mahdollisen käynnissä olevan muiden toiveiden haun
    old_dismiss = """    var navigatingToChild = false
    var returnedToParent = false
    fun returnOnce() {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }
    dialog.setOnDismissListener {
        if (!navigatingToChild) {
            returnOnce()
        }
    }"""

    new_dismiss = """    var navigatingToChild = false
    var returnedToParent = false
    var otherReqFetchJob: Job? = null
    fun returnOnce() {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }
    dialog.setOnDismissListener {
        otherReqFetchJob?.cancel()
        otherReqFetchJob = null
        if (!navigatingToChild) {
            returnOnce()
        }
    }"""
    if old_dismiss not in text:
        print("  [VIRHE] dialog.setOnDismissListener-ankkuri puuttuu: NativeShiftsDialogs.kt")
        return False
    text = text.replace(old_dismiss, new_dismiss, 1)

    # 3. Lisää MUIDEN TOIVEET JAKSOLLA -kortti heti periodReqBox:in jälkeen (ennen shareRow:ta)
    a_share_row = """    val shareRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }"""
    if a_share_row not in text:
        print("  [VIRHE] shareRow-ankkuri puuttuu: NativeShiftsDialogs.kt")
        return False

    other_req_ui = """    val canLoadOtherRequests = stats.shiftCount == 0 &&
        !periodEnd.isBefore(LocalDate.now()) &&
        (DemoModeHelper.isDemoEnabled(context) ||
            (UrlNormalizer.getSavedBaseUrl(context).isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)))

    if (canLoadOtherRequests) {
        val otherReqHost = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val trackBgHex = UiStyleHelper.hairlineHex(context)
        val showHolidaysPref = context.numeronPrefs().getBoolean("show_finnish_holidays", true)

        fun bindOtherRequestsCard(summary: PeriodOtherRequestsSummary?) {
            otherReqHost.removeAllViews()
            if (summary == null) {
                otherReqHost.visibility = View.GONE
                return
            }
            otherReqHost.visibility = View.VISIBLE

            val headerRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(if (summary.days.isEmpty()) 4 else 8))
            }
            headerRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_header)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.06f
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            if (summary.days.isNotEmpty()) {
                val (iBg, iBd, iFg) = UiStyleHelper.requestColors(context)
                headerRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.period_other_req_days_pill, summary.days.size)
                        setTextColor(UiStyleHelper.parseColorCached(iFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, iBg, 99f, iBd)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            otherReqHost.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (summary.days.isEmpty()) {
                otherReqHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.period_other_req_empty)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    }
                )
                return
            }

            val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
            val reqColors = UiStyleHelper.requestColors(context)
            val warnColors = UiStyleHelper.warningColors(context)
            val negColors = UiStyleHelper.negativeColors(context)
            val maxCount = summary.days.maxOf { it.totalCount }.coerceAtLeast(1)
            val avgCount = summary.days.map { it.totalCount }.average()

            for (dayItem in summary.days) {
                val isBusy = dayItem.totalCount >= 5 ||
                    (summary.days.size >= 3 && dayItem.totalCount >= 4 && dayItem.totalCount >= avgCount * 1.55)
                val isElevated = !isBusy && dayItem.totalCount >= 3
                val (rowBg, rowBd, rowFg) = when {
                    isBusy -> negColors
                    isElevated -> warnColors
                    else -> reqColors
                }
                val rowFgColor = UiStyleHelper.parseColorCached(rowFg)

                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, rowBg, 10f, strokeHex = rowBd)
                    setPadding(dp(10), dp(7), dp(8), dp(7))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        navigatingToChild = true
                        dialog.dismiss()
                        openTargetFromRequest(dayItem.date) {
                            showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)
                        }
                    }
                }

                val dow = weekdaysShort[dayItem.date.dayOfWeek.value - 1]
                val holName = if (showHolidaysPref) FinnishHolidays.getHolidayName(context, dayItem.date) else null
                val dateLabel = if (!holName.isNullOrBlank()) {
                    "$dow ${dayItem.date.format(FMT_SHORT_DATE)} • $holName"
                } else {
                    "$dow ${dayItem.date.format(FMT_SHORT_DATE)}"
                }
                row.addView(
                    TextView(context).apply {
                        text = dateLabel
                        setTextColor(rowFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                )

                // Suhteellinen ruuhkapalkki (kun maksimi >= 2)
                if (maxCount >= 2) {
                    val ratio = (dayItem.totalCount.toFloat() / maxCount.toFloat()).coerceIn(0.18f, 1f)
                    val rest = (1f - ratio).coerceAtLeast(0f)
                    val meter = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        background = UiStyleHelper.roundedBg(context, trackBgHex, UiStyleHelper.transparentHex(), 99f, 0)
                    }
                    meter.addView(
                        View(context).apply {
                            background = UiStyleHelper.roundedBg(context, rowFg, UiStyleHelper.transparentHex(), 99f, 0)
                        },
                        LayoutParams(0, LayoutParams.MATCH_PARENT, ratio)
                    )
                    if (rest > 0f) {
                        meter.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, rest))
                    }
                    row.addView(
                        meter,
                        LayoutParams(dp(34), dp(4)).apply {
                            marginEnd = dp(8)
                        }
                    )
                }

                val countLabel = if (dayItem.totalCount == 1) {
                    DemoModeHelper.str(context, R.string.period_other_req_count_one)
                } else {
                    DemoModeHelper.str(context, R.string.period_other_req_count_many, dayItem.totalCount)
                }
                val rightLabel = if (isBusy) {
                    "$countLabel • ${DemoModeHelper.str(context, R.string.period_other_req_busy_tag)}"
                } else {
                    countLabel
                }
                row.addView(
                    TextView(context).apply {
                        text = rightLabel
                        setTextColor(rowFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, rowFg))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(16), dp(16)).apply {
                        marginStart = dp(4)
                    }
                )

                otherReqHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                )
            }

            otherReqHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_tap_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, dp(2), 0, 0)
                }
            )
        }

        val cachedOther = NumeronApiClient.getCachedPeriodOtherRequests(context, periodStart, periodEnd)
        if (cachedOther != null) {
            bindOtherRequestsCard(cachedOther)
        } else {
            // Kompakti latausrivi kunnes 3 viikon tiedot on haettu taustalla
            val loadRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            loadRow.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                },
                LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
            )
            loadRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.period_other_req_loading)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
            )
            otherReqHost.addView(loadRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            otherReqFetchJob = scope.launch {
                val fetched = NumeronApiClient.fetchPeriodOtherRequests(context, periodStart, periodEnd)
                if (dialog.isShowing) {
                    bindOtherRequestsCard(fetched)
                }
            }
        }

        root.addView(
            otherReqHost,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
    }

"""
    text = text.replace(a_share_row, other_req_ui + a_share_row, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt")
        return True
    return False



def patch_holiday_medal_flag(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val flagBlue = ColorUtils.blendARGB(ribbonColor, Color.BLACK" in text:
        print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
        return False

    old_fn = """        private fun drawNordicCross(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            val halfW = size * 0.92f
            val halfH = size * 0.64f
            val arm = size * 0.28f
            val crossX = cx - size * 0.20f
            tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            c.drawRoundRect(tmpRect, size * 0.12f, size * 0.12f, fillPaint)
            fillPaint.color = ribbonColor
            c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
            c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
        }"""

    new_fn = """        private fun drawNordicCross(c: Canvas, cx: Float, cy: Float, size: Float) {
            // Suomen lipun viralliset mittasuhteet: leveys:korkeus = 18:11, risti 3/11, salkopuoli 5/18
            val halfW = size * 0.94f
            val halfH = halfW * (11f / 18f)
            val arm = (halfH * 2f) * (3f / 11f)
            val crossX = (cx - halfW) + (halfW * 2f) * (6.5f / 18f)
            val cornerR = size * 0.12f

            tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            val save = c.save()
            tmpPath.reset()
            tmpPath.addRoundRect(tmpRect, cornerR, cornerR, Path.Direction.CW)
            c.clipPath(tmpPath)

            // Puhdas valkoinen lippupohja (toimii myös tummassa ja AMOLED-teemassa)
            fillPaint.color = Color.WHITE
            c.drawRect(tmpRect, fillPaint)

            // Siniristi (hieman syvennetty teeman sininen valkoista vasten)
            val flagBlue = ColorUtils.blendARGB(ribbonColor, Color.BLACK, 0.20f)
            fillPaint.color = flagBlue
            c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
            c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
            c.restoreToCount(save)

            // Ohut reunaviiva erottaa valkoisen lipun terävästi myös hopea- ja kultamitalista
            strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 175)
            strokePaint.strokeWidth = (size * 0.08f).coerceAtLeast(1f)
            c.drawRoundRect(tmpRect, cornerR, cornerR, strokePaint)
        }"""

    if old_fn not in text:
        print("  [VIRHE] drawNordicCross-ankkuri puuttuu: HolidayMedalHelper.kt")
        return False
    text = text.replace(old_fn, new_fn, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        return True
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
        ("NumeronParser.kt", patch_numeron_parser),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("HolidayMedalHelper.kt", patch_holiday_medal_flag),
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
