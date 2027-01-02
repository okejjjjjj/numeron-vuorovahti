package fi.numeron.vuorovahti

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Ilmoituskanavat, muistutus- ja turvavahti-ilmoitukset, Android 16+ Live Updates -kortit
 * sekä kalenteri- ja toiveilmoitukset. Erotettu ShiftReminderReceiver.kt-tiedostosta.
 */
internal object ShiftNotificationHelper {

    private const val CHANNEL_ID = "numeron_vuorovahti_reminders"
    private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"
    private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L
    private const val LIVE_PILL_TICK_REQ_OFFSET = 600
    private const val LIVE_PILL_END_REQ_OFFSET = 650
    private val livePillTickers = ConcurrentHashMap<Int, Job>()
    private val livePillPostLock = Any()
    private val livePillLastPosted = HashMap<Int, Triple<Long, Long, Long>>()
    private val badgeBitmapCache = ConcurrentHashMap<Pair<Int, Boolean>, Bitmap>()

    internal fun ensureNotificationChannel(context: Context, nm: NotificationManager) {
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

    internal fun refreshChannelNames(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannel(context, nm)
        ensureLivePillNotificationChannel(context, nm)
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
        val key = accentColor to isEnding
        badgeBitmapCache[key]?.let { if (!it.isRecycled) return it }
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
        if (badgeBitmapCache.size >= 16) badgeBitmapCache.clear()
        badgeBitmapCache[key] = bmp
        return bmp
    }

    private fun cancelSingleLivePillAlarm(context: Context, reqCode: Int) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_LIVE_PILL_UPDATE
            }
            val pi = PendingIntent.getBroadcast(
                context,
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

    internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {
        livePillTickers.remove(notifId)?.cancel()
        synchronized(livePillPostLock) {
            livePillLastPosted.remove(notifId)
        }
        cancelSingleLivePillAlarm(context, notifId + LIVE_PILL_TICK_REQ_OFFSET)
        cancelSingleLivePillAlarm(context, notifId + LIVE_PILL_END_REQ_OFFSET)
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
        windowStartMs: Long,
        reqCodeOffset: Int = LIVE_PILL_TICK_REQ_OFFSET
    ) {
        try {
            val appCtx = context.applicationContext
            val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(appCtx, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_LIVE_PILL_UPDATE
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
                notifId + reqCodeOffset,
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
    internal fun postLiveUpdateStampNotification(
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
        val dismissIntent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_DISMISS_STAMP_NOTIF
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
        val hasFutureCountdown = hasTargetTime && remainingMs > 2_000L
        val showLiveCountdownInPill = hasFutureCountdown && remainingMs <= LIVE_PILL_COUNTDOWN_WINDOW_MS + 5_000L

        // Estetään AlarmManagerin ja korutiinitickerin rinnakkainen kaksoispäivitys samalla minuuttirajalla
        val postBucket = when {
            showLiveCountdownInPill -> ((remainingMs + 59_999L) / 60_000L).coerceIn(1L, 5L)
            hasFutureCountdown -> -1L
            else -> 0L
        }
        synchronized(livePillPostLock) {
            val prev = livePillLastPosted[notifId]
            if (prev != null &&
                prev.first == targetTimeMs &&
                prev.second == postBucket &&
                (nowMs - prev.third) in 0L..12_000L
            ) {
                return
            }
            livePillLastPosted[notifId] = Triple(targetTimeMs, postBucket, nowMs)
        }
        val defaultWindowStartMs = if (isTest || !hasTargetTime) {
            nowMs
        } else {
            val reminderMins = context.numeronPrefs()
                .getInt(PrefKeys.REMINDER_MINUTES, 15)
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
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.notificationStampAccentHex(isEnding))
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
            val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceIn(1L, 5L)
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
            val appCtx = context.applicationContext
            val nextUpdateMs = if (!showLiveCountdownInPill) {
                // Ennen 5 min lähtölaskentaa pillerin teksti ei muutu: herätään vasta tasan 5 min kohdalla,
                // jottei Android/OxygenOS kurista AlarmManagerin kiintiötä ennenaikaisesti.
                maxOf(nowMs + 10_000L, targetTimeMs - LIVE_PILL_COUNTDOWN_WINDOW_MS)
            } else {
                val curMinsLeft = ((remainingMs + 59_999L) / 60_000L).coerceIn(1L, 5L)
                val boundaryMs = targetTimeMs - (curMinsLeft - 1L) * 60_000L + 250L
                maxOf(nowMs + 5_000L, minOf(boundaryMs, targetTimeMs + 500L))
            }

            scheduleLivePillUpdateAlarm(
                context = appCtx,
                triggerAtMs = nextUpdateMs,
                notifId = notifId,
                smallIconRes = smallIconRes,
                contentTitle = contentTitle,
                subtitleText = subtitleText,
                fullButtonLabel = fullButtonLabel,
                fallbackChipText = fallbackChipText,
                isEnding = isEnding,
                isTest = isTest,
                targetTimeMs = targetTimeMs,
                windowStartMs = effectiveWindowStartMs,
                reqCodeOffset = LIVE_PILL_TICK_REQ_OFFSET
            )

            // Erillinen päättymishetken hälytys varmistaa, että pilleri vaihtuu varmasti
            // "Ulos" / "Sisään" -tilaan vuoron alkaessa/päättyessä vaikka minuuttitikku kuristuisi.
            val endTriggerMs = maxOf(nowMs + 5_000L, targetTimeMs + 500L)
            if (endTriggerMs > nextUpdateMs + 2_000L) {
                scheduleLivePillUpdateAlarm(
                    context = appCtx,
                    triggerAtMs = endTriggerMs,
                    notifId = notifId,
                    smallIconRes = smallIconRes,
                    contentTitle = contentTitle,
                    subtitleText = subtitleText,
                    fullButtonLabel = fullButtonLabel,
                    fallbackChipText = fallbackChipText,
                    isEnding = isEnding,
                    isTest = isTest,
                    targetTimeMs = targetTimeMs,
                    windowStartMs = effectiveWindowStartMs,
                    reqCodeOffset = LIVE_PILL_END_REQ_OFFSET
                )
            } else {
                cancelSingleLivePillAlarm(appCtx, notifId + LIVE_PILL_END_REQ_OFFSET)
            }

            if (showLiveCountdownInPill) {
                // Kevyt prosessinsisäinen korutiinitickeri 5 min ikkunaan: ei kuluta AlarmManager-kiintiötä
                // ja päivittää pillerin heti, kun näyttö on päällä tai herää unesta.
                val tickerJob = AppCoroutines.ioScope.launch(start = CoroutineStart.LAZY) {
                    while (true) {
                        val waitMs = nextUpdateMs - System.currentTimeMillis()
                        if (waitMs <= 0L) break
                        delay(minOf(waitMs, 5_000L))
                    }
                    if (!ShiftReminderReceiver.isLivePillEnabled(appCtx) ||
                        !ShiftReminderReceiver.canPostPromotedNotifications(appCtx)
                    ) {
                        cancelLivePillUpdateAlarm(appCtx, notifId)
                        return@launch
                    }
                    val nmCheck = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val stillActive = try {
                        nmCheck.activeNotifications.any { it.id == notifId }
                    } catch (_: Exception) {
                        false
                    }
                    if (!stillActive) {
                        cancelLivePillUpdateAlarm(appCtx, notifId)
                        return@launch
                    }
                    postLiveUpdateStampNotification(
                        context = appCtx,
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
                }
                livePillTickers.put(notifId, tickerJob)?.cancel()
                tickerJob.start()
            } else {
                livePillTickers.remove(notifId)?.cancel()
            }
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
        val useLivePill = overrideLivePill ?: ShiftReminderReceiver.isLivePillEnabled(context)
        if (Build.VERSION.SDK_INT >= 36 &&
            useLivePill &&
            ShiftReminderReceiver.canPostPromotedNotifications(context)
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

    internal fun rescheduleRemindersAsyncSafe(context: Context) {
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

    internal fun showReminderNotificationInternal(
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
            isTest -> ShiftReminderReceiver.NOTIF_ID_REMINDER_TEST
            isEnding -> ShiftReminderReceiver.NOTIF_ID_REMINDER_OUT
            else -> ShiftReminderReceiver.NOTIF_ID_REMINDER_IN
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
        context.numeronPrefs()
            .edit()
            .putLong(PrefKeys.LAST_REMINDER_SENT_MS, System.currentTimeMillis())
            .putString(PrefKeys.LAST_REMINDER_SENT_LABEL, "$dirTag – $shiftTitle$testSuffix")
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

    internal fun showForgottenStampGuardNotificationInternal(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean
    ) {
        if (!canPostNotifications(context)) return

        val notifId = if (isEnding) ShiftReminderReceiver.NOTIF_ID_FORGOTTEN_GUARD_OUT else ShiftReminderReceiver.NOTIF_ID_FORGOTTEN_GUARD_IN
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

    fun showNewScheduleNotification(
        context: Context,
        newShifts: List<CalendarChangeItem>,
        syncedToCalendar: Boolean
    ) {
        if (newShifts.isEmpty() || !canPostNotifications(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel(context, nm)

        val zone = ZoneId.systemDefault()
        val dates = newShifts.map { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() }
        val minDate = dates.minOrNull() ?: return
        val maxDate = dates.maxOrNull() ?: minDate
        val rangeStr = if (minDate == maxDate) {
            minDate.format(ShiftDomainUtils.FMT_SHORT_DATE)
        } else {
            "${minDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}–${maxDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}"
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("OPEN_SHIFTS_DATE", minDate.toString())
        }
        val openPi = PendingIntent.getActivity(
            context,
            ShiftReminderReceiver.NOTIF_ID_CALENDAR_CHANGES,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val titleText = DemoModeHelper.str(
            context,
            if (syncedToCalendar) R.string.notif_new_schedule_cal_title else R.string.notif_new_schedule_title,
            newShifts.size
        )
        val subText = DemoModeHelper.str(context, R.string.notif_new_schedule_sub, rangeStr)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle(titleText)
            .setContentText(subText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()
        nm.notify(ShiftReminderReceiver.NOTIF_ID_CALENDAR_CHANGES, notif)
    }

    fun showCalendarChangesNotification(
        context: Context,
        changes: List<CalendarChangeItem>,
        autoAcceptedCount: Int = 0
    ) {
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
        if (autoAcceptedCount > 0) {
            shownItems.add(
                DemoModeHelper.str(context, R.string.notif_new_schedule_extra_line, autoAcceptedCount)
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
            ShiftReminderReceiver.NOTIF_ID_CALENDAR_CHANGES,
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
            val revertAllIntent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_REVERT_ALL_CALENDAR_CHANGES
            }
            val revertAllPi = PendingIntent.getBroadcast(
                context,
                ShiftReminderReceiver.NOTIF_ID_CALENDAR_CHANGES + 1,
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

        nm.notify(ShiftReminderReceiver.NOTIF_ID_CALENDAR_CHANGES, notification)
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

    internal fun shouldSendDecemberTaxCardReminderPure(
        today: LocalDate,
        isDemo: Boolean,
        salaryActive: Boolean,
        hasCurrentYearTax: Boolean,
        hasNextYearTax: Boolean,
        lastNotifiedYear: Int
    ): Int? {
        if (isDemo || !salaryActive) return null
        if (today.monthValue != 12 || today.dayOfMonth < 15) return null
        val targetYear = today.year + 1
        if (!hasCurrentYearTax || hasNextYearTax || lastNotifiedYear >= targetYear) return null
        return targetYear
    }

    fun maybeShowDecemberTaxCardReminderNotification(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        val appCtx = context.applicationContext
        val prefs = appCtx.numeronPrefs()
        val isDemo = DemoModeHelper.isDemoEnabled(appCtx)
        val salaryActive = ShiftAllowanceHelper.isSalaryEstimatesActive(appCtx)
        val taxHist = if (salaryActive && !isDemo) ShiftAllowanceHelper.getTaxHistory(appCtx) else emptyList()
        val targetYear = shouldSendDecemberTaxCardReminderPure(
            today = today,
            isDemo = isDemo,
            salaryActive = salaryActive,
            hasCurrentYearTax = taxHist.any { it.effectiveFrom.year == today.year },
            hasNextYearTax = taxHist.any { it.effectiveFrom.year == today.year + 1 },
            lastNotifiedYear = prefs.getInt(PrefKeys.TAX_CARD_REMINDER_NOTIFIED_YEAR, 0)
        ) ?: return false
        if (!canPostNotifications(appCtx)) return false

        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel(appCtx, nm)
        val openIntent = Intent(appCtx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("OPEN_SALARY_SETTINGS", true)
            putExtra("EXPAND_TAX_CARD", true)
        }
        val pi = PendingIntent.getActivity(
            appCtx,
            ShiftReminderReceiver.NOTIF_ID_TAX_CARD_REMINDER,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val titleText = DemoModeHelper.str(appCtx, R.string.notif_tax_card_dec_title, targetYear)
        val bodyText = DemoModeHelper.str(appCtx, R.string.notif_tax_card_dec_body, targetYear)
        val notif = NotificationCompat.Builder(appCtx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(titleText)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(ShiftReminderReceiver.NOTIF_ID_TAX_CARD_REMINDER, notif)
        prefs.edit().putInt(PrefKeys.TAX_CARD_REMINDER_NOTIFIED_YEAR, targetYear).apply()
        return true
    }
}
