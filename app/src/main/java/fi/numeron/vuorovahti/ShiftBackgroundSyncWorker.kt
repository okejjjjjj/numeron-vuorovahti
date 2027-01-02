package fi.numeron.vuorovahti

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * WorkManager-taustasynkronointi työvuoroille, kalenterimuutoksille, toiveille ja tiedotteille.
 * Erotettu ShiftReminderReceiver.kt-tiedostosta (luokkanimi ja paketti säilytetty WorkManager-yhteensopivuuden vuoksi).
 */
class BackgroundSyncWorker(
    private val appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private val MONTH_CACHE_FILE_REGEX = ShiftDomainUtils.MONTH_CACHE_FILE_REGEX
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(appContext)) {
            return@withContext Result.success()
        }

        try {
            ShiftNotificationHelper.maybeShowDecemberTaxCardReminderNotification(appContext)
        } catch (_: Exception) {
        }

        val prefs = appContext.numeronPrefs()
        val rawUser = SecureCredentialManager.getUsername(appContext) ?: ""
        val rawPass = SecureCredentialManager.getPassword(appContext) ?: ""
        val baseUrl = UrlNormalizer.getSavedBaseUrl(appContext)
        val syncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
        val shiftReminders = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
        val forgottenGuard = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
        val trackRequests = prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true)
        val notifyShiftChanges = prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true)

        if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(appContext)
            return@withContext Result.success()
        }

        if (rawUser.isEmpty() || rawPass.isEmpty() || baseUrl.isEmpty()) {
            return@withContext Result.failure()
        }

        val isScheduledSync = tags.contains(ShiftReminderReceiver.TAG_SCHEDULED_SYNC)

        if (BackgroundAuthHelper.isCredentialBlocked(appContext)) {
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                appContext,
                forceReplace = true,
                fromScheduledWorker = isScheduledSync
            )
            return@withContext Result.success()
        }

        val needShifts = syncCalendar || shiftReminders || forgottenGuard || notifyShiftChanges
        val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(appContext) else null

        // Tarkistetaan toiveet ensin: jos uusi lomatoive hyväksyttiin, laajennettu 4 kk haku
        // käynnistyy heti samassa synkronointiajossa.
        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
        }
        val nowBulMs = System.currentTimeMillis()
        val lastBulMs = prefs.getLong(PrefKeys.LAST_BG_BULLETINS_SYNC_MS, 0L)
        if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
            try {
                val fetchedBuls = NumeronBulletinsApi.fetchBulletins(appContext)
                if (fetchedBuls != null) {
                    prefs.edit().putLong(PrefKeys.LAST_BG_BULLETINS_SYNC_MS, nowBulMs).apply()
                }
            } catch (_: Exception) {
            }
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
                ShiftSyncCoordinator.SyncResult(emptyList(), emptySet())
            } else {
                null
            }
        }

        if (syncResult != null) {
            val changePartition = if (needShifts) {
                val previousShifts = if ((!syncCalendar || calId == null) && notifyShiftChanges) {
                    CalendarSyncHelper.loadCachedShifts(appContext)
                } else {
                    null
                }
                val mergedShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                    appContext,
                    syncResult.fetchedMonths,
                    syncResult.shifts,
                    updateWidgets = false
                )
                val part = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendarDetailed(
                        appContext,
                        calId,
                        mergedShifts,
                        syncedMonths = syncResult.fetchedMonths
                    )
                } else {
                    prefs.edit().putLong(PrefKeys.LAST_CALENDAR_SYNC_MS, System.currentTimeMillis()).apply()
                    if (previousShifts != null && notifyShiftChanges) {
                        val localDiff = detectLocalShiftChanges(
                            previousShifts = previousShifts,
                            newShifts = mergedShifts,
                            fetchedMonths = syncResult.fetchedMonths
                        )
                        val existingWorkDates = previousShifts
                            .filter { !it.isAllDayLeave }
                            .mapTo(HashSet()) { it.start.toLocalDate() }
                        val localPart = CalendarSyncHelper.partitionNewPeriodAutoAcceptedChanges(
                            changes = localDiff,
                            existingWorkDates = existingWorkDates,
                            anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(appContext)
                        )
                        if (localPart.reviewableChanges.isNotEmpty()) {
                            CalendarChangeTracker.mergeChanges(appContext, localPart.reviewableChanges)
                        }
                        localPart
                    } else {
                        CalendarSyncHelper.SyncChangePartition(emptyList(), emptyList())
                    }
                }
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                part
            } else {
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                CalendarSyncHelper.SyncChangePartition(emptyList(), emptyList())
            }

            if (notifyShiftChanges) {
                when {
                    changePartition.reviewableChanges.isNotEmpty() -> {
                        ShiftReminderReceiver.showCalendarChangesNotification(
                            appContext,
                            changePartition.reviewableChanges,
                            autoAcceptedCount = changePartition.autoAcceptedNewSchedule.size
                        )
                    }
                    changePartition.autoAcceptedNewSchedule.isNotEmpty() -> {
                        ShiftReminderReceiver.showNewScheduleNotification(
                            appContext,
                            changePartition.autoAcceptedNewSchedule,
                            syncedToCalendar = (syncCalendar && calId != null)
                        )
                    }
                }
            }
            prefs.edit()
                .putLong(PrefKeys.LAST_VALID_SESSION_MS, System.currentTimeMillis())
                .apply()
            cleanupAppCaches(appContext)
            ShiftWidgetProvider.updateAllWidgets(appContext)
            QuickStampTileService.requestTileUpdate(appContext)
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                appContext,
                forceReplace = true,
                fromScheduledWorker = isScheduledSync
            )
            Result.success()
        } else {
            if (runAttemptCount >= 3 || BackgroundAuthHelper.isCredentialBlocked(appContext)) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(
                    appContext,
                    forceReplace = true,
                    fromScheduledWorker = isScheduledSync
                )
                // Ajastetussa työssä palautetaan success, jottei WorkManager peruuta APPEND_OR_REPLACE-ketjun seuraavaa synkkaa
                if (isScheduledSync) Result.success() else Result.failure()
            } else {
                Result.retry()
            }
        }
    }

    private fun detectLocalShiftChanges(
        previousShifts: List<WorkShift>,
        newShifts: List<WorkShift>,
        fetchedMonths: Set<YearMonth>
    ): List<CalendarChangeItem> {
        if (fetchedMonths.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()

        fun shiftKey(ws: WorkShift): String =
            "${ws.start.toLocalDate()}|${if (ws.isAllDayLeave) "L" else "W"}"

        fun toEpochMs(ws: WorkShift): Pair<Long, Long> {
            return if (ws.isAllDayLeave) {
                val s = ws.start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                val e = ws.end.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                s to e
            } else {
                val s = ws.start.atZone(zone).toInstant().toEpochMilli()
                val e = ws.end.atZone(zone).toInstant().toEpochMilli()
                s to e
            }
        }

        fun inScope(ws: WorkShift): Boolean {
            val d = ws.start.toLocalDate()
            return !d.isBefore(today) && YearMonth.from(d) in fetchedMonths
        }

        val prevMap = previousShifts.filter(::inScope).groupBy(::shiftKey)
        val newMap = newShifts.filter(::inScope).groupBy(::shiftKey)
        val allKeys = (prevMap.keys + newMap.keys).sorted()
        val changes = mutableListOf<CalendarChangeItem>()

        for (key in allKeys) {
            val prevList = prevMap[key].orEmpty().sortedBy { it.start }
            val newList = newMap[key].orEmpty().sortedBy { it.start }
            val maxLen = maxOf(prevList.size, newList.size)
            for (i in 0 until maxLen) {
                val p = prevList.getOrNull(i)
                val n = newList.getOrNull(i)
                when {
                    p == null && n != null -> {
                        val (sMs, eMs) = toEpochMs(n)
                        changes.add(
                            CalendarChangeItem(
                                id = "local_${UUID.randomUUID()}",
                                type = ChangeType.ADDED,
                                calendarId = 0L,
                                eventId = null,
                                title = n.title,
                                startMs = sMs,
                                endMs = eMs,
                                isAllDay = n.isAllDayLeave,
                                location = n.location,
                                description = n.description
                            )
                        )
                    }
                    p != null && n == null -> {
                        val (sMs, eMs) = toEpochMs(p)
                        changes.add(
                            CalendarChangeItem(
                                id = "local_${UUID.randomUUID()}",
                                type = ChangeType.REMOVED,
                                calendarId = 0L,
                                eventId = null,
                                title = p.title,
                                startMs = sMs,
                                endMs = eMs,
                                isAllDay = p.isAllDayLeave,
                                location = p.location,
                                description = p.description,
                                prevTitle = p.title,
                                prevStartMs = sMs,
                                prevEndMs = eMs,
                                prevIsAllDay = p.isAllDayLeave,
                                prevLocation = p.location,
                                prevDescription = p.description
                            )
                        )
                    }
                    p != null && n != null -> {
                        val changed = p.start != n.start ||
                            p.end != n.end ||
                            p.title.trim() != n.title.trim() ||
                            p.location.trim() != n.location.trim()
                        if (changed) {
                            val (psMs, peMs) = toEpochMs(p)
                            val (nsMs, neMs) = toEpochMs(n)
                            changes.add(
                                CalendarChangeItem(
                                    id = "local_${UUID.randomUUID()}",
                                    type = ChangeType.MODIFIED,
                                    calendarId = 0L,
                                    eventId = null,
                                    title = n.title,
                                    startMs = nsMs,
                                    endMs = neMs,
                                    isAllDay = n.isAllDayLeave,
                                    location = n.location,
                                    description = n.description,
                                    prevTitle = p.title,
                                    prevStartMs = psMs,
                                    prevEndMs = peMs,
                                    prevIsAllDay = p.isAllDayLeave,
                                    prevLocation = p.location,
                                    prevDescription = p.description
                                )
                            )
                        }
                    }
                }
            }
        }
        return changes
    }

    private fun cleanupAppCaches(context: Context) {
        try {
            val nowMs = System.currentTimeMillis()
            val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
            val twentyFourMonthsAgo = LocalDate.now().minusMonths(24)

            // 1. Poista yli 7 päivää vanhat jaetut vuorolistakuvat
            val shareDir = File(context.cacheDir, "shared_schedules")
            if (shareDir.exists() && shareDir.isDirectory) {
                shareDir.listFiles()?.forEach { f ->
                    if (f.isFile && (nowMs - f.lastModified()) > sevenDaysMs) {
                        f.delete()
                    }
                }
            }

            // 1b. Arkistoi päättyneet menneet kuukaudet pysyvään vuosiarkistoon
            YearlyArchiveStore.archiveCompletedCachedMonths(context)

            // 2. Poista yli 24 kuukautta vanhat kuukausivälimuistit (vv_month_YYYY_M(M).json) ja vanhat .tmp-tiedostot
            context.cacheDir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                if (f.name.endsWith(".tmp") && (nowMs - f.lastModified()) > sevenDaysMs) {
                    f.delete()
                    return@forEach
                }
                val m = MONTH_CACHE_FILE_REGEX.matchEntire(f.name) ?: return@forEach
                val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
                val ymDate = try { LocalDate.of(y, mo, 1) } catch (_: Exception) { null }
                if (ymDate != null && ymDate.isBefore(twentyFourMonthsAgo)) {
                    if (YearlyArchiveStore.ensureMonthArchivedBeforeDelete(context, y, mo)) {
                        f.delete()
                    }
                }
            }

            // 3. Kaksitasoisen saldoseurannan huolto (60 pv jäädytys / 730 pv vanheneminen)
            PeriodBalanceManager.runMaintenance(context)
        } catch (_: Exception) {
        }
    }
}
