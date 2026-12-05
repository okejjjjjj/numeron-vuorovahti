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
import android.graphics.Path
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
                    CalendarSyncHelper.scheduleShiftReminders(appCtx)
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
                }
                val dismissEnding = intent.getBooleanExtra("IS_ENDING", nid == NOTIF_ID_REMINDER_OUT)
                val dismissStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val dismissEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                if (dismissStartMs > 0L || dismissEndMs > 0L) {
                    markShiftReminderNotified(context.applicationContext, dismissEnding, dismissStartMs, dismissEndMs)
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
                        val en = DemoModeHelper.isEnglish(appCtx)
                        withContext(Dispatchers.Main) {
                            val msg = if (en) "Reverted $count calendar changes" else "Peruttu $count kalenterimuutosta"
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
                val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
                val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)

                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        if (BackgroundAuthHelper.isCredentialBlocked(appCtx)) return@launchIo
                        val state = withTimeoutOrNull(12_000L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        } ?: return@launchIo
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)

                        val missedIn = !isEnding && state.nextDirection.equals("IN", ignoreCase = true)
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
            val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)

            markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    var shouldNotify = true
                    if (!DemoModeHelper.isDemoEnabled(appCtx) && !BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                        val freshState = withTimeoutOrNull(5_000L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        }
                        if (freshState != null) {
                            ShiftWidgetProvider.updateAllWidgets(appCtx)
                            QuickStampTileService.requestTileUpdate(appCtx)
                            if (isEnding && freshState.nextDirection.equals("IN", ignoreCase = true)) {
                                recordLocalStampCompleted(appCtx, stampedIn = false, reschedule = false)
                                shouldNotify = false
                            } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                                val latestRow = freshState.latestStamps.firstOrNull()
                                val latestMs = latestRow?.takeIf { it.isIn }?.let { parseStampRowEpochMs(it) }
                                val inWindowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else System.currentTimeMillis() - 3L * 60L * 60_000L
                                val inWindowEnd = if (shiftEndMs > 0L) shiftEndMs else System.currentTimeMillis() + 60L * 60_000L
                                if (latestMs != null && latestMs in inWindowStart..inWindowEnd) {
                                    recordLocalStampCompleted(appCtx, stampedIn = true, stampTimeMs = latestMs, reschedule = false)
                                    shouldNotify = false
                                }
                            }
                        } else {
                            withTimeoutOrNull(5_000L) {
                                BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                            }
                        }
                    }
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
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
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
        targetTimeMs: Long = 0L
    ) {
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs)
    }

    companion object {
        private const val PREFS_NAME = "NumeronPrefs"
        private const val CHANNEL_ID = "numeron_vuorovahti_reminders"
        private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"
        private const val MAX_NOTIFIED_REQUEST_IDS = 300
        private val FMT_DATE_DMY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

        const val PREF_LIVE_PILL_ENABLED = "live_stamp_pill_enabled"
        const val TAG_SCHEDULED_SYNC = "scheduled_sync"
        const val ACTION_SHIFT_REMINDER = "fi.numeron.vuorovahti.ACTION_SHIFT_REMINDER"
        const val ACTION_FORGOTTEN_STAMP_CHECK = "fi.numeron.vuorovahti.ACTION_FORGOTTEN_STAMP_CHECK"
        const val ACTION_REVERT_ALL_CALENDAR_CHANGES = "fi.numeron.vuorovahti.ACTION_REVERT_ALL_CALENDAR_CHANGES"
        const val ACTION_DISMISS_STAMP_NOTIF = "fi.numeron.vuorovahti.ACTION_DISMISS_STAMP_NOTIF"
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

        private val STAMP_TIME_REGEX = Regex("(\\d{1,2}):(\\d{2})")
        private val STAMP_DATE_DMY_REGEX = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})")
        private const val PREF_LAST_CLOCK_IN_MS = "last_clock_in_ms"
        private const val PREF_LAST_CLOCK_OUT_MS = "last_clock_out_ms"
        private const val PREF_NOTIFIED_START_MS = "notified_ongoing_start_ms"
        private const val PREF_NOTIFIED_END_MS = "notified_ongoing_end_ms"
        private const val PREF_NOTIFIED_END_SHIFT_START_MS = "notified_ongoing_end_shift_start_ms"

        fun cancelActiveStampNotifications(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID_REMINDER_IN)
                nm.cancel(NOTIF_ID_REMINDER_OUT)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_IN)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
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

        private fun parseStampRowEpochMs(row: StampHistoryRow): Long? {
            val timeMatch = STAMP_TIME_REGEX.find(row.timeText.trim()) ?: return null
            val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
            val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
            val time = try { LocalTime.of(hh, mm) } catch (_: Exception) { return null }
            val dayClean = row.dayText.trim().lowercase()
            val today = LocalDate.now()
            val date = when {
                dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
                dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
                else -> {
                    val m = STAMP_DATE_DMY_REGEX.find(dayClean)
                    if (m != null) {
                        try {
                            LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                }
            } ?: return null
            return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }

        fun isShiftAlreadyClockedOut(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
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

            val cached = NumeronApiClient.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("IN", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull() ?: return false
            if (latestRow.isIn) return false
            val rowMs = parseStampRowEpochMs(latestRow) ?: return false
            return rowMs in windowStart..windowEnd && rowMs >= lastInMs - 60_000L
        }

        fun isShiftAlreadyClockedIn(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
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

            val cached = NumeronApiClient.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull()
            if (latestRow != null && latestRow.isIn) {
                val rowMs = parseStampRowEpochMs(latestRow)
                if (rowMs != null && rowMs in windowStart..windowEnd) {
                    return true
                }
            }
            return false
        }

        private fun ensureNotificationChannel(nm: NotificationManager, en: Boolean = false) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    if (en) "Shift and calendar notifications" else "Työvuoro- ja kalenteri-ilmoitukset",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        private fun ensureLivePillNotificationChannel(nm: NotificationManager, en: Boolean) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID_LIVE_PILL,
                    if (en) "Shift countdown pill (Live)" else "Työvuoron lähtölaskentapilleri (Live)",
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

        private fun createColoredStampBadgeBitmap(accentColor: Int, isEnding: Boolean): Bitmap {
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

            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.WHITE
                strokeWidth = 7.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            // Piirretään selkeä sisään- (oikealle) tai ulos- (vasemmalle) nuoli + kehysviiva
            val doorX = if (isEnding) size * 0.30f else size * 0.70f
            val doorBack = if (isEnding) size * 0.42f else size * 0.58f
            val doorPath = Path().apply {
                moveTo(doorBack, size * 0.28f)
                lineTo(doorX, size * 0.28f)
                lineTo(doorX, size * 0.72f)
                lineTo(doorBack, size * 0.72f)
            }
            canvas.drawPath(doorPath, iconPaint)

            val shaftStartX = if (isEnding) size * 0.72f else size * 0.28f
            val tipX = if (isEnding) size * 0.44f else size * 0.56f
            val headOffset = if (isEnding) 11f else -11f
            canvas.drawLine(shaftStartX, cy, tipX, cy, iconPaint)
            val headPath = Path().apply {
                moveTo(tipX + headOffset, cy - 11f)
                lineTo(tipX, cy)
                lineTo(tipX + headOffset, cy + 11f)
            }
            canvas.drawPath(headPath, iconPaint)
            return bmp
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
            targetTimeMs: Long
        ) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val en = DemoModeHelper.isEnglish(context)
            ensureLivePillNotificationChannel(nm, en)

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
            val hasFutureCountdown = targetTimeMs > nowMs + 15_000L
            val timeoutMs = when {
                isTest -> 2L * 60_000L
                hasFutureCountdown -> ((targetTimeMs + 30L * 60_000L) - nowMs).coerceIn(30L * 60_000L, 90L * 60_000L)
                else -> 45L * 60_000L
            }
            val accentColor = Color.parseColor(if (isEnding) "#EA580C" else "#16A34A")
            val dismissLabel = if (en) "Dismiss" else "Ohita"
            val actionLabel = fullButtonLabel
                .lowercase()
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

            val badgeBitmap = createColoredStampBadgeBitmap(accentColor, isEnding)
            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
                .setSmallIcon(smallIconRes)
                .setLargeIcon(badgeBitmap)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)
                .setSubText(subtitleText)
                .setShortCriticalText(fallbackChipText)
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

            if (hasFutureCountdown) {
                builder
                    .setWhen(targetTimeMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            } else {
                builder.setShowWhen(false)
            }

            nm.notify(notifId, builder.build())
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
            ensureNotificationChannel(nm, DemoModeHelper.isEnglish(context))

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
            targetTimeMs: Long
        ) {
            if (Build.VERSION.SDK_INT >= 36 &&
                isLivePillEnabled(context) &&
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
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                }
            } else {
                try {
                    CalendarSyncHelper.scheduleShiftReminders(appCtx)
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
            targetTimeMs: Long = 0L
        ) {
            if (!canPostNotifications(context)) {
                if (!isTest && rescheduleNext) {
                    rescheduleRemindersAsyncSafe(context)
                }
                return
            }

            val en = DemoModeHelper.isEnglish(context)
            val notifId = when {
                isTest -> NOTIF_ID_REMINDER_TEST
                isEnding -> NOTIF_ID_REMINDER_OUT
                else -> NOTIF_ID_REMINDER_IN
            }
            val fullButtonLabel = if (isTest) {
                if (en) "TEST (NO STAMP)" else "TESTI (EI LEIMAA)"
            } else if (en) {
                if (isEnding) "CLOCK OUT" else "CLOCK IN"
            } else {
                if (isEnding) "LEIMAA ULOS" else "LEIMAA SISÄÄN"
            }
            val shortButtonLabel = if (isTest) {
                if (en) "TEST" else "TESTI"
            } else if (en) {
                if (isEnding) "OUT" else "IN"
            } else {
                if (isEnding) "ULOS" else "SISÄÄN"
            }
            val contentTitle = if (en) {
                if (isEnding) "Shift ends at $timeStr" else "Shift starts at $timeStr"
            } else {
                if (isEnding) "Vuoro päättyy klo $timeStr" else "Vuoro alkaa klo $timeStr"
            }

            val dirTag = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }
            val testSuffix = if (isTest) (if (en) " [Test]" else " [Testi]") else ""
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("last_reminder_sent_ms", System.currentTimeMillis())
                .putString("last_reminder_sent_label", "$dirTag – $shiftTitle$testSuffix")
                .apply()

            val fallbackChipText = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }

            postStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_lock_idle_alarm,
                contentTitle = contentTitle,
                subtitleText = shiftTitle,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs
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

            val en = DemoModeHelper.isEnglish(context)
            val notifId = if (isEnding) NOTIF_ID_FORGOTTEN_GUARD_OUT else NOTIF_ID_FORGOTTEN_GUARD_IN
            val contentTitle = if (en) {
                if (isEnding) "⚠ Forgot to clock out? ($timeStr)" else "⚠ Forgot to clock in? ($timeStr)"
            } else {
                if (isEnding) "⚠ Unohditko leimata ulos? ($timeStr)" else "⚠ Unohditko leimata sisään? ($timeStr)"
            }
            val subtitleText = if (en) {
                if (isEnding) "Still clocked in • $shiftTitle" else "Not clocked in yet • $shiftTitle"
            } else {
                if (isEnding) "Olet yhä leimattuna sisään • $shiftTitle" else "Sisäänleimaus puuttuu • $shiftTitle"
            }
            val fullButtonLabel = if (en) {
                if (isEnding) "CLOCK OUT NOW" else "CLOCK IN NOW"
            } else {
                if (isEnding) "LEIMAA ULOS NYT" else "LEIMAA SISÄÄN NYT"
            }
            val shortButtonLabel = if (en) {
                if (isEnding) "OUT" else "IN"
            } else {
                if (isEnding) "ULOS" else "SISÄÄN"
            }
            val fallbackChipText = if (en) "Stamp!" else "Leimaa!"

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
            val en = DemoModeHelper.isEnglish(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureNotificationChannel(nm, en)

            val summary = CalendarChangeTracker.formatSummary(changes, en)
            val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(it, en) }.toMutableList()
            if (changes.size > 6) {
                shownItems.add(
                    if (en) "...and ${changes.size - 6} more changes" else "...ja ${changes.size - 6} muuta muutosta"
                )
            }
            val detailsLines = shownItems.joinToString("\n")
            val collapsedText = shownItems.firstOrNull()
                ?: if (en) "Tap to edit or undo individual changes" else "Napauta muokataksesi tai peruaksesi yksittäisiä muutoksia"

            // Avaa sovelluksessa suoraan muutosten muokkaus- ja perumisikkunan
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

            // Suora pikatoiminto ilmoituksesta: Peru kaikki muutokset
            val revertAllIntent = Intent(context, InternalReceiver::class.java).apply {
                action = ACTION_REVERT_ALL_CALENDAR_CHANGES
            }
            val revertAllPi = PendingIntent.getBroadcast(
                context,
                NOTIF_ID_CALENDAR_CHANGES + 1,
                revertAllIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle(
                    if (en) "Google Calendar updated ($summary)" else "Google-kalenteria päivitetty ($summary)"
                )
                .setContentText(collapsedText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detailsLines))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(managePi)
                .addAction(android.R.drawable.ic_menu_edit, if (en) "Edit / Undo" else "Muokkaa / Peru", managePi)
                .addAction(android.R.drawable.ic_menu_revert, if (en) "Undo all" else "Peru kaikki", revertAllPi)
                .build()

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
            val trackRequests = prefs.getBoolean("track_requests", true)

            if (!syncCalendar && !shiftReminders && !trackRequests) {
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

        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) {
            if (!canPostNotifications(context)) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureNotificationChannel(nm, DemoModeHelper.isEnglish(context))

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
            val result = NumeronApiClient.fetchRequests(context, "active")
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
                val en = DemoModeHelper.isEnglish(context)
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
                                    if (en) "Request processed: ${item.statusDescription}" else "Toive käsitelty: ${item.statusDescription}",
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
        private const val PREFS_NAME = "NumeronPrefs"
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
        val trackRequests = prefs.getBoolean("track_requests", true)

        if (!syncCalendar && !shiftReminders && !trackRequests) {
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

        val needShifts = syncCalendar || shiftReminders
        val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(appContext) else null

        // Tarkistetaan toiveet ensin: jos uusi lomatoive hyväksyttiin, laajennettu 4 kk haku
        // käynnistyy heti samassa synkronointiajossa.
        if (trackRequests) {
            ShiftReminderReceiver.syncRequestsAndNotify(appContext, baseUrl)
            val nowBulMs = System.currentTimeMillis()
            val lastBulMs = prefs.getLong("last_bg_bulletins_sync_ms", 0L)
            if (lastBulMs <= 0L || (nowBulMs - lastBulMs) >= 12L * 60L * 60L * 1000L) {
                try {
                    val fetchedBuls = NumeronApiClient.fetchBulletins(appContext)
                    if (fetchedBuls != null) {
                        prefs.edit().putLong("last_bg_bulletins_sync_ms", nowBulMs).apply()
                    }
                } catch (_: Exception) {
                }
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
