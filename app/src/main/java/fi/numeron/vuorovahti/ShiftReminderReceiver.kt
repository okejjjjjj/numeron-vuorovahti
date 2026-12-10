package fi.numeron.vuorovahti

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import android.os.Looper
import kotlin.math.abs
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

class ShiftReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val exactAlarmChanged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED || exactAlarmChanged) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    ensureBackgroundSyncScheduled(appCtx)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    class InternalReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action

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
                    postLiveUpdateStampNotification(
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
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (!prefs.getBoolean("forgotten_stamp_guard_enabled", true) || DemoModeHelper.isDemoEnabled(appCtx)) {
                    return
                }
                val title = intent.getStringExtra("SHIFT_TITLE") ?: DemoModeHelper.str(appCtx, R.string.notif_default_shift_title)
                val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)
                val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                val guardTargetMs = if (isEnding) shiftEndMs else shiftStartMs
                val currentGuardMins = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60)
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
                        val state = withTimeoutOrNull(12_000L) {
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
                            showForgottenStampGuardNotificationInternal(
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
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("shift_reminders_enabled", true)) {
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
            val currentReminderMins = prefs.getInt("reminder_minutes", 15).coerceIn(1, 240)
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
                        showReminderNotificationInternal(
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
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs, overrideLivePill)
    }

    companion object {
        private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME
        private const val CHANNEL_ID = "numeron_vuorovahti_reminders"
        private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"
        private const val MAX_NOTIFIED_REQUEST_IDS = 300
        private val FMT_DATE_DMY: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED

        const val PREF_LIVE_PILL_ENABLED = "live_stamp_pill_enabled"
        const val TAG_SCHEDULED_SYNC = "scheduled_sync"
        const val ACTION_SHIFT_REMINDER = "fi.numeron.vuorovahti.ACTION_SHIFT_REMINDER"
        const val ACTION_FORGOTTEN_STAMP_CHECK = "fi.numeron.vuorovahti.ACTION_FORGOTTEN_STAMP_CHECK"
        const val ACTION_REVERT_ALL_CALENDAR_CHANGES = "fi.numeron.vuorovahti.ACTION_REVERT_ALL_CALENDAR_CHANGES"
        const val ACTION_DISMISS_STAMP_NOTIF = "fi.numeron.vuorovahti.ACTION_DISMISS_STAMP_NOTIF"
        const val ACTION_LIVE_PILL_UPDATE = "fi.numeron.vuorovahti.ACTION_LIVE_PILL_UPDATE"
        const val ACTION_DEMO_REQUEST_DECISION = "fi.numeron.vuorovahti.ACTION_DEMO_REQUEST_DECISION"
        private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L
        const val NOTIF_ID_REMINDER_IN = 1001
        const val NOTIF_ID_REMINDER_OUT = 2002
        const val NOTIF_ID_REMINDER_TEST = 2999
        const val NOTIF_ID_FORGOTTEN_GUARD_IN = 3001
        const val NOTIF_ID_FORGOTTEN_GUARD_OUT = 3002
        const val NOTIF_ID_CALENDAR_CHANGES = 4001

        fun isLivePillEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            val freshState = withTimeoutOrNull(5_000L) {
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
                withTimeoutOrNull(5_000L) {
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
                    showReminderNotificationInternal(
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
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(key, stampTimeMs)
                    .apply()
            } catch (_: Exception) {
            }
            if (reschedule) {
                rescheduleRemindersAsyncSafe(appCtx)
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
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else return false
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs else shiftStartMs + 16L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastInMs in windowStart..windowEnd && lastInMs >= lastOutMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return prefs.getBoolean("demo_stamped_in", false)
            }

            val cached = if (cachePreloaded) preloadedCache else NumeronCacheStore.loadCachedStampingState(appCtx)
            if (cached == null || !cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            return cached.latestStamps.any { row ->
                row.isIn && (parseStampRowEpochMs(row)?.let { it in windowStart..windowEnd } == true)
            }
        }

        private fun ensureNotificationChannel(context: Context, nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    DemoModeHelper.str(context, R.string.notif_channel_main),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        private fun ensureLivePillNotificationChannel(context: Context, nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID_LIVE_PILL,
                    DemoModeHelper.str(context, R.string.notif_channel_live_pill),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        private fun createStampPendingIntent(
            context: Context,
            notifId: Int,
            isEnding: Boolean,
            isTest: Boolean
        ): PendingIntent {
            val stampIntent = Intent(context, QuickStampActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("AUTO_STAMP", true)
                putExtra("IS_ENDING", isEnding)
                putExtra("IS_TEST", isTest)
                putExtra("NOTIF_ID", notifId)
            }
            return PendingIntent.getActivity(
                context,
                notifId,
                stampIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun createOpenAppPendingIntent(context: Context, notifId: Int): PendingIntent {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                notifId + 10,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun createColoredStampBadgeBitmap(context: Context, accentColor: Int, isEnding: Boolean): Bitmap {
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val cx = size / 2f
            val cy = size / 2f

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accentColor
            }
            canvas.drawCircle(cx, cy, size * 0.46f, bgPaint)

            val iconRes = if (isEnding) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
            val drawable = ContextCompat.getDrawable(context, iconRes)?.mutate()
            if (drawable != null) {
                val pad = (size * 0.22f).toInt()
                drawable.setTint(Color.WHITE)
                drawable.setBounds(pad, pad, size - pad, size - pad)
                drawable.draw(canvas)
            }
            return bmp
        }

        internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(context, InternalReceiver::class.java).apply {
                    action = ACTION_LIVE_PILL_UPDATE
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    notifId + 600,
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

        private fun scheduleLivePillUpdateAlarm(
            context: Context,
            triggerAtMs: Long,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            fullButtonLabel: String,
            fallbackChipText: String,
            isEnding: Boolean,
            isTest: Boolean,
            targetTimeMs: Long,
            windowStartMs: Long
        ) {
            try {
                val appCtx = context.applicationContext
                val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(appCtx, InternalReceiver::class.java).apply {
                    action = ACTION_LIVE_PILL_UPDATE
                    putExtra("NOTIF_ID", notifId)
                    putExtra("SMALL_ICON_RES", smallIconRes)
                    putExtra("CONTENT_TITLE", contentTitle)
                    putExtra("SUBTITLE_TEXT", subtitleText)
                    putExtra("FULL_BUTTON_LABEL", fullButtonLabel)
                    putExtra("FALLBACK_CHIP_TEXT", fallbackChipText)
                    putExtra("IS_ENDING", isEnding)
                    putExtra("IS_TEST", isTest)
                    putExtra("TARGET_TIME_MS", targetTimeMs)
                    putExtra("WINDOW_START_MS", windowStartMs)
                }
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    notifId + 600,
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

        @RequiresApi(36)
        private fun postLiveUpdateStampNotification(
            context: Context,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            fullButtonLabel: String,
            fallbackChipText: String,
            isEnding: Boolean,
            isTest: Boolean,
            targetTimeMs: Long,
            windowStartMs: Long = 0L
        ) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureLivePillNotificationChannel(context, nm)

            val stampPi = createStampPendingIntent(context, notifId, isEnding, isTest)
            val openAppPi = createOpenAppPendingIntent(context, notifId)
            val dismissIntent = Intent(context, InternalReceiver::class.java).apply {
                action = ACTION_DISMISS_STAMP_NOTIF
                putExtra("NOTIF_ID", notifId)
                putExtra("IS_ENDING", isEnding)
                if (isEnding && targetTimeMs > 0L) {
                    putExtra("SHIFT_END_MS", targetTimeMs)
                } else if (!isEnding && targetTimeMs > 0L) {
                    putExtra("SHIFT_START_MS", targetTimeMs)
                }
            }
            val dismissPi = PendingIntent.getBroadcast(
                context,
                notifId + 20,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val nowMs = System.currentTimeMillis()
            val hasTargetTime = targetTimeMs > 0L
            val remainingMs = targetTimeMs - nowMs
            val hasFutureCountdown = hasTargetTime && remainingMs > 30_000L
            val showLiveCountdownInPill = hasFutureCountdown && remainingMs <= LIVE_PILL_COUNTDOWN_WINDOW_MS
            val defaultWindowStartMs = if (isTest || !hasTargetTime) {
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
            }

            val timeoutMs = when {
                isTest && hasFutureCountdown -> (remainingMs + 60_000L).coerceIn(2L * 60_000L, 15L * 60_000L)
                isTest -> 2L * 60_000L
                hasFutureCountdown -> ((targetTimeMs + 30L * 60_000L) - nowMs).coerceIn(30L * 60_000L, 270L * 60_000L)
                else -> 45L * 60_000L
            }
            val accentColor = UiStyleHelper.parseColorCached(if (isEnding) "#EA580C" else "#16A34A")
            val dismissLabel = DemoModeHelper.str(context, R.string.ui_b288f13a)
            val actionLabel = fullButtonLabel
                .lowercase()
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

            val badgeBitmap = createColoredStampBadgeBitmap(context, accentColor, isEnding)
            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
                .setSmallIcon(smallIconRes)
                .setLargeIcon(badgeBitmap)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setColor(accentColor)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(openAppPi)
                .setTimeoutAfter(timeoutMs)
                .addExtras(Bundle().apply {
                    putBoolean("android.requestPromotedOngoing", true)
                })
                .addAction(Notification.Action.Builder(null, actionLabel, stampPi).build())
                .addAction(Notification.Action.Builder(null, dismissLabel, dismissPi).build())

            if (showLiveCountdownInPill) {
                // Asetetaan lyhyt minuuttilaskuri setShortCriticalText-kenttään, jotta
                // myös OxygenOS/OnePlus Live Alerts -pilleri näyttää laskurin eikä katkeavaa otsikkoa.
                val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                builder
                    .setShortCriticalText("$minsLeft min")
                    .setWhen(targetTimeMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            } else {
                builder
                    .setShortCriticalText(fallbackChipText)
                    .setShowWhen(false)
            }

            if (hasTargetTime) {
                val totalWindowMs = (targetTimeMs - effectiveWindowStartMs).coerceAtLeast(60_000L)
                val elapsedMs = (nowMs - effectiveWindowStartMs).coerceIn(0L, totalWindowMs)
                val progressPct = if (!hasFutureCountdown) {
                    100
                } else {
                    ((elapsedMs * 100L) / totalWindowMs).toInt().coerceIn(5, 99)
                }
                val progressStyle = Notification.ProgressStyle()
                    .setStyledByProgress(true)
                    .setProgress(progressPct)
                    .setProgressSegments(
                        listOf(
                            Notification.ProgressStyle.Segment(100).setColor(accentColor)
                        )
                    )
                builder.setStyle(progressStyle)
            }

            nm.notify(notifId, builder.build())

            if (hasFutureCountdown) {
                val nextUpdateMs = if (remainingMs > LIVE_PILL_COUNTDOWN_WINDOW_MS) {
                    minOf(nowMs + 2L * 60_000L, targetTimeMs - LIVE_PILL_COUNTDOWN_WINDOW_MS)
                } else {
                    minOf(nowMs + 60_000L, targetTimeMs)
                }
                scheduleLivePillUpdateAlarm(
                    context = context,
                    triggerAtMs = maxOf(nowMs + 10_000L, nextUpdateMs),
                    notifId = notifId,
                    smallIconRes = smallIconRes,
                    contentTitle = contentTitle,
                    subtitleText = subtitleText,
                    fullButtonLabel = fullButtonLabel,
                    fallbackChipText = fallbackChipText,
                    isEnding = isEnding,
                    isTest = isTest,
                    targetTimeMs = targetTimeMs,
                    windowStartMs = effectiveWindowStartMs
                )
            } else {
                cancelLivePillUpdateAlarm(context, notifId)
            }
        }

        private fun postCustomStampNotification(
            context: Context,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            shortButtonLabel: String,
            fullButtonLabel: String,
            isEnding: Boolean,
            isTest: Boolean
        ) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureNotificationChannel(context, nm)

            val btnBgRes = if (isEnding) R.drawable.bg_notif_btn_out else R.drawable.bg_notif_btn_in
            val stampPi = createStampPendingIntent(context, notifId, isEnding, isTest)
            val openAppPi = createOpenAppPendingIntent(context, notifId)

            val collapsedView = RemoteViews(context.packageName, R.layout.notification_stamp_collapsed).apply {
                setTextViewText(R.id.notifTitleCollapsed, contentTitle)
                setTextViewText(R.id.notifSubtitleCollapsed, subtitleText)
                setTextViewText(R.id.btnNotifStampCollapsed, shortButtonLabel)
                setInt(R.id.btnNotifStampCollapsed, "setBackgroundResource", btnBgRes)
                setOnClickPendingIntent(R.id.btnNotifStampCollapsed, stampPi)
            }

            val expandedView = RemoteViews(context.packageName, R.layout.notification_stamp_expanded).apply {
                setTextViewText(R.id.notifTitle, contentTitle)
                setTextViewText(R.id.notifSubtitle, subtitleText)
                setTextViewText(R.id.btnNotifStamp, fullButtonLabel)
                setInt(R.id.btnNotifStamp, "setBackgroundResource", btnBgRes)
                setOnClickPendingIntent(R.id.btnNotifStamp, stampPi)
            }

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIconRes)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(collapsedView)
                .setCustomBigContentView(expandedView)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openAppPi)
                .build()

            nm.notify(notifId, notification)
        }

        private fun postStampNotification(
            context: Context,
            notifId: Int,
            smallIconRes: Int,
            contentTitle: String,
            subtitleText: String,
            shortButtonLabel: String,
            fullButtonLabel: String,
            fallbackChipText: String,
            isEnding: Boolean,
            isTest: Boolean,
            targetTimeMs: Long,
            overrideLivePill: Boolean? = null
        ) {
            val useLivePill = overrideLivePill ?: isLivePillEnabled(context)
            if (Build.VERSION.SDK_INT >= 36 &&
                useLivePill &&
                canPostPromotedNotifications(context)
            ) {
                postLiveUpdateStampNotification(
                    context = context,
                    notifId = notifId,
                    smallIconRes = smallIconRes,
                    contentTitle = contentTitle,
                    subtitleText = subtitleText,
                    fullButtonLabel = fullButtonLabel,
                    fallbackChipText = fallbackChipText,
                    isEnding = isEnding,
                    isTest = isTest,
                    targetTimeMs = targetTimeMs
                )
            } else {
                postCustomStampNotification(
                    context = context,
                    notifId = notifId,
                    smallIconRes = smallIconRes,
                    contentTitle = contentTitle,
                    subtitleText = subtitleText,
                    shortButtonLabel = shortButtonLabel,
                    fullButtonLabel = fullButtonLabel,
                    isEnding = isEnding,
                    isTest = isTest
                )
            }
        }

        private fun rescheduleRemindersAsyncSafe(context: Context) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                AppCoroutines.launchIo {
                    try {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                }
            } else {
                try {
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                } catch (_: Exception) {
                }
            }
        }

        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true,
            targetTimeMs: Long = 0L,
            overrideLivePill: Boolean? = null
        ) {
            if (!canPostNotifications(context)) {
                if (!isTest && rescheduleNext) {
                    rescheduleRemindersAsyncSafe(context)
                }
                return
            }

            val notifId = when {
                isTest -> NOTIF_ID_REMINDER_TEST
                isEnding -> NOTIF_ID_REMINDER_OUT
                else -> NOTIF_ID_REMINDER_IN
            }
            val fullButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_c9e0d372)
            } else {
                DemoModeHelper.str(context, if (isEnding) R.string.stamp_btn_out_caps else R.string.stamp_btn_in_caps)
            }
            val shortButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_0f646037)
            } else {
                DemoModeHelper.str(context, if (isEnding) R.string.stamp_short_out_caps else R.string.stamp_short_in_caps)
            }
            val contentTitle = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_shift_ends_at else R.string.notif_shift_starts_at,
                timeStr
            )

            val dirTag = DemoModeHelper.str(context, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
            val testSuffix = if (isTest) (DemoModeHelper.str(context, R.string.ui_572210b5)) else ""
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("last_reminder_sent_ms", System.currentTimeMillis())
                .putString("last_reminder_sent_label", "$dirTag – $shiftTitle$testSuffix")
                .apply()

            val fallbackChipText = dirTag

            postStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = if (isEnding) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in,
                contentTitle = contentTitle,
                subtitleText = shiftTitle,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs,
                overrideLivePill = overrideLivePill
            )

            if (!isTest && rescheduleNext) {
                rescheduleRemindersAsyncSafe(context)
            }
        }

        private fun showForgottenStampGuardNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean
        ) {
            if (!canPostNotifications(context)) return

            val notifId = if (isEnding) NOTIF_ID_FORGOTTEN_GUARD_OUT else NOTIF_ID_FORGOTTEN_GUARD_IN
            val contentTitle = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_guard_title_out else R.string.notif_guard_title_in,
                timeStr
            )
            val subtitleText = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_guard_sub_out else R.string.notif_guard_sub_in,
                shiftTitle
            )
            val fullButtonLabel = DemoModeHelper.str(
                context,
                if (isEnding) R.string.stamp_btn_out_now_caps else R.string.stamp_btn_in_now_caps
            )
            val shortButtonLabel = DemoModeHelper.str(
                context,
                if (isEnding) R.string.stamp_short_out_caps else R.string.stamp_short_in_caps
            )
            val fallbackChipText = DemoModeHelper.str(context, R.string.ui_3494e577)

            postStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_dialog_alert,
                contentTitle = contentTitle,
                subtitleText = subtitleText,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = false,
                targetTimeMs = 0L
            )
        }

        fun canPostNotifications(context: Context): Boolean {
            val hasPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            return hasPerm && NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        fun showCalendarChangesNotification(context: Context, changes: List<CalendarChangeItem>) {
            if (changes.isEmpty() || !canPostNotifications(context)) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureNotificationChannel(context, nm)

            val summary = CalendarChangeTracker.formatSummary(context, changes)
            val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(context, it) }.toMutableList()
            if (changes.size > 6) {
                shownItems.add(
                    DemoModeHelper.str(context, R.string.notif_cal_more_changes, changes.size - 6)
                )
            }
            val detailsLines = shownItems.joinToString("\n")
            val hasCalendarRevertible = changes.any { it.calendarId != 0L }
            val collapsedText = shownItems.firstOrNull()
                ?: DemoModeHelper.str(
                    context,
                    if (hasCalendarRevertible) R.string.ui_957dc1cb else R.string.notif_shifts_updated_sub_fallback
                )

            // Avaa sovelluksessa muutosten tarkasteluikkunan
            val manageIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("OPEN_CALENDAR_CHANGES", true)
            }
            val managePi = PendingIntent.getActivity(
                context,
                NOTIF_ID_CALENDAR_CHANGES,
                manageIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val titleText = DemoModeHelper.str(
                context,
                if (hasCalendarRevertible) R.string.notif_cal_updated_title else R.string.notif_shifts_updated_title,
                summary
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle(titleText)
                .setContentText(collapsedText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detailsLines))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(managePi)

            if (hasCalendarRevertible) {
                val revertAllIntent = Intent(context, InternalReceiver::class.java).apply {
                    action = ACTION_REVERT_ALL_CALENDAR_CHANGES
                }
                val revertAllPi = PendingIntent.getBroadcast(
                    context,
                    NOTIF_ID_CALENDAR_CHANGES + 1,
                    revertAllIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder
                    .addAction(android.R.drawable.ic_menu_edit, DemoModeHelper.str(context, R.string.ui_18bbaf38), managePi)
                    .addAction(android.R.drawable.ic_menu_revert, DemoModeHelper.str(context, R.string.ui_7c373b8f), revertAllPi)
            } else {
                builder.addAction(
                    android.R.drawable.ic_menu_view,
                    DemoModeHelper.str(context, R.string.notif_shifts_view_changes),
                    managePi
                )
            }

            val notification = builder.build()

            nm.notify(NOTIF_ID_CALENDAR_CHANGES, notification)
        }

        fun computeNextOfficeHourSyncMs(nowMs: Long = System.currentTimeMillis()): Long {
            val zone = ZoneId.systemDefault()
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
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
            val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
            val trackRequests = prefs.getBoolean("track_requests", true)
            val notifyShiftChanges = prefs.getBoolean("notify_shift_changes_enabled", true)

            if (!syncCalendar && !shiftReminders && !forgottenGuard && !trackRequests && !notifyShiftChanges) {
                WorkManager.getInstance(context).cancelUniqueWork("NumeronVuorovahtiSync")
                prefs.edit().remove("next_calendar_sync_ms").apply()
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

            if (forceReplace || prefs.getLong("next_calendar_sync_ms", 0L) <= nowMs) {
                prefs.edit()
                    .putLong("next_calendar_sync_ms", nextTargetMs)
                    .apply()
            }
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

        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) {
            if (!canPostNotifications(context)) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureNotificationChannel(context, nm)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("OPEN_REQUESTS", true)
            }
            val notifId = 100_000 + (id and 0x7FFF)
            val pi = PendingIntent.getActivity(
                context, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(notifId, notif)
        }

        suspend fun syncRequestsAndNotify(context: Context, baseUrl: String): Int {
            if (baseUrl.isBlank()) return 0
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
                                val bodyText = if (dateStr.isNotEmpty()) "${item.type} ($dateStr)" else item.type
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

class BackgroundSyncWorker(
    private val appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME
        private val MONTH_CACHE_FILE_REGEX = Regex("^vv_month_(\\d{4})_(\\d{1,2})\\.json$")
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(appContext)) {
            return@withContext Result.success()
        }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawUser = SecureCredentialManager.getUsername(appContext) ?: ""
        val rawPass = SecureCredentialManager.getPassword(appContext) ?: ""
        val baseUrl = UrlNormalizer.getSavedBaseUrl(appContext)
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val shiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val forgottenGuard = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val trackRequests = prefs.getBoolean("track_requests", true)
        val notifyShiftChanges = prefs.getBoolean("notify_shift_changes_enabled", true)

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
        val lastBulMs = prefs.getLong("last_bg_bulletins_sync_ms", 0L)
        if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
            try {
                val fetchedBuls = NumeronBulletinsApi.fetchBulletins(appContext)
                if (fetchedBuls != null) {
                    prefs.edit().putLong("last_bg_bulletins_sync_ms", nowBulMs).apply()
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
            val detectedChanges = if (needShifts) {
                val previousShifts = if (!syncCalendar && notifyShiftChanges) {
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
                val calChanges = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(
                        appContext,
                        calId,
                        mergedShifts,
                        syncedMonths = syncResult.fetchedMonths
                    )
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    if (previousShifts != null && notifyShiftChanges) {
                        val localDiff = detectLocalShiftChanges(
                            previousShifts = previousShifts,
                            newShifts = mergedShifts,
                            fetchedMonths = syncResult.fetchedMonths
                        )
                        if (localDiff.isNotEmpty()) {
                            CalendarChangeTracker.mergeChanges(appContext, localDiff)
                        }
                        localDiff
                    } else {
                        emptyList()
                    }
                }
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                calChanges
            } else {
                ShiftReminderScheduler.scheduleShiftReminders(appContext, calId)
                emptyList()
            }

            if (detectedChanges.isNotEmpty() && notifyShiftChanges) {
                ShiftReminderReceiver.showCalendarChangesNotification(appContext, detectedChanges)
            }
            prefs.edit()
                .putLong("last_valid_session_ms", System.currentTimeMillis())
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
        val today = java.time.LocalDate.now()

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
            val twelveMonthsAgo = LocalDate.now().minusMonths(12)

            // 1. Poista yli 7 päivää vanhat jaetut vuorolistakuvat
            val shareDir = File(context.cacheDir, "shared_schedules")
            if (shareDir.exists() && shareDir.isDirectory) {
                shareDir.listFiles()?.forEach { f ->
                    if (f.isFile && (nowMs - f.lastModified()) > sevenDaysMs) {
                        f.delete()
                    }
                }
            }

            // 2. Poista yli 12 kuukautta vanhat kuukausivälimuistit (vv_month_YYYY_M(M).json) ja vanhat .tmp-tiedostot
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
                if (ymDate != null && ymDate.isBefore(twelveMonthsAgo)) {
                    f.delete()
                }
            }

            // 3. Kaksitasoisen saldoseurannan huolto (60 pv jäädytys / 450 pv vanheneminen)
            PeriodBalanceManager.runMaintenance(context)
        } catch (_: Exception) {
        }
    }
}
