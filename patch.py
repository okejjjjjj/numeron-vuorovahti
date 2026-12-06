#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe A: Bugien ja elinkaariongelmien korjaukset (patch.py)
#
# 1. SettingsDialogHelper.kt:
#    - Korvaa erilliset ad-hoc CoroutineScope-luonnit yhdellä dialogScope-instanssilla,
#      joka perutaan dialog.setOnDismissListener()-käsittelijässä (poistaa vuodon focusListenerissä)
# 2. NativeStampShiftLogic.kt & NativeStampView.kt:
#    - Erottaa seuraavan vuoron levyhaun (IO-säikeessä -> NextShiftDisplayModel) ja muotoilun
#      (pääsäikeessä pelkästä muistista -> formatNextUpcomingShiftText()), jolloin renderState()
#      ei koskaan tee synkronista levy-I/O:ta ja kielenvaihto päivittää "Seuraava vuoro" -rivin heti
# 3. NativeShiftsView.kt:
#    - Vaihtaa isSyncingCalendarFromShifts-lipun säieturvalliseksi AtomicBoolean-olioksi
#    - Ajaa taustalla tapahtuvan kalenterisynkronoinnin AppCoroutines.launchIo()-säikeessä
#      (ei katkea Activityn tuhoutuessa kesken kirjoituksen) ja poistaa käyttämättömän calendarSyncJob-kentän
# 4. ShiftReminderReceiver.kt:
#    - Laskee Live-ilmoituksen oletusalkuhetken (windowStartMs) reminder_minutes-asetuksesta
#      (targetTimeMs - reminderMins * 60_000L; testi-ilmoituksessa nowMs)
#    - Tekee cancelLivePillUpdateAlarm()-metodista sisäisesti näkyvän (internal)
# 5. MainActivity.kt:
#    - Peruu myös Live-pillerin päivityshälytyksen (cancelLivePillUpdateAlarm), kun ilmoitus
#      avataan ja perutaan handleIncomingIntent()-metodissa
#    - Lisää manualSyncJob-vartijan startCalendarSync()-metodiin estämään päällekkäiset ajot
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. SettingsDialogHelper.kt (yksi dialogScope + peruminen sulkiessa)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.cancel")

    old_init = "        val asyncInitJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {"
    new_init = (
        "        val dialogScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)\n"
        "        dialogScope.launch {"
    )
    if "val dialogScope =" not in text and old_init in text:
        text = text.replace(old_init, new_init, 1)

    old_focus_launch = """                if (!lastCalPermAllowed && nowCalPerm) {
                    CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {"""
    new_focus_launch = """                if (!lastCalPermAllowed && nowCalPerm) {
                    dialogScope.launch {"""
    if old_focus_launch in text:
        text = text.replace(old_focus_launch, new_focus_launch, 1)

    old_dismiss = """            testCredentialsJob?.cancel()
            asyncInitJob.cancel()"""
    new_dismiss = """            testCredentialsJob?.cancel()
            dialogScope.cancel()"""
    if old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: yhdistetty dialogScope & korjattu focusListenerin coroutine-vuoto")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 2a. NativeStampShiftLogic.kt (erota IO-haku ja muistimuotoilu)
