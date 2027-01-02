package fi.numeron.vuorovahti

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.math.abs

class ShiftReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val exactAlarmChanged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        val timeChanged = action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED || exactAlarmChanged || timeChanged) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                        ShiftNotificationHelper.refreshChannelNames(appCtx)
                    }
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    ensureBackgroundSyncScheduled(appCtx)
                    ShiftWidgetProvider.updateAllWidgets(appCtx)
                    QuickStampTileService.requestTileUpdate(appCtx)
                    ShiftReminderScheduler.scheduleMidnightWidgetRefresh(appCtx)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    class InternalReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action

            if (action == ACTION_MIDNIGHT_WIDGET_REFRESH) {
                val appCtx = context.applicationContext
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)
                        ShiftReminderScheduler.scheduleMidnightWidgetRefresh(appCtx)
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            if (action == ACTION_DISMISS_STAMP_NOTIF) {
                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid > 0) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(nid)
                    cancelLivePillUpdateAlarm(context.applicationContext, nid)
                }
                val dismissEnding = intent.getBooleanExtra("IS_ENDING", nid == NOTIF_ID_REMINDER_OUT)
                val dismissStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val dismissEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                if (dismissStartMs > 0L || dismissEndMs > 0L) {
                    markShiftReminderNotified(context.applicationContext, dismissEnding, dismissStartMs, dismissEndMs)
                }
                return
            }

            if (action == ACTION_LIVE_PILL_UPDATE) {
                if (Build.VERSION.SDK_INT < 36) return
                val appCtx = context.applicationContext
                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid <= 0) return
                if (!isLivePillEnabled(appCtx) || !canPostPromotedNotifications(appCtx)) {
                    cancelLivePillUpdateAlarm(appCtx, nid)
                    return
                }
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val stillActive = try {
                    nm.activeNotifications.any { it.id == nid }
                } catch (_: Exception) {
                    false
                }
                if (!stillActive) {
                    cancelLivePillUpdateAlarm(appCtx, nid)
                    return
                }
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)
                val smallIconRes = intent.getIntExtra(
                    "SMALL_ICON_RES",
                    if (isEnding) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
                )
                val contentTitle = intent.getStringExtra("CONTENT_TITLE").orEmpty()
                val subtitleText = intent.getStringExtra("SUBTITLE_TEXT").orEmpty()
                val fullButtonLabel = intent.getStringExtra("FULL_BUTTON_LABEL").orEmpty()
                val fallbackChipText = intent.getStringExtra("FALLBACK_CHIP_TEXT").orEmpty()
                val isTest = intent.getBooleanExtra("IS_TEST", false)
                val targetTimeMs = intent.getLongExtra("TARGET_TIME_MS", 0L)
                val windowStartMs = intent.getLongExtra("WINDOW_START_MS", 0L)
                if (contentTitle.isNotEmpty()) {
                    ShiftNotificationHelper.postLiveUpdateStampNotification(
                        context = appCtx,
                        notifId = nid,
                        smallIconRes = smallIconRes,
                        contentTitle = contentTitle,
                        subtitleText = subtitleText,
                        fullButtonLabel = fullButtonLabel,
                        fallbackChipText = fallbackChipText,
                        isEnding = isEnding,
                        isTest = isTest,
                        targetTimeMs = targetTimeMs,
                        windowStartMs = windowStartMs
                    )
                }
                return
            }

            if (action == ACTION_DEMO_REQUEST_DECISION) {
                val appCtx = context.applicationContext
                val reqId = intent.getIntExtra("DEMO_REQ_ID", -1)
                if (reqId > 0 && DemoModeHelper.isDemoEnabled(appCtx)) {
                    val updated = DemoModeHelper.processPendingDemoRequestDecision(appCtx, reqId)
                    if (updated != null) {
                        val dateStr = updated.dateFrom?.format(FMT_DATE_DMY).orEmpty()
                        val bodyText = if (dateStr.isNotEmpty()) "${updated.type} ($dateStr)" else updated.type
                        showRequestDecisionNotification(
                            appCtx,
                            DemoModeHelper.str(
                                appCtx,
                                R.string.notif_req_processed_title,
                                ShiftRequestsHelper.resolveStatusLabel(appCtx, updated)
                            ),
                            bodyText,
                            updated.id
                        )
                    }
                }
                return
            }

            if (action == ACTION_REVERT_ALL_CALENDAR_CHANGES) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID_CALENDAR_CHANGES)
                val appCtx = context.applicationContext
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        val count = CalendarChangeTracker.revertAllChanges(appCtx)
                        withContext(Dispatchers.Main) {
                            val msg = DemoModeHelper.str(appCtx, R.string.cal_chg_reverted_count, count)
                            Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            if (action == ACTION_FORGOTTEN_STAMP_CHECK) {
                val appCtx = context.applicationContext
                val prefs = appCtx.numeronPrefs()
                if (!prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true) || DemoModeHelper.isDemoEnabled(appCtx)) {
                    return
                }
                val title = intent.getStringExtra("SHIFT_TITLE") ?: DemoModeHelper.str(appCtx, R.string.notif_default_shift_title)
                val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)
                val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                val guardTargetMs = if (isEnding) shiftEndMs else shiftStartMs
                val currentGuardMins = prefs.getInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, 15).coerceIn(5, 60)
                val minAllowedGuardMs = (currentGuardMins - 2L).coerceAtLeast(1L) * 60_000L
                if (guardTargetMs > 0L && (System.currentTimeMillis() - guardTargetMs) < minAllowedGuardMs) {
                    val pendingResult = goAsync()
                    AppCoroutines.launchIo {
                        try {
                            try {
                                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                            } catch (_: Exception) {
                            }
                        } finally {
                            pendingResult.finish()
                        }
                    }
                    return
                }

                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        if (BackgroundAuthHelper.isCredentialBlocked(appCtx)) return@launchIo
                        val state = withTimeoutOrNull(7_500L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        } ?: return@launchIo
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)

                        val missedIn = if (!isEnding) {
                            if (shiftStartMs > 0L && state.latestStamps.isNotEmpty()) {
                                val inWindowStart = shiftStartMs - 3L * 60L * 60_000L
                                val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                                val hasInInWindow = state.latestStamps.any { row ->
                                    row.isIn && (parseStampRowEpochMs(row)?.let { it in inWindowStart..inWindowEnd } == true)
                                }
                                !hasInInWindow
                            } else {
                                state.nextDirection.equals("IN", ignoreCase = true)
                            }
                        } else {
                            false
                        }
                        val missedOut = isEnding && state.nextDirection.equals("OUT", ignoreCase = true)
                        if (missedIn || missedOut) {
                            ShiftNotificationHelper.showForgottenStampGuardNotificationInternal(
                                context = appCtx,
                                shiftTitle = title,
                                timeStr = timeStr,
                                isEnding = isEnding
                            )
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            if (action != ACTION_SHIFT_REMINDER) return

            val appCtx = context.applicationContext
            val prefs = appCtx.numeronPrefs()
            if (!prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val title = intent.getStringExtra("SHIFT_TITLE") ?: DemoModeHelper.str(appCtx, R.string.notif_default_shift_title)
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs

            // Hylätään vanhan reminder_minutes-asetuksen mukaiset liian aikaiset hälytykset
            // (esim. vanha 30 min hälytys kun asetukseksi on vaihdettu 15 min) merkitsemättä vuoroa ilmoitetuksi.
            val currentReminderMins = prefs.getInt(PrefKeys.REMINDER_MINUTES, 15).coerceIn(1, 240)
            val maxAllowedLeadMs = (currentReminderMins + 2L) * 60_000L
            if (targetTimeMs > 0L && (targetTimeMs - System.currentTimeMillis()) > maxAllowedLeadMs) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    val shouldNotify = verifyShouldNotifyFromServer(
                        appCtx = appCtx,
                        isEnding = isEnding,
                        shiftStartMs = shiftStartMs,
                        shiftEndMs = shiftEndMs,
                        warmSessionOnFailure = true
                    )
                    if (shouldNotify) {
                        ShiftNotificationHelper.showReminderNotificationInternal(
                            context = appCtx,
                            shiftTitle = title,
                            timeStr = timeStr,
                            isEnding = isEnding,
                            rescheduleNext = false,
                            targetTimeMs = targetTimeMs
                        )
                    }
                    markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)
                    try {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    fun showReminderNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean,
        isTest: Boolean = false,
        rescheduleNext: Boolean = true,
        targetTimeMs: Long = 0L,
        overrideLivePill: Boolean? = null
    ) {
        ShiftNotificationHelper.showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs, overrideLivePill)
    }

    companion object {
        private const val MAX_NOTIFIED_REQUEST_IDS = 300
        private val FMT_DATE_DMY: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED

        const val PREF_LIVE_PILL_ENABLED = PrefKeys.LIVE_STAMP_PILL_ENABLED
        const val TAG_SCHEDULED_SYNC = "scheduled_sync"
        const val ACTION_SHIFT_REMINDER = "fi.numeron.vuorovahti.ACTION_SHIFT_REMINDER"
        const val ACTION_FORGOTTEN_STAMP_CHECK = "fi.numeron.vuorovahti.ACTION_FORGOTTEN_STAMP_CHECK"
        const val ACTION_REVERT_ALL_CALENDAR_CHANGES = "fi.numeron.vuorovahti.ACTION_REVERT_ALL_CALENDAR_CHANGES"
        const val ACTION_DISMISS_STAMP_NOTIF = "fi.numeron.vuorovahti.ACTION_DISMISS_STAMP_NOTIF"
        const val ACTION_LIVE_PILL_UPDATE = "fi.numeron.vuorovahti.ACTION_LIVE_PILL_UPDATE"
        const val ACTION_DEMO_REQUEST_DECISION = "fi.numeron.vuorovahti.ACTION_DEMO_REQUEST_DECISION"
        const val ACTION_MIDNIGHT_WIDGET_REFRESH = "fi.numeron.vuorovahti.ACTION_MIDNIGHT_WIDGET_REFRESH"
        const val NOTIF_ID_REMINDER_IN = 1001
        const val NOTIF_ID_REMINDER_OUT = 2002
        const val NOTIF_ID_REMINDER_TEST = 2999
        const val NOTIF_ID_FORGOTTEN_GUARD_IN = 3001
        const val NOTIF_ID_FORGOTTEN_GUARD_OUT = 3002
        const val NOTIF_ID_CALENDAR_CHANGES = 4001
        const val NOTIF_ID_TAX_CARD_REMINDER = 4002

        fun isLivePillEnabled(context: Context): Boolean {
            return context.numeronPrefs()
                .getBoolean(PREF_LIVE_PILL_ENABLED, true)
        }

        fun canPostPromotedNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 36) return false
            return try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.canPostPromotedNotifications()
            } catch (_: Exception) {
                false
            }
        }

        private const val PREF_LAST_CLOCK_IN_MS = "last_clock_in_ms"
        private const val PREF_LAST_CLOCK_OUT_MS = "last_clock_out_ms"
        private const val PREF_NOTIFIED_START_MS = "notified_ongoing_start_ms"
        private const val PREF_NOTIFIED_END_MS = "notified_ongoing_end_ms"
        private const val PREF_NOTIFIED_END_SHIFT_START_MS = "notified_ongoing_end_shift_start_ms"

        private suspend fun verifyShouldNotifyFromServer(
            appCtx: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long,
            warmSessionOnFailure: Boolean
        ): Boolean {
            if (DemoModeHelper.isDemoEnabled(appCtx) || BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                return true
            }
            val freshState = withTimeoutOrNull(4_500L) {
                NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
            }
            if (freshState != null) {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
                QuickStampTileService.requestTileUpdate(appCtx)
                if (isEnding && freshState.nextDirection.equals("IN", ignoreCase = true)) {
                    recordLocalStampCompleted(appCtx, stampedIn = false, reschedule = false)
                    return false
                } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                    val inWindowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else System.currentTimeMillis() - 3L * 60L * 60_000L
                    val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                    val matchedInMs = freshState.latestStamps
                        .asSequence()
                        .filter { it.isIn }
                        .mapNotNull { parseStampRowEpochMs(it) }
                        .firstOrNull { it in inWindowStart..inWindowEnd }
                    if (matchedInMs != null) {
                        recordLocalStampCompleted(appCtx, stampedIn = true, stampTimeMs = matchedInMs, reschedule = false)
                        return false
                    }
                }
            } else if (warmSessionOnFailure) {
                withTimeoutOrNull(2_500L) {
                    BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                }
            }
            return true
        }

        fun showVerifiedReminderNotificationAsync(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ) {
            val appCtx = context.applicationContext
            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            AppCoroutines.launchIo {
                val shouldNotify = verifyShouldNotifyFromServer(
                    appCtx = appCtx,
                    isEnding = isEnding,
                    shiftStartMs = shiftStartMs,
                    shiftEndMs = shiftEndMs,
                    warmSessionOnFailure = false
                )
                if (shouldNotify) {
                    ShiftNotificationHelper.showReminderNotificationInternal(
                        context = appCtx,
                        shiftTitle = shiftTitle,
                        timeStr = timeStr,
                        isEnding = isEnding,
                        rescheduleNext = false,
                        targetTimeMs = targetTimeMs
                    )
                }
            }
        }

        fun cancelActiveStampNotifications(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID_REMINDER_IN)
                nm.cancel(NOTIF_ID_REMINDER_OUT)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_IN)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_IN)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_OUT)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_TEST)
            } catch (_: Exception) {
            }
        }

        fun recordLocalStampCompleted(
            context: Context,
            stampedIn: Boolean,
            stampTimeMs: Long = System.currentTimeMillis(),
            reschedule: Boolean = true
        ) {
            val appCtx = context.applicationContext
            cancelActiveStampNotifications(appCtx)
            try {
                val key = if (stampedIn) PREF_LAST_CLOCK_IN_MS else PREF_LAST_CLOCK_OUT_MS
                appCtx.numeronPrefs()
                    .edit()
                    .putLong(key, stampTimeMs)
                    .apply()
            } catch (_: Exception) {
            }
            if (reschedule) {
                ShiftNotificationHelper.rescheduleRemindersAsyncSafe(appCtx)
            }
        }

        fun markShiftReminderNotified(
            context: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ) {
            try {
                val editor = context.applicationContext
                    .numeronPrefs()
                    .edit()
                if (!isEnding) {
                    if (shiftStartMs > 0L) editor.putLong(PREF_NOTIFIED_START_MS, shiftStartMs)
                } else {
                    if (shiftEndMs > 0L) editor.putLong(PREF_NOTIFIED_END_MS, shiftEndMs)
                    if (shiftStartMs > 0L) editor.putLong(PREF_NOTIFIED_END_SHIFT_START_MS, shiftStartMs)
                }
                editor.apply()
            } catch (_: Exception) {
            }
        }

        fun isShiftReminderAlreadyNotified(
            context: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ): Boolean {
            val prefs = context.applicationContext.numeronPrefs()
            return if (!isEnding) {
                val prevStart = prefs.getLong(PREF_NOTIFIED_START_MS, 0L)
                shiftStartMs > 0L && (prevStart == shiftStartMs || (prevStart > 0L && abs(prevStart - shiftStartMs) <= 2L * 60L * 60_000L))
            } else {
                val prevEnd = prefs.getLong(PREF_NOTIFIED_END_MS, 0L)
                val prevEndShiftStart = prefs.getLong(PREF_NOTIFIED_END_SHIFT_START_MS, 0L)
                val sameByShiftStart = shiftStartMs > 0L && prevEndShiftStart > 0L &&
                    abs(prevEndShiftStart - shiftStartMs) <= 2L * 60L * 60_000L
                val sameByEndWindow = shiftEndMs > 0L && prevEnd > 0L &&
                    (prevEnd == shiftEndMs || abs(prevEnd - shiftEndMs) <= 6L * 60L * 60_000L)
                sameByShiftStart || sameByEndWindow
            }
        }

        private fun parseStampRowEpochMs(row: StampHistoryRow): Long? =
            ShiftDomainUtils.parseStampRowEpochMs(row)

        fun isShiftAlreadyClockedOut(
            context: Context,
            shiftStartMs: Long,
            shiftEndMs: Long,
            preloadedCache: StampingPageState? = null,
            cachePreloaded: Boolean = false
        ): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.numeronPrefs()
            val windowStart = when {
                shiftStartMs > 0L -> shiftStartMs - 2L * 60L * 60_000L
                shiftEndMs > 0L -> shiftEndMs - 16L * 60L * 60_000L
                else -> return false
            }
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs + 2L * 60L * 60_000L else System.currentTimeMillis() + 2L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastOutMs in windowStart..windowEnd && lastOutMs >= lastInMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return false
            }

            val cached = if (cachePreloaded) preloadedCache else NumeronCacheStore.loadCachedStampingState(appCtx)
            if (cached == null || !cached.nextDirection.equals("IN", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull() ?: return false
            if (latestRow.isIn) return false
            val rowMs = parseStampRowEpochMs(latestRow) ?: return false
            return rowMs in windowStart..windowEnd && rowMs >= lastInMs - 60_000L
        }

        fun isShiftAlreadyClockedIn(
            context: Context,
            shiftStartMs: Long,
            shiftEndMs: Long,
            preloadedCache: StampingPageState? = null,
            cachePreloaded: Boolean = false
        ): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.numeronPrefs()
            val windowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else return false
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs else shiftStartMs + 16L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastInMs in windowStart..windowEnd && lastInMs >= lastOutMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
            }

            val cached = if (cachePreloaded) preloadedCache else NumeronCacheStore.loadCachedStampingState(appCtx)
            if (cached == null || !cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            return cached.latestStamps.any { row ->
                row.isIn && (parseStampRowEpochMs(row)?.let { it in windowStart..windowEnd } == true)
            }
        }

        internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) =
            ShiftNotificationHelper.cancelLivePillUpdateAlarm(context, notifId)

        fun canPostNotifications(context: Context): Boolean =
            ShiftNotificationHelper.canPostNotifications(context)

        fun showCalendarChangesNotification(
            context: Context,
            changes: List<CalendarChangeItem>,
            autoAcceptedCount: Int = 0
        ) = ShiftNotificationHelper.showCalendarChangesNotification(context, changes, autoAcceptedCount)

        fun showNewScheduleNotification(
            context: Context,
            newShifts: List<CalendarChangeItem>,
            syncedToCalendar: Boolean
        ) = ShiftNotificationHelper.showNewScheduleNotification(context, newShifts, syncedToCalendar)

        fun computeNextOfficeHourSyncMs(
            nowMs: Long = System.currentTimeMillis(),
            zone: ZoneId = ZoneId.systemDefault()
        ): Long {
            val now = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDateTime()
            val baseDate = now.toLocalDate()
            val minAllowed = now.plusMinutes(5)
            val windows = listOf(
                Pair(LocalTime.of(10, 15), LocalTime.of(11, 0)),
                Pair(LocalTime.of(14, 30), LocalTime.of(15, 0))
            )

            for (dayOffset in 0..7) {
                val date = baseDate.plusDays(dayOffset.toLong())
                val dow = date.dayOfWeek
                if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) continue
                for ((startTime, endTime) in windows) {
                    val windowStart = LocalDateTime.of(date, startTime)
                    if (dayOffset == 0 && !now.isBefore(windowStart)) continue

                    val windowEnd = LocalDateTime.of(date, endTime)
                    val earliest = if (minAllowed.isAfter(windowStart)) minAllowed else windowStart
                    val spanSeconds = Duration.between(earliest, windowEnd).seconds.coerceAtLeast(0L)
                    val randomOffsetSec = if (spanSeconds > 0L) {
                        Random.nextLong(0L, spanSeconds + 1L)
                    } else {
                        0L
                    }
                    val candidate = earliest.plusSeconds(randomOffsetSec)
                    return candidate.atZone(zone).toInstant().toEpochMilli()
                }
            }
            return nowMs + TimeUnit.HOURS.toMillis(12)
        }

        fun ensureBackgroundSyncScheduled(
            context: Context,
            forceReplace: Boolean = false,
            fromScheduledWorker: Boolean = false
        ) {
            val prefs = context.numeronPrefs()
            val syncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
            val shiftReminders = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
            val forgottenGuard = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
            val trackRequests = prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true)
            val notifyShiftChanges = prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true)

            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {
                WorkManager.getInstance(context).cancelUniqueWork("NumeronVuorovahtiSync")
                prefs.edit().remove(PrefKeys.NEXT_CALENDAR_SYNC_MS).apply()
                return
            }

            val nowMs = System.currentTimeMillis()
            val nextTargetMs = computeNextOfficeHourSyncMs(nowMs)
            val delayMs = (nextTargetMs - nowMs).coerceAtLeast(60_000L)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val syncRequest = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .addTag(TAG_SCHEDULED_SYNC)
                .build()

            val policy = when {
                fromScheduledWorker -> ExistingWorkPolicy.APPEND_OR_REPLACE
                forceReplace -> ExistingWorkPolicy.REPLACE
                else -> ExistingWorkPolicy.KEEP
            }

            WorkManager.getInstance(context).enqueueUniqueWork(
                "NumeronVuorovahtiSync",
                policy,
                syncRequest
            )

            if (forceReplace || prefs.getLong(PrefKeys.NEXT_CALENDAR_SYNC_MS, 0L) <= nowMs) {
                prefs.edit()
                    .putLong(PrefKeys.NEXT_CALENDAR_SYNC_MS, nextTargetMs)
                    .apply()
            }
        }

        fun deferImminentBackgroundSync(
            context: Context,
            minLeadMs: Long = TimeUnit.HOURS.toMillis(2)
        ) {
            val prefs = context.numeronPrefs()
            val syncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
            val shiftReminders = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
            val forgottenGuard = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
            val trackRequests = prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true)
            val notifyShiftChanges = prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true)
            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {
                return
            }

            val nowMs = System.currentTimeMillis()
            val currentNextMs = prefs.getLong(PrefKeys.NEXT_CALENDAR_SYNC_MS, 0L)
            if (currentNextMs <= nowMs || (currentNextMs - nowMs) > minLeadMs) {
                return
            }

            val deferredTargetMs = computeNextOfficeHourSyncMs(nowMs + minLeadMs)
            if (deferredTargetMs <= currentNextMs) return

            val delayMs = (deferredTargetMs - nowMs).coerceAtLeast(60_000L)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val syncRequest = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .addTag(TAG_SCHEDULED_SYNC)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "NumeronVuorovahtiSync",
                ExistingWorkPolicy.REPLACE,
                syncRequest
            )
            prefs.edit()
                .putLong(PrefKeys.NEXT_CALENDAR_SYNC_MS, deferredTargetMs)
                .apply()
        }

        fun triggerImmediateSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val immediateRequest = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "NumeronVuorovahtiImmediateSync",
                ExistingWorkPolicy.REPLACE,
                immediateRequest
            )
        }

        fun scheduleDemoRequestDecisionAlarm(context: Context, requestId: Int, triggerAtMs: Long) {
            try {
                val appCtx = context.applicationContext
                val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(appCtx, InternalReceiver::class.java).apply {
                    action = ACTION_DEMO_REQUEST_DECISION
                    putExtra("DEMO_REQ_ID", requestId)
                }
                val reqCode = 900_000 + (requestId and 0x7FFF)
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (ShiftReminderScheduler.canScheduleExactAlarms(appCtx)) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                }
            } catch (_: Exception) {
            }
        }

        fun cancelDemoRequestDecisionAlarm(context: Context, requestId: Int) {
            try {
                val appCtx = context.applicationContext
                val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(appCtx, InternalReceiver::class.java).apply {
                    action = ACTION_DEMO_REQUEST_DECISION
                }
                val reqCode = 900_000 + (requestId and 0x7FFF)
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Exception) {
            }
        }

        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) =
            ShiftNotificationHelper.showRequestDecisionNotification(context, title, body, id)

        suspend fun syncRequestsAndNotify(context: Context, baseUrl: String): Int {
            if (baseUrl.isBlank()) return 0
            val prefs = context.numeronPrefs()
            val result = NumeronRequestsApi.fetchRequests(context, "active")
            val items = result.items
            if (items == null || result.fromCache) {
                prefs.edit()
                    .putString("last_requests_check_status", if (result.fromCache) "CACHE_ONLY" else "FETCH_FAILED")
                    .apply()
                return 0
            }
            return checkRequestUpdates(context, items)
        }

        private fun checkRequestUpdates(context: Context, items: List<PersonRequestItem>): Int {
            var sentCount = 0
            try {
                val prefs = context.numeronPrefs()
                val notifiedIds = prefs.getStringSet("notified_request_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
                val baselineInitialized = prefs.getBoolean("requests_baseline_initialized", false) || notifiedIds.isNotEmpty()
                val nowMs = System.currentTimeMillis()
                var changed = false
                var processedFound = 0
                val currentActiveKeys = HashSet<String>()

                for (item in items) {
                    val statusId = item.statusCode
                    if (item.id > 0 && (statusId == 50 || statusId == 80 || statusId == 40)) {
                        processedFound++
                        val key = "${item.id}_$statusId"
                        currentActiveKeys.add(key)
                        if (notifiedIds.add(key)) {
                            changed = true
                            val approvedMs = item.approvedDateMs
                            val approvedRecently = approvedMs != null && (nowMs - approvedMs) in 0L..(24L * 60L * 60L * 1000L)
                            if (baselineInitialized || approvedRecently) {
                                if (statusId == 50) {
                                    ShiftSyncCoordinator.invalidateExtendedLeaveSync(context)
                                }
                                val dateStr = item.dateFrom?.format(FMT_DATE_DMY).orEmpty()
                                val typeLabel = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type)
                                val bodyText = if (dateStr.isNotEmpty()) "$typeLabel ($dateStr)" else typeLabel
                                showRequestDecisionNotification(
                                    context,
                                    DemoModeHelper.str(context, R.string.notif_req_processed_title, ShiftRequestsHelper.resolveStatusLabel(context, item)),
                                    bodyText,
                                    item.id
                                )
                                sentCount++
                            }
                        }
                    }
                }
                if (notifiedIds.size > MAX_NOTIFIED_REQUEST_IDS) {
                    val trimmed = LinkedHashSet<String>(currentActiveKeys)
                    for (k in notifiedIds) {
                        if (trimmed.size >= MAX_NOTIFIED_REQUEST_IDS) break
                        trimmed.add(k)
                    }
                    notifiedIds.clear()
                    notifiedIds.addAll(trimmed)
                    changed = true
                }
                prefs.edit().apply {
                    putString("last_requests_check_status", "OK:${items.size}/$processedFound")
                    if (changed || !baselineInitialized) {
                        putStringSet("notified_request_ids", HashSet(notifiedIds))
                        putBoolean("requests_baseline_initialized", true)
                    }
                }.apply()
            } catch (_: Exception) {
            }
            return sentCount
        }
    }
}
