#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Android 16+ Live Updates -lähtölaskentapilleri (patch_live_stamp_pill.py):
- app/src/main/AndroidManifest.xml:
  * Lisää android.permission.POST_PROMOTED_NOTIFICATIONS -luvan
- ShiftReminderReceiver.kt:
  * Lisää Android 16+ (API 36) Live Updates -lähtölaskentapillerin (Notification.Builder +
    android.requestPromotedOngoing + setOngoing(true) + setUsesChronometer(true) +
    setChronometerCountDown(true) + setWhen(targetTimeMs)), turvavahdille lyhyen
    setShortCriticalText()-pilleritekstin ja automaattisen setTimeoutAfter()-aikakatkaisun
  * Lisää Ohita/Dismiss-toiminnon (ACTION_DISMISS_STAMP_NOTIF) ja cancelActiveStampNotifications()-
    apufunktion aktiivisten leimauspillerien siivoamiseen
  * Android <= 15 ja pois kytketty asetus jatkavat nykyisellä mukautetulla RemoteViews-ilmoituksella
- CalendarSyncHelper.kt:
  * Välittää targetTimeMs-ajan (current.startMs / current.endMs) välittömiin muistutusilmoituksiin
- QuickStampActivity.kt & NativeStampView.kt:
  * Poistaa aktiiviset leimauspillerit heti onnistuneen leimauksen tai AlreadyInDirection-tilan jälkeen
- SettingsDialogHelper.kt:
  * Lisää Android 16+:lle asetuksiin "Yläpalkin lähtölaskentapilleri" -vivun (Ilmoitukset) sekä
    "Yläpalkin Live-ilmoitukset" -lupatilan ja oikopolun järjestelmäasetuksiin (Yleiset)