def patch_native_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """internal fun NativeStampView.findNextUpcomingShiftText(preloadedShifts: List<WorkShift>? = null): String? {
    val en = DemoModeHelper.isEnglish(context)
    val now = LocalDateTime.now()
    val shifts = preloadedShifts ?: if (DemoModeHelper.isDemoEnabled(context)) {
        DemoModeHelper.generateDemoWorkShifts(context)
    } else {
        CalendarSyncHelper.loadCachedShifts(context)
    }

    val nextFromShifts = shifts
        ?.filter { !it.isAllDayLeave && it.start.isAfter(now) }
        ?.minByOrNull { it.start }

    if (nextFromShifts != null) {
        val dow = ShiftDomainUtils.getWeekdaysShort(context)[nextFromShifts.start.dayOfWeek.value - 1]
        val datePart = nextFromShifts.start.format(NativeStampView.FMT_SHORT_DATE)
        val timePart = "${nextFromShifts.start.format(NativeStampView.FMT_TIME)}–${nextFromShifts.end.format(NativeStampView.FMT_TIME)}"
        val locPart = nextFromShifts.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        return DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)
    }

    if (!DemoModeHelper.isDemoEnabled(context)) {
        val today = now.toLocalDate()
        val months = listOf(YearMonth.from(today), YearMonth.from(today).plusMonths(1))
        var bestDt: LocalDateTime? = null
        var bestLabel = ""
        for (ym in months) {
            val monthCache = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
            for ((d, day) in monthCache.days) {
                if (d.isBefore(today)) continue
                for (sh in day.shifts) {
                    val sTime = try {
                        val parts = sh.startText.split(":")
                        LocalTime.of(parts[0].toInt(), parts[1].toInt())
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val eTime = try {
                        val parts = sh.endText.split(":")
                        LocalTime.of(parts[0].toInt(), parts[1].toInt())
                    } catch (_: Exception) {
                        null
                    }
                    val dt = LocalDateTime.of(d, sTime)
                    if (dt.isAfter(now) && (bestDt == null || dt.isBefore(bestDt))) {
                        bestDt = dt
                        val dow = ShiftDomainUtils.getWeekdaysShort(context)[d.dayOfWeek.value - 1]
                        val datePart = d.format(NativeStampView.FMT_SHORT_DATE)
                        val endStr = eTime?.format(NativeStampView.FMT_TIME) ?: sh.endText
                        val timePart = "${sTime.format(NativeStampView.FMT_TIME)}–$endStr"
                        val locPart = sh.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        bestLabel = DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)
                    }
                }
            }
        }
        if (bestDt != null && bestLabel.isNotEmpty()) {
            return bestLabel
        }
    }
    return null
}"""

    new_fn = """internal data class NextShiftDisplayModel(
    val startDate: LocalDate,
    val startTime: LocalTime,
    val endTimeText: String,
    val location: String
)

internal fun NativeStampView.formatNextUpcomingShiftText(model: NextShiftDisplayModel?): String? {
    if (model == null) return null
    val dow = ShiftDomainUtils.getWeekdaysShort(context)[model.startDate.dayOfWeek.value - 1]
    val datePart = model.startDate.format(NativeStampView.FMT_SHORT_DATE)
    val timePart = "${model.startTime.format(NativeStampView.FMT_TIME)}–${model.endTimeText}"
    val locPart = model.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
    return DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)
}

internal fun NativeStampView.findNextUpcomingShiftModel(
    preloadedShifts: List<WorkShift>? = null,
    allowDiskFallback: Boolean = true
): NextShiftDisplayModel? {
    val now = LocalDateTime.now()
    val shifts = preloadedShifts ?: if (allowDiskFallback) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }
    } else {
        null
    }

    val nextFromShifts = shifts
        ?.filter { !it.isAllDayLeave && it.start.isAfter(now) }
        ?.minByOrNull { it.start }

    if (nextFromShifts != null) {
        return NextShiftDisplayModel(
            startDate = nextFromShifts.start.toLocalDate(),
            startTime = nextFromShifts.start.toLocalTime(),
            endTimeText = nextFromShifts.end.format(NativeStampView.FMT_TIME),
            location = nextFromShifts.location
        )
    }

    if (allowDiskFallback && !DemoModeHelper.isDemoEnabled(context)) {
        val today = now.toLocalDate()
        val months = listOf(YearMonth.from(today), YearMonth.from(today).plusMonths(1))
        var bestDt: LocalDateTime? = null
        var bestModel: NextShiftDisplayModel? = null
        for (ym in months) {
            val monthCache = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
            for ((d, day) in monthCache.days) {
                if (d.isBefore(today)) continue
                for (sh in day.shifts) {
                    val sTime = try {
                        val parts = sh.startText.split(":")
                        LocalTime.of(parts[0].toInt(), parts[1].toInt())
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val eTime = try {
                        val parts = sh.endText.split(":")
                        LocalTime.of(parts[0].toInt(), parts[1].toInt())
                    } catch (_: Exception) {
                        null
                    }
                    val dt = LocalDateTime.of(d, sTime)
                    if (dt.isAfter(now) && (bestDt == null || dt.isBefore(bestDt))) {
                        bestDt = dt
                        bestModel = NextShiftDisplayModel(
                            startDate = d,
                            startTime = sTime,
                            endTimeText = eTime?.format(NativeStampView.FMT_TIME) ?: sh.endText,
                            location = sh.location
                        )
                    }
                }
            }
        }
        if (bestModel != null) {
            return bestModel
        }
    }
    return null
}"""

    if "internal data class NextShiftDisplayModel(" not in text and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt: erotettu NextShiftDisplayModel-haku ja muotoilu")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


