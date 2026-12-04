#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti 4 kk lomahaun ja synkronoinnin suojauksen patch (patch.py)
# - Luo ShiftSyncCoordinator.kt:
#   * Yhdistää MainActivityn ja BackgroundSyncWorkerin kuukausihaku- ja parsintaputken
#   * Hakee tulevat lomat 4 kuukauden päähän (0..4 kk) kerran viikossa (7 pv välein),
#     heti manuaalisynkassa sekä heti kun uusi toive hyväksytään (statusCode == 50)
#   * Hakee automaattisesti +1 lisäkuukauden, jos viimeisen haetun kuukauden lopussa on
#     kuukausirajan ylittävä koko päivän loma
#   * Kutsuu PeriodBalanceManager.recordMonthSnapshot tuleville (+2..) kuukausille vain,
#     jos kuukaudessa on oikeasti työvuoroja
# - CalendarSyncHelper.kt:
#   * Korjaa mahdollisen puuttuvan import java.time.LocalDate -rivin
#   * Lisää symmetrisen effectiveEndMs-suojan koko päivän lomille, jotka jatkuvat
#     syncedMonths-joukon ulkopuolelle (estää loman katkeamisen tyhjällä välimuistilla)
#   * Ohittaa turhan resolver.update-kutsun jos sisältö ja väri eivät muuttuneet
#   * Laskee maxSyncedEndMs-arvon vain kun syncedMonths == null
# - ShiftReminderReceiver.kt & MainActivity.kt:
#   * Siirtyvät käyttämään ShiftSyncCoordinatoria
#   * checkRequestUpdates nollaa last_extended_leave_sync_ms hyväksytystä toiveesta
#   * BackgroundSyncWorker tarkistaa toiveet ennen vuorohakua, jotta hyväksytty loma
#     haetaan kalenteriin heti samassa synkronointiajossa
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