- MainActivity.kt:
  * Välittää testi-ilmoitukselle 30 min lähtölaskenta-ajan (targetTimeMs), jotta pilleriä voi testata heti
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app/src/main") / filename,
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
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_manifest(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    perm_line = '    <uses-permission android:name="android.permission.POST_PROMOTED_NOTIFICATIONS" />'
    if "android.permission.POST_PROMOTED_NOTIFICATIONS" in text:
        print("  [OK - jo sovellettu] AndroidManifest: POST_PROMOTED_NOTIFICATIONS")
        return False

    # Lisää viimeisen uses-permission -rivin jälkeen tai juuri ennen <application -elementtiä
    perm_matches = list(re.finditer(r'^[ \t]*<uses-permission\b[^>]*/>\s*$', text, flags=re.M))
    if perm_matches:
        insert_pos = perm_matches[-1].end()
        new_text = text[:insert_pos] + "\n" + perm_line + text[insert_pos:]
    elif "<application" in text:
        idx = text.index("<application")
        new_text = text[:idx] + perm_line + "\n\n    " + text[idx:].lstrip(" ")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] AndroidManifest: POST_PROMOTED_NOTIFICATIONS")
        return False

    write_text_keep_nl(path, new_text, nl)
    print("  [PÄIVITETTY] AndroidManifest: lisätty POST_PROMOTED_NOTIFICATIONS")
    return True


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Tarvittavat importit
    old_imports = """import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat"""

    new_imports = """import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat"""

    text = replace_once(text, old_imports, new_imports, "ShiftReminderReceiver: importit")

    # 2. InternalReceiver: ACTION_DISMISS_STAMP_NOTIF + targetTimeMs välitys
    old_internal_head = """        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action

            if (action == ACTION_REVERT_ALL_CALENDAR_CHANGES) {"""

    new_internal_head = """        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action

            if (action == ACTION_DISMISS_STAMP_NOTIF) {
                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid > 0) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(nid)
                }
                return
            }

            if (action == ACTION_REVERT_ALL_CALENDAR_CHANGES) {"""

    text = replace_once(text, old_internal_head, new_internal_head, "ShiftReminderReceiver.InternalReceiver: ACTION_DISMISS_STAMP_NOTIF")

    old_call_internal = """            showReminderNotificationInternal(context, title, timeStr, isEnding)"""
    new_call_internal = """            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            showReminderNotificationInternal(context, title, timeStr, isEnding, targetTimeMs = targetTimeMs)"""
    text = replace_once(text, old_call_internal, new_call_internal, "ShiftReminderReceiver.InternalReceiver: targetTimeMs välitys")

    # 3. showReminderNotification-metodin allekirjoitus (+ valinnainen targetTimeMs)
    old_pub_show = """    fun showReminderNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean,
        isTest: Boolean = false,
        rescheduleNext: Boolean = true
    ) {
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext)
    }"""

    new_pub_show = """    fun showReminderNotification(
        context: Context,
        shiftTitle: String,
        timeStr: String,
        isEnding: Boolean,
        isTest: Boolean = false,
        rescheduleNext: Boolean = true,
        targetTimeMs: Long = 0L
    ) {
        showReminderNotificationInternal(context, shiftTitle, timeStr, isEnding, isTest, rescheduleNext, targetTimeMs)
    }"""

    text = replace_once(text, old_pub_show, new_pub_show, "ShiftReminderReceiver.showReminderNotification: targetTimeMs-parametri")

    # 4. Companion-vakiot + Live Updates -lähtölaskentapilleri + peruutusfunktio
    old_companion_block = """        const val ACTION_SHIFT_REMINDER = "fi.numeron.vuorovahti.ACTION_SHIFT_REMINDER"
        const val ACTION_FORGOTTEN_STAMP_CHECK = "fi.numeron.vuorovahti.ACTION_FORGOTTEN_STAMP_CHECK"
        const val ACTION_REVERT_ALL_CALENDAR_CHANGES = "fi.numeron.vuorovahti.ACTION_REVERT_ALL_CALENDAR_CHANGES"
        const val NOTIF_ID_FORGOTTEN_GUARD_IN = 3001
        const val NOTIF_ID_FORGOTTEN_GUARD_OUT = 3002
        const val NOTIF_ID_CALENDAR_CHANGES = 4001

        private fun ensureNotificationChannel(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Työvuoro- ja kalenteri-ilmoitukset",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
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
            ensureNotificationChannel(nm)

            val btnBgRes = if (isEnding) R.drawable.bg_notif_btn_out else R.drawable.bg_notif_btn_in
            val stampIntent = Intent(context, QuickStampActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("AUTO_STAMP", true)
                putExtra("IS_ENDING", isEnding)
                putExtra("IS_TEST", isTest)
                putExtra("NOTIF_ID", notifId)
            }
            val stampPi = PendingIntent.getActivity(
                context,
                notifId,
                stampIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                notifId + 10,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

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

        private fun showReminderNotificationInternal(
            context: Context,
            shiftTitle: String,
            timeStr: String,
            isEnding: Boolean,
            isTest: Boolean = false,
            rescheduleNext: Boolean = true
        ) {
            if (!canPostNotifications(context)) {
                if (!isTest && rescheduleNext) {
                    CalendarSyncHelper.scheduleShiftReminders(context)
                }
                return
            }

            val en = DemoModeHelper.isEnglish(context)
            val notifId = when {
                isTest -> 2999
                isEnding -> 2002
                else -> 1001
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

            if (!isTest && rescheduleNext) {
                CalendarSyncHelper.scheduleShiftReminders(context)
            }

            postCustomStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_lock_idle_alarm,
                contentTitle = contentTitle,
                subtitleText = shiftTitle,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                isEnding = isEnding,
                isTest = isTest
            )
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

            postCustomStampNotification(
                context = context,
                notifId = notifId,
                smallIconRes = android.R.drawable.ic_dialog_alert,
                contentTitle = contentTitle,
                subtitleText = subtitleText,
                shortButtonLabel = shortButtonLabel,
                fullButtonLabel = fullButtonLabel,
                isEnding = isEnding,
                isTest = false
            )
        }"""

    new_companion_block = """        const val PREF_LIVE_PILL_ENABLED = "live_stamp_pill_enabled"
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

        private fun ensureNotificationChannel(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Työvuoro- ja kalenteri-ilmoitukset",
                    NotificationManager.IMPORTANCE_HIGH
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
            ensureNotificationChannel(nm)

            val en = DemoModeHelper.isEnglish(context)
            val stampPi = createStampPendingIntent(context, notifId, isEnding, isTest)
            val openAppPi = createOpenAppPendingIntent(context, notifId)
            val dismissIntent = Intent(context, InternalReceiver::class.java).apply {
                action = ACTION_DISMISS_STAMP_NOTIF
                putExtra("NOTIF_ID", notifId)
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

            val builder = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIconRes)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setColor(accentColor)
                .setOngoing(true)
                .setAutoCancel(true)
                .setContentIntent(openAppPi)
                .setTimeoutAfter(timeoutMs)
                .addExtras(Bundle().apply {
                    putBoolean("android.requestPromotedOngoing", true)
                })
                .addAction(Notification.Action.Builder(null, fullButtonLabel, stampPi).build())
                .addAction(Notification.Action.Builder(null, dismissLabel, dismissPi).build())

            if (hasFutureCountdown) {
                builder
                    .setWhen(targetTimeMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            } else {
                builder
                    .setShowWhen(false)
                    .setShortCriticalText(fallbackChipText)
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
            ensureNotificationChannel(nm)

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
                    CalendarSyncHelper.scheduleShiftReminders(context)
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

            if (!isTest && rescheduleNext) {
                CalendarSyncHelper.scheduleShiftReminders(context)
            }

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
        }"""

    text = replace_once(text, old_companion_block, new_companion_block, "ShiftReminderReceiver: Android 16+ Live Updates -lähtölaskentapilleri")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_start_call = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false
                            )"""
    new_start_call = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false,
                                targetTimeMs = current.startMs
                            )"""
    text = replace_once(text, old_start_call, new_start_call, "CalendarSyncHelper: sisäänleimauksen targetTimeMs")

    old_end_call = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false
                            )"""
    new_end_call = """                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false,
                                targetTimeMs = current.endMs
                            )"""
    text = replace_once(text, old_end_call, new_end_call, "CalendarSyncHelper: ulosleimauksen targetTimeMs")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_direct = """                is StampSubmitResult.Success -> {
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                        subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = 1150L
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    showFinalState("""

    new_direct = """                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                        subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = 1150L
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    showFinalState("""
    text = replace_once(text, old_direct, new_direct, "QuickStampActivity: pillerin poisto suorassa pikaleimauksessa")

    old_demo = """                ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                QuickStampTileService.requestTileUpdate(this@QuickStampActivity)

                showFinalState(
                    title = if (en) "Demo stamp confirmed" else "Demoleimaus vahvistettu","""
    new_demo = """                ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                QuickStampTileService.requestTileUpdate(this@QuickStampActivity)

                showFinalState(
                    title = if (en) "Demo stamp confirmed" else "Demoleimaus vahvistettu","""
    text = replace_once(text, old_demo, new_demo, "QuickStampActivity: pillerin poisto demopikaleimauksessa")

    old_wv = """                    CookieManager.getInstance().flush()
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)"""
    new_wv = """                    CookieManager.getInstance().flush()
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)"""
    text = replace_once(text, old_wv, new_wv, "QuickStampActivity: pillerin poisto WebView-varapolussa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_auto_demo = """            if (wantIn != currentlyIn) {
                recordDemoStamp(wantIn)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)"""
    new_auto_demo = """            if (wantIn != currentlyIn) {
                recordDemoStamp(wantIn)
                ShiftReminderReceiver.cancelActiveStampNotifications(context)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)"""
    text = replace_once(text, old_auto_demo, new_auto_demo, "NativeStampView: pillerin poisto auto-demoleimauksessa")

    old_auto_live = """                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                    postDelayed(onFinished, 1200L)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    Toast.makeText("""
    new_auto_live = """                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                    postDelayed(onFinished, 1200L)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    Toast.makeText("""
    text = replace_once(text, old_auto_live, new_auto_live, "NativeStampView: pillerin poisto automaattileimauksessa")

    old_manual_demo = """            recordDemoStamp(wantIn)
            editComment.setText("")
            ShiftWidgetProvider.updateAllWidgets(context)
            QuickStampTileService.requestTileUpdate(context)"""
    new_manual_demo = """            recordDemoStamp(wantIn)
            editComment.setText("")
            ShiftReminderReceiver.cancelActiveStampNotifications(context)
            ShiftWidgetProvider.updateAllWidgets(context)
            QuickStampTileService.requestTileUpdate(context)"""
    text = replace_once(text, old_manual_demo, new_manual_demo, "NativeStampView: pillerin poisto manuaalisessa demoleimauksessa")

    old_manual_live = """                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    loadState(forceNetwork = true, fromSwipe = false)"""
    new_manual_live = """                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    loadState(forceNetwork = true, fromSwipe = false)"""
    text = replace_once(text, old_manual_live, new_manual_live, "NativeStampView: pillerin poisto manuaalisessa leimauksessa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää openLiveUpdatesSettings()-apufunktio
    old_open_notif = """        fun openNotificationSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(notifIntent)) {
                launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }"""

    new_open_notif = """        fun openNotificationSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(notifIntent)) {
                launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }

        fun openLiveUpdatesSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            val liveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                data = pkgUri
            }
            if (!launchSystemSettingsIntent(liveIntent)) {
                val fallbackLiveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                if (!launchSystemSettingsIntent(fallbackLiveIntent)) {
                    openNotificationSettings()
                }
            }
        }"""

    text = replace_once(text, old_open_notif, new_open_notif, "SettingsDialogHelper: openLiveUpdatesSettings()-apufunktio")

    # 2. Lisää Live-ilmoitusten lupatilarivi Yleiset -> Tila ja aikataulut -korttiin (Android 16+)
    old_notif_row = """        val (notifPermValueTv, notifPermSubTv) = addStatusRow(
            statusCard,
            if (en) "Notification permission" else "Ilmoitusten tila",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openNotificationSettings() }"""

    new_notif_row = """        val (notifPermValueTv, notifPermSubTv) = addStatusRow(
            statusCard,
            if (en) "Notification permission" else "Ilmoitusten tila",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openNotificationSettings() }

        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {
            addStatusRow(
                statusCard,
                if (en) "Live Updates pill (status bar)" else "Yläpalkin Live-ilmoitukset",
                "",
                ""
            ).also {
                statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openLiveUpdatesSettings() }
            }
        } else {
            null
        }"""

    text = replace_once(text, old_notif_row, new_notif_row, "SettingsDialogHelper: Live-ilmoitusten tilarivi")

    # 3. Lisää asetusvipu Ilmoitukset-välilehdelle (Android 16+)
    old_after_reminder = """        reminderDetailsContainer.addView(editReminder)
        actionCard.addView(reminderDetailsContainer)"""

    new_after_reminder = """        reminderDetailsContainer.addView(editReminder)
        actionCard.addView(reminderDetailsContainer)

        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            createToggleRow(
                parent = actionCard,
                title = if (en) "Status bar countdown pill" else "Yläpalkin lähtölaskentapilleri",
                subtitle = if (en) "Shows live countdown to shift start/end in Android 16 Live Alerts" else "Näyttää vuoron lähtölaskennan yläpalkin Live-pillerinä (Android 16+)",
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }"""

    text = replace_once(text, old_after_reminder, new_after_reminder, "SettingsDialogHelper: Live-pillerin asetusvipu")

    # 4. Tallenna asetusvipu btnSave-käsittelijässä
    old_save_tail = """                .putInt("color_night_rgb", selectedNightRgb)
                .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                .apply()"""

    new_save_tail = """                .putInt("color_night_rgb", selectedNightRgb)
                .also { if (switchLivePill != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked) }
                .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                .apply()"""

    text = replace_once(text, old_save_tail, new_save_tail, "SettingsDialogHelper: PREF_LIVE_PILL_ENABLED tallennus")

    # 5. Päivitä Live-ilmoitusten tila refreshSystemPermissionStates()-funktiossa
    old_refresh_tail = """                notifPermSubTv.text = if (en) "Required for shift and calendar alerts" else "Vaaditaan leimaus- ja kalenteri-ilmoituksiin"
                notifPermSubTv.visibility = View.VISIBLE
            }
        }"""

    new_refresh_tail = """                notifPermSubTv.text = if (en) "Required for shift and calendar alerts" else "Vaaditaan leimaus- ja kalenteri-ilmoituksiin"
                notifPermSubTv.visibility = View.VISIBLE
            }

            if (livePillStatusPair != null) {
                val (liveValTv, liveSubTv) = livePillStatusPair
                val liveAllowed = ShiftReminderReceiver.canPostPromotedNotifications(context)
                if (liveAllowed) {
                    liveValTv.text = if (en) "Allowed (countdown pill active)" else "Käytössä (lähtölaskentapilleri)"
                    liveValTv.setTextColor(posTextColor)
                    liveSubTv.text = if (en) "Tap to open Live Updates settings" else "Napauta avataksesi Live-ilmoitusasetukset"
                    liveSubTv.visibility = View.VISIBLE
                } else {
                    liveValTv.text = if (en) "Disabled – tap to enable" else "Ei sallittu – napauta ottaaksesi käyttöön"
                    liveValTv.setTextColor(warnIconColor)
                    liveSubTv.text = if (en) "Shows shift countdown in the status bar pill" else "Näyttää vuoron lähtölaskennan yläpalkin pillerissä"
                    liveSubTv.visibility = View.VISIBLE
                }
            }
        }"""

    text = replace_once(text, old_refresh_tail, new_refresh_tail, "SettingsDialogHelper: refreshSystemPermissionStates Live-tila")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_test_notif = """        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = if (en) "Morning Shift (Test notification)" else "Aamuvuoro (Testi-ilmoitus)",
            timeStr = timeStr,
            isEnding = false,
            isTest = true
        )"""

    new_test_notif = """        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = if (en) "Morning Shift (Test notification)" else "Aamuvuoro (Testi-ilmoitus)",
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + 30L * 60_000L
        )"""

    text = replace_once(text, old_test_notif, new_test_notif, "MainActivity.triggerTestReminderNotification: 30 min lähtölaskenta")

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
    missing = 0

    targets = [
        ("AndroidManifest.xml", patch_manifest),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("MainActivity.kt", patch_main_activity),
    ]

    for filename, fn in targets:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