# 2b. NativeStampView.kt (poista pääsäikeen levy-I/O ja päivitä seuraavan vuoron kieli dynaamisesti)
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = "    private var cachedNextShiftText: String? = null"
    new_field = "    private var cachedNextShiftModel: NextShiftDisplayModel? = null"
    if "cachedNextShiftModel" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    old_render_guard = """        val clockInReady = isDemo || !state.nextDirection.equals("IN", ignoreCase = true) || isClockInReadyWindow(state)
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady &&
            lastRenderedVisibleLimit == visibleStampsLimit
        ) {
            updateWorkingStatusPill(comp)
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady
        lastRenderedVisibleLimit = visibleStampsLimit
        renderState(state, comp)"""

    new_render_guard = """        val nextShiftText = resolveNextShiftTextFromMemory()
        val clockInReady = isDemo || !state.nextDirection.equals("IN", ignoreCase = true) || isClockInReadyWindow(state)
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == nextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady &&
            lastRenderedVisibleLimit == visibleStampsLimit
        ) {
            updateWorkingStatusPill(comp)
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = nextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady
        lastRenderedVisibleLimit = visibleStampsLimit
        renderState(state, comp, nextShiftText)"""

    if "resolveNextShiftTextFromMemory()" not in text and old_render_guard in text:
        text = text.replace(old_render_guard, new_render_guard, 1)

    old_reset = "            cachedNextShiftText = null"
    new_reset = "            cachedNextShiftModel = null"
    if old_reset in text:
        text = text.replace(old_reset, new_reset, 1)

    old_demo = "            cachedNextShiftText = findNextUpcomingShiftText(demoShifts)"
    new_demo = "            cachedNextShiftModel = findNextUpcomingShiftModel(demoShifts, allowDiskFallback = false)"
    if old_demo in text:
        text = text.replace(old_demo, new_demo, 1)

    old_fastpath = """            loadJob = scope.launch {
                val bal = withContext(Dispatchers.IO) { PeriodBalanceManager.computeCurrentPeriodBalance(context) }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                renderStateIfChanged(existing)
            }"""
    new_fastpath = """            loadJob = scope.launch {
                val (bal, nextModel) = withContext(Dispatchers.IO) {
                    val b = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                    val nm = cachedNextShiftModel ?: findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = true)
                    b to nm
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                if (cachedNextShiftModel == null && nextModel != null) {
                    cachedNextShiftModel = nextModel
                }
                renderStateIfChanged(existing)
            }"""
    if old_fastpath in text:
        text = text.replace(old_fastpath, new_fastpath, 1)

    old_disk = """                val nextShift = findNextUpcomingShiftText(shifts)
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                val cachedBuls = if (currentBulletins.isEmpty()) {
                    NumeronCacheStore.loadCachedBulletins(context)
                } else {
                    currentBulletins
                }
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String"""

    new_disk = """                val nextShift = findNextUpcomingShiftModel(shifts, allowDiskFallback = true)
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                val cachedBuls = if (currentBulletins.isEmpty()) {
                    NumeronCacheStore.loadCachedBulletins(context)
                } else {
                    currentBulletins
                }
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftModel = diskResult[2] as? NextShiftDisplayModel"""

    if old_disk in text:
        text = text.replace(old_disk, new_disk, 1)

    old_fresh_next = """                if (cachedWorkShifts == null) {
                    val loadedShifts = withContext(Dispatchers.IO) { CalendarSyncHelper.loadCachedShifts(context) }
                    cachedWorkShifts = loadedShifts
                    cachedNextShiftText = findNextUpcomingShiftText(loadedShifts)
                } else {
                    cachedNextShiftText = findNextUpcomingShiftText(cachedWorkShifts)
                }"""

    new_fresh_next = """                val (loadedShifts, nextShiftModel) = withContext(Dispatchers.IO) {
                    val shifts = cachedWorkShifts ?: CalendarSyncHelper.loadCachedShifts(context)
                    shifts to findNextUpcomingShiftModel(shifts, allowDiskFallback = true)
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedWorkShifts = loadedShifts
                cachedNextShiftModel = nextShiftModel"""

    if old_fresh_next in text:
        text = text.replace(old_fresh_next, new_fresh_next, 1)

    old_render_sig = """    private fun renderState(state: StampingPageState, completed: CompletedShiftInfo? = detectCompletedShiftToday(state)) {"""
    new_render_sig = """    private fun resolveNextShiftTextFromMemory(): String? {
        val now = LocalDateTime.now()
        val fromShifts = findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = false)
        val model = fromShifts ?: cachedNextShiftModel?.takeIf {
            LocalDateTime.of(it.startDate, it.startTime).isAfter(now)
        }
        return formatNextUpcomingShiftText(model)
    }

    private fun renderState(
        state: StampingPageState,
        completed: CompletedShiftInfo? = detectCompletedShiftToday(state),
        nextShiftText: String? = resolveNextShiftTextFromMemory()
    ) {"""
    if "private fun resolveNextShiftTextFromMemory(" not in text and old_render_sig in text:
        text = text.replace(old_render_sig, new_render_sig, 1)

    old_render_next = """        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift
        if (showNextShift) {
            val nextInfo = findNextUpcomingShiftText(cachedWorkShifts) ?: cachedNextShiftText
            if (nextInfo != null) {
                txtNextShift.text = nextInfo"""
    new_render_next = """        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift
        if (showNextShift) {
            if (nextShiftText != null) {
                txtNextShift.text = nextShiftText"""
    if old_render_next in text:
        text = text.replace(old_render_next, new_render_next, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: poistettu pääsäikeen levy-I/O & korjattu seuraavan vuoron kielipäivitys")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 3. NativeShiftsView.kt (AtomicBoolean + AppCoroutines.launchIo)
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.util.concurrent.atomic.AtomicBoolean")

    old_fields = """    @Volatile
    private var isSyncingCalendarFromShifts: Boolean = false
    private var calendarSyncJob: Job? = null"""
    new_fields = """    private val isSyncingCalendarFromShifts = AtomicBoolean(false)"""
    if old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_sync = """                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        !isSyncingCalendarFromShifts
                    ) {
                        isSyncingCalendarFromShifts = true
                        calendarSyncJob = scope.launch(Dispatchers.IO) {
                            try {
                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)
                                if (parsedWorkShifts != null) {
                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)
                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        baseUrl = baseUrlForSync,
                                        cookieHeader = cookies,
                                        circleDates = circleDates,
                                        shifts = parsedWorkShifts
                                    )
                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)
                                    val fetchedMonthSet = setOf(monthYearMonth)
                                    val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(context, fetchedMonthSet, enriched)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)
                                    val detected = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts, syncedMonths = fetchedMonthSet)
                                    } else {
                                        emptyList()
                                    }
                                    CalendarSyncHelper.scheduleShiftReminders(context, calId)
                                    if (detected.isNotEmpty()) {
                                        withContext(Dispatchers.Main) {
                                            val hostAct = context as? Activity
                                            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                                                return@withContext
                                            }
                                            renderCalendarGridIfChanged(forceRender = true)
                                            val fp = detected.joinToString("|") {
                                                "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"
                                            }
                                            if (fp != lastShownChangesFingerprint) {
                                                lastShownChangesFingerprint = fp
                                                val sum = CalendarChangeTracker.formatSummary(context, detected)
                                                Toast.makeText(
                                                    context,
                                                    DemoModeHelper.str(context, R.string.sync_cal_updated_summary, sum),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                CalendarChangeTracker.showManageChangesDialog(context) {
                                                    renderCalendarGridIfChanged(forceRender = true)
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                isSyncingCalendarFromShifts = false
                            }
                        }
                    }"""

    new_sync = """                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        isSyncingCalendarFromShifts.compareAndSet(false, true)
                    ) {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            try {
                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)
                                if (parsedWorkShifts != null) {
                                    val cookies = SessionCookieStore.getCookieHeader(appCtx, baseUrlForSync)
                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        baseUrl = baseUrlForSync,
                                        cookieHeader = cookies,
                                        circleDates = circleDates,
                                        shifts = parsedWorkShifts
                                    )
                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)
                                    val fetchedMonthSet = setOf(monthYearMonth)
                                    val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(appCtx, fetchedMonthSet, enriched)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                    val detected = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendar(appCtx, calId, allShifts, syncedMonths = fetchedMonthSet)
                                    } else {
                                        emptyList()
                                    }
                                    CalendarSyncHelper.scheduleShiftReminders(appCtx, calId)
                                    if (detected.isNotEmpty()) {
                                        withContext(Dispatchers.Main) {
                                            val hostAct = context as? Activity
                                            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                                                return@withContext
                                            }
                                            renderCalendarGridIfChanged(forceRender = true)
                                            val fp = detected.joinToString("|") {
                                                "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"
                                            }
                                            if (fp != lastShownChangesFingerprint) {
                                                lastShownChangesFingerprint = fp
                                                val sum = CalendarChangeTracker.formatSummary(context, detected)
                                                Toast.makeText(
                                                    context,
                                                    DemoModeHelper.str(context, R.string.sync_cal_updated_summary, sum),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                CalendarChangeTracker.showManageChangesDialog(context) {
                                                    renderCalendarGridIfChanged(forceRender = true)
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                isSyncingCalendarFromShifts.set(false)
                            }
                        }
                    }"""

    if old_sync in text:
        text = text.replace(old_sync, new_sync, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: AtomicBoolean & AppCoroutines.launchIo kalenterisynkronointiin")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 4. ShiftReminderReceiver.kt (windowStartMs reminder_minutes-asetuksesta & internal cancelLivePillUpdateAlarm)
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cancel_vis = "        private fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {"
    new_cancel_vis = "        internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {"
    if old_cancel_vis in text:
        text = text.replace(old_cancel_vis, new_cancel_vis, 1)

    old_win = "            val effectiveWindowStartMs = if (windowStartMs in 1L until targetTimeMs) windowStartMs else nowMs"
    new_win = """            val defaultWindowStartMs = if (isTest || !hasTargetTime) {
                nowMs
            } else {
                val reminderMins = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getInt("reminder_minutes", 15)
                    .coerceIn(1, 240)
                targetTimeMs - reminderMins * 60_000L
            }
            val effectiveWindowStartMs = when {
                windowStartMs in 1L until targetTimeMs -> windowStartMs
                defaultWindowStartMs in 1L until targetTimeMs -> defaultWindowStartMs
                else -> nowMs
            }"""
    if "val defaultWindowStartMs =" not in text and old_win in text:
        text = text.replace(old_win, new_win, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: windowStartMs reminder_minutes-asetuksesta & internal cancelLivePillUpdateAlarm()")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 5. MainActivity.kt (cancelLivePillUpdateAlarm + manualSyncJob-vartija)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Job")

    old_scope_field = "    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())"
    new_scope_field = (
        "    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())\n"
        "    private var manualSyncJob: Job? = null"
    )
    if "private var manualSyncJob:" not in text and old_scope_field in text:
        text = text.replace(old_scope_field, new_scope_field, 1)

    old_sync_start = """    private fun startCalendarSync(allowPermissionPrompt: Boolean = true) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""
    new_sync_start = """    private fun startCalendarSync(allowPermissionPrompt: Boolean = true) {
        if (manualSyncJob?.isActive == true) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this@MainActivity, R.string.ui_c126832a),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""
    if "if (manualSyncJob?.isActive == true)" not in text and old_sync_start in text:
        text = text.replace(old_sync_start, new_sync_start, 1)

    old_demo_launch = """        if (DemoModeHelper.isDemoEnabled(this)) {
            scope.launch(Dispatchers.IO) {"""
    new_demo_launch = """        if (DemoModeHelper.isDemoEnabled(this)) {
            manualSyncJob = scope.launch(Dispatchers.IO) {"""
    if old_demo_launch in text:
        text = text.replace(old_demo_launch, new_demo_launch, 1)

    old_real_launch = """        scope.launch {
            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths("""
    new_real_launch = """        manualSyncJob = scope.launch {
            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths("""
    if old_real_launch in text:
        text = text.replace(old_real_launch, new_real_launch, 1)

    old_notif_cancel = """        if (notifId > 0) {
            intent?.removeExtra("NOTIF_ID")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }"""
    new_notif_cancel = """        if (notifId > 0) {
            intent?.removeExtra("NOTIF_ID")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)
        }"""
    if "ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)" not in text and old_notif_cancel in text:
        text = text.replace(old_notif_cancel, new_notif_cancel, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: manualSyncJob-vartija & Live-hälytyksen peruminen")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("NativeStampShiftLogic.kt", patch_native_stamp_shift_logic),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