SHIFT_SYNC_COORDINATOR_KT = """package fi.numeron.vuorovahti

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
        val monthEnd = boundaryMonth.atEndOfMonth()
        val lastWeekStart = monthEnd.minusDays(6)
        return shifts.any { sh ->
            if (!sh.isAllDayLeave) return@any false
            val startDate = sh.start.toLocalDate()
            val endExcl = sh.end.toLocalDate()
            val reachesEndOrBeyond = !endExcl.isBefore(monthEnd)
            val startsNearMonthEnd = YearMonth.from(startDate) == boundaryMonth && !startDate.isBefore(lastWeekStart)
            reachesEndOrBeyond || startsNearMonthEnd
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

        val pages = BackgroundAuthHelper.fetchAuthenticatedPages(context, urls)
        if (pages == null || pages.size < targetMonths.size) {
            return@withContext null
        }

        val fetchedMonths = LinkedHashSet<YearMonth>(targetMonths)
        val circleDates = mutableSetOf<LocalDate>()
        val rawShifts = mutableListOf<WorkShift>()

        for (i in targetMonths.indices) {
            val ym = targetMonths[i]
            val doc = Jsoup.parse(pages[i])
            val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
            if (displayData != null) {
                NumeronApiClient.saveMonthDisplayCache(context, displayData)
                val isNearMonth = i <= NORMAL_MONTHS_AHEAD
                if (isNearMonth || displayData.days.values.any { it.shifts.isNotEmpty() }) {
                    PeriodBalanceManager.recordMonthSnapshot(context, displayData)
                }
                displayData.days.values.forEach { day ->
                    if (day.hasCommentCircle) circleDates.add(day.date)
                }
            } else {
                circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
            }

            val parsed = NumeronParser.parseCalendarDoc(doc) ?: return@withContext null
            rawShifts.addAll(parsed)
        }

        // Jos viimeisimmän haetun kuukauden lopussa on koko päivän loma, haetaan +1 lisäkuukausi
        // jotta kuukausirajan ylittävä loma tallentuu kalenteriin kerralla täytenä.
        val lastYm = targetMonths.last()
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
                        NumeronApiClient.saveMonthDisplayCache(context, extraDisplay)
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

        if (includeExtendedLeaves) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(PREF_LAST_EXTENDED_LEAVE_SYNC_MS, System.currentTimeMillis())
                .apply()
        }

        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths,
            extendedIncluded = includeExtendedLeaves
        )
    }
}
"""


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, _ = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
    write_text_keep_nl(path, content, nl)
    return True


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def prune_unused_imports(text: str) -> str:
    lines = text.splitlines()
    body = "\n".join(
        l for l in lines if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    kept = []
    for line in lines:
        m = re.match(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?\s*$", line.strip())
        if m and not m.group(1).endswith(".*"):
            sym = m.group(2) or m.group(1).split(".")[-1]
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        kept.append(line)
    res = "\n".join(kept)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.LocalDate")

    old_update_block = """                val effectiveStartMs = if (shift.isAllDayLeave && targetMatch.startMs < newStartMs) {
                    targetMatch.startMs
                } else {
                    newStartMs
                }
                val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, targetMatch.eventId)
                val values = ContentValues().apply {
                    put(CalendarContract.Events.TITLE, desiredTitle)
                    put(CalendarContract.Events.EVENT_LOCATION, shift.location)
                    put(CalendarContract.Events.DESCRIPTION, fullDescription)
                    if (desiredColorKey != null) {
                        put(CalendarContract.Events.EVENT_COLOR_KEY, desiredColorKey)
                    } else {
                        putNull(CalendarContract.Events.EVENT_COLOR_KEY)
                    }
                    put(CalendarContract.Events.ALL_DAY, if (shift.isAllDayLeave) 1 else 0)
                    put(CalendarContract.Events.EVENT_TIMEZONE, if (shift.isAllDayLeave) "UTC" else systemZoneId)
                    put(CalendarContract.Events.DTSTART, effectiveStartMs)
                    put(CalendarContract.Events.DTEND, newEndMs)
                }
                val updatedRows = resolver.update(uri, values, null, null)

                val contentChanged =
                    targetMatch.title != desiredTitle ||
                        targetMatch.location != shift.location ||
                        targetMatch.description != fullDescription ||
                        targetMatch.startMs != effectiveStartMs ||
                        targetMatch.endMs != newEndMs ||
                        targetMatch.isAllDay != shift.isAllDayLeave

                if (updatedRows > 0 && contentChanged) {
                    detectedChanges.add(
                        CalendarChangeItem(
                            id = UUID.randomUUID().toString(),
                            type = ChangeType.MODIFIED,
                            calendarId = calendarId,
                            eventId = targetMatch.eventId,
                            title = desiredTitle,
                            startMs = effectiveStartMs,
                            endMs = newEndMs,"""

    new_update_block = """                val effectiveStartMs = if (shift.isAllDayLeave && targetMatch.startMs < newStartMs) {
                    targetMatch.startMs
                } else {
                    newStartMs
                }
                val effectiveEndMs = if (shift.isAllDayLeave && syncedMonths != null && targetMatch.endMs > newEndMs) {
                    val newEndExclDate = Instant.ofEpochMilli(newEndMs).atZone(ZoneOffset.UTC).toLocalDate()
                    val existingLastDay = Instant.ofEpochMilli(targetMatch.endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                    if (YearMonth.from(newEndExclDate) !in syncedMonths && YearMonth.from(existingLastDay) !in syncedMonths) {
                        targetMatch.endMs
                    } else {
                        newEndMs
                    }
                } else {
                    newEndMs
                }

                val contentChanged =
                    targetMatch.title != desiredTitle ||
                        targetMatch.location != shift.location ||
                        targetMatch.description != fullDescription ||
                        targetMatch.startMs != effectiveStartMs ||
                        targetMatch.endMs != effectiveEndMs ||
                        targetMatch.isAllDay != shift.isAllDayLeave

                val needsDbUpdate = contentChanged || targetMatch.colorKey != desiredColorKey
                val updatedRows = if (needsDbUpdate) {
                    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, targetMatch.eventId)
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.TITLE, desiredTitle)
                        put(CalendarContract.Events.EVENT_LOCATION, shift.location)
                        put(CalendarContract.Events.DESCRIPTION, fullDescription)
                        if (desiredColorKey != null) {
                            put(CalendarContract.Events.EVENT_COLOR_KEY, desiredColorKey)
                        } else {
                            putNull(CalendarContract.Events.EVENT_COLOR_KEY)
                        }
                        put(CalendarContract.Events.ALL_DAY, if (shift.isAllDayLeave) 1 else 0)
                        put(CalendarContract.Events.EVENT_TIMEZONE, if (shift.isAllDayLeave) "UTC" else systemZoneId)
                        put(CalendarContract.Events.DTSTART, effectiveStartMs)
                        put(CalendarContract.Events.DTEND, effectiveEndMs)
                    }
                    resolver.update(uri, values, null, null)
                } else {
                    0
                }

                if (updatedRows > 0 && contentChanged) {
                    detectedChanges.add(
                        CalendarChangeItem(
                            id = UUID.randomUUID().toString(),
                            type = ChangeType.MODIFIED,
                            calendarId = calendarId,
                            eventId = targetMatch.eventId,
                            title = desiredTitle,
                            startMs = effectiveStartMs,
                            endMs = effectiveEndMs,"""

    if "val effectiveEndMs =" not in text and old_update_block in text:
        text = text.replace(old_update_block, new_update_block, 1)

    old_max_end = """        val maxSyncedEndMs = shifts.maxOfOrNull { sh ->
            if (sh.isAllDayLeave) {
                sh.end.toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                sh.end.atZone(systemZone).toInstant().toEpochMilli()
            }
        }"""

    new_max_end = """        val maxSyncedEndMs = if (syncedMonths == null) {
            shifts.maxOfOrNull { sh ->
                if (sh.isAllDayLeave) {
                    sh.end.toInstant(ZoneOffset.UTC).toEpochMilli()
                } else {
                    sh.end.atZone(systemZone).toInstant().toEpochMilli()
                }
            }
        } else {
            null
        }"""

    if old_max_end in text:
        text = text.replace(old_max_end, new_max_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: LocalDate-import, effectiveEndMs-suoja ja kevyt päivitys")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Hyväksytty toive (statusId == 50) nollaa laajennetun lomahaun aikaleiman
    old_req_approved = """                        if (notifiedIds.add(key)) {
                            changed = true
                            val approvedMs = item.approvedDateMs
                            val approvedRecently = approvedMs != null && (nowMs - approvedMs) in 0L..(24L * 60L * 60L * 1000L)
                            if (baselineInitialized || approvedRecently) {"""

    new_req_approved = """                        if (notifiedIds.add(key)) {
                            changed = true
                            val approvedMs = item.approvedDateMs
                            val approvedRecently = approvedMs != null && (nowMs - approvedMs) in 0L..(24L * 60L * 60L * 1000L)
                            if (baselineInitialized || approvedRecently) {
                                if (statusId == 50) {
                                    ShiftSyncCoordinator.invalidateExtendedLeaveSync(context)
                                }"""

    if "ShiftSyncCoordinator.invalidateExtendedLeaveSync(" not in text and old_req_approved in text:
        text = text.replace(old_req_approved, new_req_approved, 1)

    # 2. BackgroundSyncWorker.doWork -> toiveet ensin, sitten ShiftSyncCoordinator (2 kk tai 4 kk + rajaloma)
    worker_body_re = re.compile(
        r"        val needShifts = syncCalendar \|\| shiftReminders\n"
        r"        val calId = if \(syncCalendar\) CalendarSyncHelper\.getTargetCalendarId\(appContext\) else null\n\n"
        r"        val now = LocalDate\.now\(\)[\s\S]*?"
        r"        \} else \{\n"
        r"            if \(runAttemptCount >= 3 \|\| BackgroundAuthHelper\.isCredentialBlocked\(appContext\)\) \{\n"
        r"                ShiftReminderReceiver\.ensureBackgroundSyncScheduled\(appContext, forceReplace = true\)\n"
        r"                Result\.failure\(\)\n"
        r"            \} else \{\n"
        r"                Result\.retry\(\)\n"
        r"            \}\n"
        r"        \}"
    )

    new_worker_body = """        val needShifts = syncCalendar || shiftReminders
        val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(appContext) else null

        // Tarkistetaan toiveet ensin: jos uusi lomatoive hyväksyttiin, laajennettu 4 kk haku
        // käynnistyy heti samassa synkronointiajossa.
        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
        }

        val syncResult: ShiftSyncCoordinator.SyncResult? = if (needShifts) {
            val includeExtended = ShiftSyncCoordinator.isExtendedLeaveSyncDue(appContext)
            ShiftSyncCoordinator.fetchAndParseMonths(
                context = appContext,
                baseUrl = baseUrl,
                includeExtendedLeaves = includeExtended
            )
        } else {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(appContext)) {
                ShiftSyncCoordinator.SyncResult(emptyList(), emptySet(), extendedIncluded = false)
            } else {
                null
            }
        }

        if (syncResult != null) {
            val detectedChanges = if (needShifts) {
                val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                    appContext,
                    syncResult.fetchedMonths,
                    syncResult.shifts,
                    updateWidgets = false
                )
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(
                        appContext,
                        calId,
                        mergedShifts,
                        syncedMonths = syncResult.fetchedMonths
                    )
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    emptyList()
                }
                CalendarSyncHelper.scheduleShiftReminders(appContext, calId)
                calChanges
            } else {
                CalendarSyncHelper.scheduleShiftReminders(appContext, calId)
                emptyList()
            }

            if (detectedChanges.isNotEmpty()) {
                ShiftReminderReceiver.showCalendarChangesNotification(appContext, detectedChanges)
            }
            prefs.edit()
                .putLong("last_valid_session_ms", System.currentTimeMillis())
                .apply()
            cleanupAppCaches(appContext)
            ShiftWidgetProvider.updateAllWidgets(appContext)
            QuickStampTileService.requestTileUpdate(appContext)
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext, forceReplace = true)
            Result.success()
        } else {
            if (runAttemptCount >= 3 || BackgroundAuthHelper.isCredentialBlocked(appContext)) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext, forceReplace = true)
                Result.failure()
            } else {
                Result.retry()
            }
        }"""

    if "ShiftSyncCoordinator.fetchAndParseMonths(" not in text and worker_body_re.search(text):
        text = worker_body_re.sub(new_worker_body, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: 4 kk viikkohaku + hyväksytyn toiveen välitön laukaisu")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_start_sync = """        val now = LocalDate.now()
        val nextMonth = now.plusMonths(1)
        val urls = listOf(
            "$baseUrl/Calendar/Month?month=${now.monthValue}&year=${now.year}",
            "$baseUrl/Calendar/Month?month=${nextMonth.monthValue}&year=${nextMonth.year}"
        )

        Toast.makeText(
            this,
            if (en) "Syncing shifts..." else "Synkronoidaan työvuoroja...",
            Toast.LENGTH_SHORT
        ).show()

        scope.launch {
            val fetchedPages = BackgroundAuthHelper.fetchAuthenticatedPages(this@MainActivity, urls)
            if (isFinishing || isDestroyed) return@launch
            if (fetchedPages != null && fetchedPages.size == 2) {
                processSyncedCalendarPages(fetchedPages)
            } else {
                Toast.makeText(
                    this@MainActivity,
                    if (en) "Sync failed – check connection or credentials" else "Synkronointi epäonnistui – tarkista verkkoyhteys tai tunnukset",
                    Toast.LENGTH_LONG
                ).show()
            }
        }"""

    new_start_sync = """        Toast.makeText(
            this,
            if (en) "Syncing shifts..." else "Synkronoidaan työvuoroja...",
            Toast.LENGTH_SHORT
        ).show()

        scope.launch {
            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths(
                context = this@MainActivity,
                baseUrl = baseUrl,
                includeExtendedLeaves = true
            )
            if (isFinishing || isDestroyed) return@launch
            if (syncResult != null) {
                processSyncedCalendarResult(syncResult, baseUrl)
            } else {
                Toast.makeText(
                    this@MainActivity,
                    if (en) "Sync failed – check connection or credentials" else "Synkronointi epäonnistui – tarkista verkkoyhteys tai tunnukset",
                    Toast.LENGTH_LONG
                ).show()
            }
        }"""

    if "ShiftSyncCoordinator.fetchAndParseMonths(" not in text and old_start_sync in text:
        text = text.replace(old_start_sync, new_start_sync, 1)

    old_proc_re = re.compile(
        r"    private fun processSyncedCalendarPages\(pagesToParse: List<String>\) \{[\s\S]*?\n    \}\n\n    override fun onResume\(\)"
    )

    new_proc = """    private fun processSyncedCalendarResult(
        syncResult: ShiftSyncCoordinator.SyncResult,
        baseUrl: String
    ) {
        scope.launch(Dispatchers.IO) {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                this@MainActivity,
                syncResult.fetchedMonths,
                syncResult.shifts
            )

            val changes = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendar(
                    this@MainActivity,
                    calId,
                    allShifts,
                    syncedMonths = syncResult.fetchedMonths
                )
            } else {
                prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                emptyList()
            }
            CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)
            if (prefs.getBoolean("track_requests", true) && baseUrl.isNotBlank()) {
                ShiftReminderReceiver.syncRequestsAndNotify(this@MainActivity, baseUrl)
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (currentTab == Tab.SHIFTS) {
                    nativeShiftsView?.onShow(forceNetwork = false)
                } else if (currentTab == Tab.REQUESTS) {
                    nativeRequestsView?.refreshAfterWebEdit()
                }
                showSyncCompletionFeedback(
                    syncCalendar = syncCalendar,
                    calId = calId,
                    changes = changes,
                    shiftCount = allShifts.size,
                    isDemo = false
                )
            }
        }
    }

    override fun onResume()"""

    if "private fun processSyncedCalendarResult(" not in text and old_proc_re.search(text):
        text = old_proc_re.sub(new_proc, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: manuaalisynkka käyttää ShiftSyncCoordinatoria (0..4 kk + rajaloma)")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    coord_path = pkg / "ShiftSyncCoordinator.kt"
    if write_if_changed(coord_path, SHIFT_SYNC_COORDINATOR_KT):
        print(f"  [LUOTU] {coord_path}")
        changed += 1
    else:
        print(f"  [OK - jo ajantasalla] {coord_path}")

    for fname, fn in [
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
