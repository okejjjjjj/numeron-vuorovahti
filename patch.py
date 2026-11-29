#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Päättyneen vuoron & yövuoron jälkeinen näkymä (patch_completed_shift_ui.py):
- NativeStampView.kt:
  * Tunnistaa tänään päättyneen työvuoron (myös vuorokausirajan ylittävän yövuoron) leimausparista
    (Sisään -> Ulos) ja laskee toteutuneen keston sekä erotuksen suunniteltuun vuoroon
  * Näyttää yläkortissa vihreän "✓ Vuoro tehty" / "✓ Yövuoro tehty" -tilapillerin toteutuneella
    kellonajalla, kestolla ja yli-/aliminuuttierolla
  * Himmentää jo tehdyn päivävuoron otsikon taustalle ja näyttää lepopäivänä yövuoron jälkeen
    selkeän "Lepopäivä yövuoron jälkeen" -tekstin
  * Näyttää "Seuraava vuoro" -laatikon heti ulosleimauksen jälkeen (ellei Numeron jo näytä
    tämän illan seuraavaa vuoroa yövuoroputkessa)
  * Rauhoittaa "Leimaa Sisään" -painikkeen loppupäiväksi ja pyytää Bottom Sheet -vahvistuksen
    vahinkoleimausten estämiseksi (väistyy automaattisesti pois tieltä 2 h ennen seuraavan
    vuoron alkua, esim. yövuoroputkessa illalla)
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old not in content:
        print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
        return content
    print(f"  [PÄIVITETTY] {label}")
    return content.replace(old, new, 1)


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää CompletedShiftInfo-tietoluokka, cachedWorkShifts & lastRenderedCompletedKey kentät ja liveDurationRunnable
    old_fields = """    private var lastRenderedBalanceKey: String? = null
    private var cachedNextShiftText: String? = null
    private var cachedPeriodBalance: PeriodBalanceResult? = null
    private var loadJob: Job? = null

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val liveDurationRunnable = object : Runnable {
        override fun run() {
            updateWorkingStatusPill()
            tickerHandler.postDelayed(this, 30_000L)
        }
    }"""

    new_fields = """    private data class CompletedShiftInfo(
        val inDt: LocalDateTime,
        val outDt: LocalDateTime,
        val actualMinutes: Long,
        val deltaMinutes: Long?,
        val isNightShift: Boolean,
        val displayedShiftIsUpcomingLater: Boolean
    )

    private var lastRenderedBalanceKey: String? = null
    private var lastRenderedCompletedKey: String? = null
    private var cachedNextShiftText: String? = null
    private var cachedWorkShifts: List<WorkShift>? = null
    private var cachedPeriodBalance: PeriodBalanceResult? = null
    private var loadJob: Job? = null

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val liveDurationRunnable = object : Runnable {
        override fun run() {
            val state = currentState
            if (state != null) {
                if (state.nextDirection.equals("OUT", ignoreCase = true)) {
                    updateWorkingStatusPill()
                } else {
                    renderStateIfChanged(state)
                }
            }
            tickerHandler.postDelayed(this, 30_000L)
        }
    }"""

    text = replace_once(
        text,
        old_fields,
        new_fields,
        "NativeStampView: CompletedShiftInfo, cachedWorkShifts & liveDurationRunnable"
    )

    # 2. Päivitä renderStateIfChanged seuraamaan myös päättyneen vuoron avainta (esim. 2 h rajan ylitys illalla)
    old_render_if = """        val amoled = UiStyleHelper.isAmoled(context)
        val balKey = buildBalanceRenderKey()
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedAmoled == amoled &&
            lastRenderedBalanceKey == balKey
        ) {
            updateWorkingStatusPill()
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedAmoled = amoled
        lastRenderedBalanceKey = balKey
        renderState(state)"""

    new_render_if = """        val amoled = UiStyleHelper.isAmoled(context)
        val balKey = buildBalanceRenderKey()
        val comp = detectCompletedShiftToday(state)
        val compKey = if (comp != null) {
            "${comp.inDt}|${comp.outDt}|${comp.deltaMinutes}|${comp.displayedShiftIsUpcomingLater}"
        } else {
            "NONE"
        }
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedAmoled == amoled &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey
        ) {
            updateWorkingStatusPill()
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedAmoled = amoled
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        renderState(state)"""

    text = replace_once(
        text,
        old_render_if,
        new_render_if,
        "NativeStampView: renderStateIfChanged huomioi completed-shift-tilan"
    )

    # 3. Päivitä loadState lataamaan cachedWorkShifts taustalla (myös demotilassa) ja nollaamaan välimuistin vaihdoissa
    old_load_reset = """            cachedNextShiftText = null
            cachedPeriodBalance = null
        }

        if (isDemo) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = "Demo"
            btnPunch.setOnClickListener { handlePunchClick() }
            val demoState = buildDemoState()
            currentState = demoState
            selectedReasonCodeId = demoState.defaultReasonCode
            renderStateIfChanged(demoState, forceRender = true)
            return
        }"""

    new_load_reset = """            cachedNextShiftText = null
            cachedWorkShifts = null
            cachedPeriodBalance = null
            lastRenderedCompletedKey = null
        }

        if (isDemo) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = "Demo"
            btnPunch.setOnClickListener { handlePunchClick() }
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            cachedWorkShifts = demoShifts
            cachedNextShiftText = findNextUpcomingShiftText(demoShifts)
            val demoState = buildDemoState()
            currentState = demoState
            selectedReasonCodeId = demoState.defaultReasonCode
            renderStateIfChanged(demoState, forceRender = true)
            return
        }"""

    text = replace_once(
        text,
        old_load_reset,
        new_load_reset,
        "NativeStampView: loadState nollaa cachedWorkShifts ja täyttää demovuorot"
    )

    old_blank_url = """            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.text = if (en) "Welcome" else "Tervetuloa"
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = if (en) "Set organization ID in Settings" else "Aseta organisaatiotunnus asetuksista"
            txtShiftDetails.visibility = View.GONE
            lastRenderedState = null
            btnPunch.isEnabled = true
            btnPunch.text = if (en) "Open Settings" else "Avaa asetukset"
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)"""

    new_blank_url = """            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.alpha = 1f
            txtShiftTimes.setTextColor(Color.WHITE)
            txtShiftTimes.text = if (en) "Welcome" else "Tervetuloa"
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.alpha = 1f
            txtShiftWorkplace.setTextColor(Color.parseColor("#38BDF8"))
            txtShiftWorkplace.text = if (en) "Set organization ID in Settings" else "Aseta organisaatiotunnus asetuksista"
            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
            lastRenderedState = null
            btnPunch.isEnabled = true
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.text = if (en) "Open Settings" else "Avaa asetukset"
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)"""

    text = replace_once(
        text,
        old_blank_url,
        new_blank_url,
        "NativeStampView: palauta tekstivärit ja alpha baseUrl.isBlank()-polussa"
    )

    old_disk_load = """            val diskResult = withContext(Dispatchers.IO) {
                val diskState = if (cached == null) NumeronApiClient.loadCachedStampingState(context) else cached
                val diskMs = if (cached == null) NumeronApiClient.getStampingCacheSavedAtMs(context) else cachedAtMs
                val nextShift = if (cachedNextShiftText == null) findNextUpcomingShiftText() else cachedNextShiftText
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                arrayOf<Any?>(diskState, diskMs, nextShift, bal)
            }
            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult"""

    new_disk_load = """            val diskResult = withContext(Dispatchers.IO) {
                val diskState = if (cached == null) NumeronApiClient.loadCachedStampingState(context) else cached
                val diskMs = if (cached == null) NumeronApiClient.getStampingCacheSavedAtMs(context) else cachedAtMs
                val shifts = if (forceNetwork || cachedWorkShifts == null) {
                    CalendarSyncHelper.loadCachedShifts(context)
                } else {
                    cachedWorkShifts
                }
                val nextShift = findNextUpcomingShiftText(shifts)
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts)
            }
            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult
            @Suppress("UNCHECKED_CAST")
            cachedWorkShifts = diskResult[4] as? List<WorkShift>"""

    text = replace_once(
        text,
        old_disk_load,
        new_disk_load,
        "NativeStampView: lataa cachedWorkShifts ja päivitä seuraava vuoro IO-säikeessä"
    )

    old_fresh_next = """                if (fresh.shiftTimes.isEmpty() && cachedNextShiftText == null) {
                    cachedNextShiftText = withContext(Dispatchers.IO) { findNextUpcomingShiftText() }
                }"""

    new_fresh_next = """                if (cachedWorkShifts == null) {
                    val loadedShifts = withContext(Dispatchers.IO) { CalendarSyncHelper.loadCachedShifts(context) }
                    cachedWorkShifts = loadedShifts
                    cachedNextShiftText = findNextUpcomingShiftText(loadedShifts)
                } else {
                    cachedNextShiftText = findNextUpcomingShiftText(cachedWorkShifts)
                }"""

    text = replace_once(
        text,
        old_fresh_next,
        new_fresh_next,
        "NativeStampView: päivitä seuraavan vuoron teksti myös fresh-haun yhteydessä"
    )

    # 4. Päivitä renderState: päättynyt vuoro / yövuoron jälkeinen tila / rauhoitettu Leimaa Sisään -painike
    old_render_state = """    private fun renderState(state: StampingPageState) {
        val en = DemoModeHelper.isEnglish(context)

        updateWorkingStatusPill()
        updatePeriodBalanceBanner()

        if (state.shiftTimes.isNotEmpty()) {
            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.text = state.shiftTimes
        } else {
            txtShiftTimes.visibility = View.GONE
        }

        if (state.shiftWorkplace.isNotEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = state.shiftWorkplace
        } else if (state.shiftTimes.isEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = if (en) "No scheduled shift today" else "Ei suunniteltua työvuoroa tänään"
        } else {
            txtShiftWorkplace.visibility = View.GONE
        }

        if (state.shiftDetails.isNotEmpty()) {
            txtShiftDetails.visibility = View.VISIBLE
            txtShiftDetails.text = state.shiftDetails
        } else {
            txtShiftDetails.visibility = View.GONE
        }

        if (state.shiftTimes.isEmpty()) {
            val nextInfo = cachedNextShiftText
            if (nextInfo != null) {
                txtNextShift.text = nextInfo
                txtNextShift.visibility = View.VISIBLE
            } else {
                txtNextShift.visibility = View.GONE
            }
        } else {
            txtNextShift.visibility = View.GONE
        }

        updateOptionsToggleText()

        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        btnPunch.text = state.punchButtonText.ifEmpty {
            if (en) {
                if (isOutNext) "Clock Out" else "Clock In"
            } else {
                if (isOutNext) "Leimaa Ulos" else "Leimaa Sisään"
            }
        }
        btnPunch.background = if (isOutNext) {
            UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
        } else {
            UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
        }

        renderStampsTable(state.latestStamps)
        btnShowMore.visibility = if (state.hasMoreStamps) View.VISIBLE else View.GONE
    }"""

    new_render_state = """    private fun renderState(state: StampingPageState) {
        val en = DemoModeHelper.isEnglish(context)
        val completed = detectCompletedShiftToday(state)
        val dimDisplayedShift = completed != null && !completed.displayedShiftIsUpcomingLater

        updateWorkingStatusPill(completed)
        updatePeriodBalanceBanner()

        if (state.shiftTimes.isNotEmpty()) {
            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.text = state.shiftTimes
            txtShiftTimes.setTextColor(Color.parseColor(if (dimDisplayedShift) "#94A3B8" else "#FFFFFF"))
            txtShiftTimes.alpha = if (dimDisplayedShift) 0.78f else 1f
        } else {
            txtShiftTimes.visibility = View.GONE
            txtShiftTimes.alpha = 1f
        }

        if (state.shiftWorkplace.isNotEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = state.shiftWorkplace
            txtShiftWorkplace.setTextColor(Color.parseColor(if (dimDisplayedShift) "#7DD3FC" else "#38BDF8"))
            txtShiftWorkplace.alpha = if (dimDisplayedShift) 0.75f else 1f
        } else if (state.shiftTimes.isEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            if (completed != null && completed.isNightShift) {
                txtShiftWorkplace.text = if (en) "Rest day after night shift" else "Lepopäivä yövuoron jälkeen"
                txtShiftWorkplace.setTextColor(Color.parseColor("#94A3B8"))
                txtShiftWorkplace.alpha = 0.95f
            } else {
                txtShiftWorkplace.text = if (en) "No scheduled shift today" else "Ei suunniteltua työvuoroa tänään"
                txtShiftWorkplace.setTextColor(Color.parseColor("#38BDF8"))
                txtShiftWorkplace.alpha = 1f
            }
        } else {
            txtShiftWorkplace.visibility = View.GONE
            txtShiftWorkplace.alpha = 1f
        }

        if (state.shiftDetails.isNotEmpty()) {
            txtShiftDetails.visibility = View.VISIBLE
            txtShiftDetails.text = state.shiftDetails
            txtShiftDetails.alpha = if (dimDisplayedShift) 0.72f else 1f
        } else {
            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
        }

        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift
        if (showNextShift) {
            val nextInfo = findNextUpcomingShiftText(cachedWorkShifts) ?: cachedNextShiftText
            if (nextInfo != null) {
                txtNextShift.text = nextInfo
                txtNextShift.visibility = View.VISIBLE
            } else {
                txtNextShift.visibility = View.GONE
            }
        } else {
            txtNextShift.visibility = View.GONE
        }

        updateOptionsToggleText()

        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        btnPunch.text = state.punchButtonText.ifEmpty {
            if (en) {
                if (isOutNext) "Clock Out" else "Clock In"
            } else {
                if (isOutNext) "Leimaa Ulos" else "Leimaa Sisään"
            }
        }
        if (isOutNext) {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
        } else if (completed != null) {
            btnPunch.setTextColor(Color.parseColor("#CBD5E1"))
            btnPunch.background = UiStyleHelper.rippleHairlineBg(
                context,
                UiStyleHelper.headerCellHex(context),
                12f,
                "#3322C55E",
                "#4422C55E"
            )
        } else {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
        }

        renderStampsTable(state.latestStamps)
        btnShowMore.visibility = if (state.hasMoreStamps) View.VISIBLE else View.GONE
    }"""

    text = replace_once(
        text,
        old_render_state,
        new_render_state,
        "NativeStampView: renderState vuoro-tehty-tila, yövuoron lepopäivä & rauhoitettu painike"
    )

    # 5. Lisää detectCompletedShiftToday() ja päivitä updateWorkingStatusPill() & findNextUpcomingShiftText()
    old_working_pill_and_next = """    private fun updateWorkingStatusPill() {
        val state = currentState
        if (state == null || !state.nextDirection.equals("OUT", ignoreCase = true)) {
            txtWorkingPill.visibility = View.GONE
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val en = DemoModeHelper.isEnglish(context)
        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        updateShiftProgressBar(state, inDt)

        if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
            val mins = Duration.between(inDt, now).toMinutes().coerceAtLeast(0L)
            if (mins <= 20L * 60L) {
                val h = mins / 60L
                val m = mins % 60L
                val timeStr = inDt.format(DateTimeFormatter.ofPattern("HH:mm"))
                val durStr = if (en) {
                    if (h > 0L) "${h}h ${m}m" else "${m}m"
                } else {
                    if (h > 0L) "$h h $m min" else "$m min"
                }
                txtWorkingPill.text = if (en) {
                    "● Clocked in • $timeStr • $durStr"
                } else {
                    "● Töissä • sisään klo $timeStr • $durStr"
                }
                txtWorkingPill.visibility = View.VISIBLE
                return
            }
        }

        txtWorkingPill.text = if (en) "● Clocked in" else "● Töissä (leimattu sisään)"
        txtWorkingPill.visibility = View.VISIBLE
    }

    private fun findNextUpcomingShiftText(): String? {
        val en = DemoModeHelper.isEnglish(context)
        val shifts = if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        } ?: return null

        val now = LocalDateTime.now()
        val next = shifts
            .filter { !it.isAllDayLeave && it.start.isAfter(now) }
            .minByOrNull { it.start }
            ?: return null

        val fiDow = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        val enDow = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val dow = (if (en) enDow else fiDow)[next.start.dayOfWeek.value - 1]
        val datePart = next.start.format(DateTimeFormatter.ofPattern("d.M."))
        val timePart = "${next.start.format(DateTimeFormatter.ofPattern("HH:mm"))}–${next.end.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        val locPart = next.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        return if (en) {
            "Next shift: $dow $datePart $timePart$locPart"
        } else {
            "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
        }
    }"""

    new_working_pill_and_next = """    private fun detectCompletedShiftToday(state: StampingPageState): CompletedShiftInfo? {
        if (!state.nextDirection.equals("IN", ignoreCase = true)) return null
        if (state.latestStamps.size < 2) return null

        val latest = state.latestStamps[0]
        val prev = state.latestStamps[1]
        if (latest.isIn || !prev.isIn) return null

        val outDt = parseStampRowDateTime(latest) ?: return null
        val inDt = parseStampRowDateTime(prev) ?: return null
        val now = LocalDateTime.now()

        if (outDt.toLocalDate() != now.toLocalDate() || outDt.isAfter(now.plusMinutes(5))) {
            return null
        }
        val actualMins = Duration.between(inDt, outDt).toMinutes()
        if (actualMins !in 15L..(20L * 60L)) return null

        val displayedBounds = if (state.shiftTimes.isNotBlank()) parseShiftBounds(state.shiftTimes, null) else null
        val displayedIsUpcomingLater = displayedBounds != null && displayedBounds.first.isAfter(outDt.plusHours(1))

        val shifts = cachedWorkShifts.orEmpty()
        val upcomingCandidates = mutableListOf<LocalDateTime>()
        for (s in shifts) {
            if (!s.isAllDayLeave && s.start.isAfter(outDt.plusMinutes(30)) && s.start.isAfter(now.minusMinutes(30))) {
                upcomingCandidates.add(s.start)
            }
        }
        if (displayedIsUpcomingLater && displayedBounds != null) {
            upcomingCandidates.add(displayedBounds.first)
        }
        val nextStart = upcomingCandidates.minOrNull()
        if (nextStart != null && Duration.between(now, nextStart).toMinutes() <= 120L) {
            return null
        }

        var plannedMins: Long? = null
        val matchedCached = shifts
            .filter { !it.isAllDayLeave }
            .map { it to kotlin.math.abs(Duration.between(it.start, inDt).toMinutes()) }
            .filter { it.second <= 4L * 60L }
            .minByOrNull { it.second }
            ?.first
        if (matchedCached != null) {
            val dur = Duration.between(matchedCached.start, matchedCached.end).toMinutes()
            if (dur > 0L) plannedMins = dur
        } else if (state.shiftTimes.isNotBlank() && !displayedIsUpcomingLater) {
            val fb = parseShiftBounds(state.shiftTimes, inDt)
            if (fb != null && kotlin.math.abs(Duration.between(fb.first, inDt).toMinutes()) <= 4L * 60L) {
                val dur = Duration.between(fb.first, fb.second).toMinutes()
                if (dur > 0L) plannedMins = dur
            }
        }

        val deltaMins = plannedMins?.let { actualMins - it }
        val isNight = inDt.toLocalDate().isBefore(outDt.toLocalDate())
        return CompletedShiftInfo(
            inDt = inDt,
            outDt = outDt,
            actualMinutes = actualMins,
            deltaMinutes = deltaMins,
            isNightShift = isNight,
            displayedShiftIsUpcomingLater = displayedIsUpcomingLater
        )
    }

    private fun formatDurationCompact(mins: Long, en: Boolean): String {
        val h = mins / 60L
        val m = mins % 60L
        return if (en) {
            if (h > 0L && m > 0L) "${h}h ${m}m" else if (h > 0L) "${h}h" else "${m}m"
        } else {
            if (h > 0L && m > 0L) "$h h $m min" else if (h > 0L) "$h h" else "$m min"
        }
    }

    private fun updateWorkingStatusPill(completedOverride: CompletedShiftInfo? = null) {
        val state = currentState
        if (state == null) {
            txtWorkingPill.visibility = View.GONE
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val en = DemoModeHelper.isEnglish(context)
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        if (!state.nextDirection.equals("OUT", ignoreCase = true)) {
            shiftProgressContainer.visibility = View.GONE
            val completed = completedOverride ?: detectCompletedShiftToday(state)
            if (completed != null) {
                val inStr = completed.inDt.format(timeFmt)
                val outStr = completed.outDt.format(timeFmt)
                val durStr = formatDurationCompact(completed.actualMinutes, en)
                val deltaPart = completed.deltaMinutes?.takeIf { it != 0L }?.let { d ->
                    val sign = if (d > 0L) "+" else "−"
                    val dStr = formatDurationCompact(kotlin.math.abs(d), en)
                    ", $sign$dStr"
                }.orEmpty()
                val label = when {
                    completed.isNightShift -> if (en) "✓ Night shift done" else "✓ Yövuoro tehty"
                    else -> if (en) "✓ Shift done" else "✓ Vuoro tehty"
                }
                txtWorkingPill.setTextColor(Color.parseColor("#4ADE80"))
                txtWorkingPill.background = UiStyleHelper.hairlineBg(context, "#102C24", 99f, "#4422C55E")
                txtWorkingPill.text = "$label • $inStr–$outStr ($durStr$deltaPart)"
                txtWorkingPill.visibility = View.VISIBLE
            } else {
                txtWorkingPill.visibility = View.GONE
            }
            return
        }

        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        updateShiftProgressBar(state, inDt)

        txtWorkingPill.setTextColor(Color.parseColor("#4ADE80"))
        txtWorkingPill.background = UiStyleHelper.hairlineBg(context, "#102C24", 99f, "#4422C55E")

        if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
            val mins = Duration.between(inDt, now).toMinutes().coerceAtLeast(0L)
            if (mins <= 20L * 60L) {
                val timeStr = inDt.format(timeFmt)
                val durStr = formatDurationCompact(mins, en)
                txtWorkingPill.text = if (en) {
                    "● Clocked in • $timeStr • $durStr"
                } else {
                    "● Töissä • sisään klo $timeStr • $durStr"
                }
                txtWorkingPill.visibility = View.VISIBLE
                return
            }
        }

        txtWorkingPill.text = if (en) "● Clocked in" else "● Töissä (leimattu sisään)"
        txtWorkingPill.visibility = View.VISIBLE
    }

    private fun findNextUpcomingShiftText(preloadedShifts: List<WorkShift>? = null): String? {
        val en = DemoModeHelper.isEnglish(context)
        val shifts = preloadedShifts ?: if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        } ?: return null

        val now = LocalDateTime.now()
        val next = shifts
            .filter { !it.isAllDayLeave && it.start.isAfter(now) }
            .minByOrNull { it.start }
            ?: return null

        val fiDow = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        val enDow = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val dow = (if (en) enDow else fiDow)[next.start.dayOfWeek.value - 1]
        val datePart = next.start.format(DateTimeFormatter.ofPattern("d.M."))
        val timePart = "${next.start.format(DateTimeFormatter.ofPattern("HH:mm"))}–${next.end.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        val locPart = next.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        return if (en) {
            "Next shift: $dow $datePart $timePart$locPart"
        } else {
            "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
        }
    }"""

    text = replace_once(
        text,
        old_working_pill_and_next,
        new_working_pill_and_next,
        "NativeStampView: detectCompletedShiftToday(), vuoro-tehty-pilleri & findNextUpcomingShiftText()"
    )

    # 6. Vahinkoleimauksen esto Bottom Sheetillä kun vuoro on jo tänään päätetty (sallii silti lisävuorolle leimaamisen)
    old_punch_check = """        val recentTime = recentStampTimeLabel()
        if (recentTime != null && !DemoModeHelper.isDemoEnabled(context)) {"""

    new_punch_check = """        val state = currentState
        val completedToday = if (state != null && !DemoModeHelper.isDemoEnabled(context)) {
            detectCompletedShiftToday(state)
        } else {
            null
        }
        val recentTime = recentStampTimeLabel()
        val needConfirm = !DemoModeHelper.isDemoEnabled(context) && (recentTime != null || completedToday != null)
        if (needConfirm) {"""

    text = replace_once(
        text,
        old_punch_check,
        new_punch_check,
        "NativeStampView: handlePunchClick tarkistaa myös päättyneen vuoron"
    )

    old_confirm_texts = """            root.addView(
                TextView(context).apply {
                    text = if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
                    setTextColor(Color.parseColor("#FBBF24"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            root.addView(
                TextView(context).apply {
                    text = if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                    else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setPadding(0, dp(8), 0, dp(16))
                    UiStyleHelper.applyTabularNums(this)
                }
            )"""

    new_confirm_texts = """            val headerTxt = if (recentTime != null) {
                if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
            } else {
                if (en) "SHIFT ALREADY COMPLETED" else "VUORO JO PÄÄTTYNYT"
            }
            val outTimeStr = completedToday?.outDt?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty()
            val bodyTxt = if (recentTime != null) {
                if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
            } else {
                if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?"
            }
            root.addView(
                TextView(context).apply {
                    text = headerTxt
                    setTextColor(Color.parseColor("#FBBF24"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            root.addView(
                TextView(context).apply {
                    text = bodyTxt
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setPadding(0, dp(8), 0, dp(16))
                    UiStyleHelper.applyTabularNums(this)
                }
            )"""

    text = replace_once(
        text,
        old_confirm_texts,
        new_confirm_texts,
        "NativeStampView: Bottom Sheet -vahvistusviesti jo päättyneelle vuorolle"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    nsv_path = find_file("NativeStampView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeStampView.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {nsv_path}")
    nsv_changed = patch_native_stamp_view(nsv_path)
    if nsv_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=nsv_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
