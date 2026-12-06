#!/usr/bin/env python3
# Numeron Vuorovahti - Live Update -pillerin uusi kuvake, 5 min juokseva laskuri & etenemispalkki (patch.py)
#
# 1. Uudet suuntakohtaiset kuvakkeet (24dp monochrome vector):
#    - res/drawable/ic_notif_stamp_in.xml (sisäänleimaus)
#    - res/drawable/ic_notif_stamp_out.xml (ulosleimaus)
# 2. Juokseva alaspäinlaskuri pilleriin (<= 5 min leimaushetkeen):
#    - Yli 5 min ennen leimaushetkeä pillerissä näkyy lyhyt teksti ("Sisään" / "Ulos")
#    - 5 min ennen vuoron alkua/loppua pilleri vaihtuu automaattisesti juoksevaan alaspäinlaskuriin
#    - Leimaushetkellä pilleri vaihtuu takaisin lyhyeen tekstiin (ei laske miinukselle)
# 3. Etenemispalkki leimaushetkeen (Android 16 Notification.ProgressStyle):
#    - Näyttää värillisen etenemispalkin muistutuksen alusta vuoron alkuun/loppuun ja päivittää
#      etenemisen automaattisesti ACTION_LIVE_PILL_UPDATE-ajastimella (peruuntuu heti kuittauksesta/leimauksesta)
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path

IC_NOTIF_STAMP_IN_XML = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="24dp"\n    android:height="24dp"\n    android:viewportWidth="24"\n    android:viewportHeight="24">\n    <path\n        android:fillColor="#FFFFFF"\n        android:pathData="M11,7L9.6,8.4l2.6,2.6H2v2h10.2l-2.6,2.6L11,17l5,-5L11,7zM20,19h-8v2h8c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2h-8v2h8V19z" />\n</vector>\n'
IC_NOTIF_STAMP_OUT_XML = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="24dp"\n    android:height="24dp"\n    android:viewportWidth="24"\n    android:viewportHeight="24">\n    <path\n        android:fillColor="#FFFFFF"\n        android:pathData="M17,7l-1.41,1.41L18.17,11H8v2h10.17l-2.58,2.58L17,17l5,-5L17,7zM4,5h8V3H4C2.9,3 2,3.9 2,5v14c0,1.1 0.9,2 2,2h8v-2H4V5z" />\n</vector>\n'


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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, existing_nl = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
        nl = existing_nl
    path.parent.mkdir(parents=True, exist_ok=True)
    write_text_keep_nl(path, content, nl)
    return True


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Dismiss handler: also cancel pending live pill update alarm + handle ACTION_LIVE_PILL_UPDATE
    old_dismiss = """            if (action == ACTION_DISMISS_STAMP_NOTIF) {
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
            }"""

    new_dismiss = """            if (action == ACTION_DISMISS_STAMP_NOTIF) {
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
                if (nid <= 0 || !isLivePillEnabled(appCtx) || !canPostPromotedNotifications(appCtx)) return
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
            }"""

    if "ACTION_LIVE_PILL_UPDATE" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    # 2. Companion constants
    old_const = '        const val ACTION_DISMISS_STAMP_NOTIF = "fi.numeron.vuorovahti.ACTION_DISMISS_STAMP_NOTIF"'
    new_const = (
        '        const val ACTION_DISMISS_STAMP_NOTIF = "fi.numeron.vuorovahti.ACTION_DISMISS_STAMP_NOTIF"\n'
        '        const val ACTION_LIVE_PILL_UPDATE = "fi.numeron.vuorovahti.ACTION_LIVE_PILL_UPDATE"\n'
        "        private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L"
    )
    if "LIVE_PILL_COUNTDOWN_WINDOW_MS" not in text and old_const in text:
        text = text.replace(old_const, new_const, 1)

    # 3. Cancel pending live pill update alarms in cancelActiveStampNotifications
    old_cancel = """                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
            } catch (_: Exception) {
            }
        }"""
    new_cancel = """                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_IN)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_OUT)
                cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_TEST)
            } catch (_: Exception) {
            }
        }"""
    if "cancelLivePillUpdateAlarm(context.applicationContext, NOTIF_ID_REMINDER_IN)" not in text and old_cancel in text:
        text = text.replace(old_cancel, new_cancel, 1)

    # 4. Replace postLiveUpdateStampNotification with 5-min countdown + ProgressStyle + update alarm helpers
    old_live_fn = """        @RequiresApi(36)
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
            val dismissLabel = DemoModeHelper.str(context, R.string.ui_b288f13a)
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
        }"""

    new_live_fn = """        private fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {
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
                if (CalendarSyncHelper.canScheduleExactAlarms(appCtx)) {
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
            val hasTargetTime = targetTimeMs > 0L
            val remainingMs = targetTimeMs - nowMs
            val hasFutureCountdown = hasTargetTime && remainingMs > 15_000L
            val showLiveCountdownInPill = hasFutureCountdown && remainingMs <= LIVE_PILL_COUNTDOWN_WINDOW_MS
            val effectiveWindowStartMs = if (windowStartMs in 1L until targetTimeMs) windowStartMs else nowMs

            val timeoutMs = when {
                isTest && hasFutureCountdown -> (remainingMs + 60_000L).coerceIn(2L * 60_000L, 15L * 60_000L)
                isTest -> 2L * 60_000L
                hasFutureCountdown -> ((targetTimeMs + 30L * 60_000L) - nowMs).coerceIn(30L * 60_000L, 90L * 60_000L)
                else -> 45L * 60_000L
            }
            val accentColor = Color.parseColor(if (isEnding) "#EA580C" else "#16A34A")
            val dismissLabel = DemoModeHelper.str(context, R.string.ui_b288f13a)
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
                // Viimeisen 5 minuutin aikana jätetään setShortCriticalText pois,
                // jolloin pillerissä näkyy suoraan juokseva alaspäinlaskuri.
                builder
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
                    triggerAtMs = maxOf(nowMs + 15_000L, nextUpdateMs),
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
        }"""

    if "Notification.ProgressStyle()" not in text and old_live_fn in text:
        text = text.replace(old_live_fn, new_live_fn, 1)

    # 5. Use new directional stamp icons instead of stock ic_lock_idle_alarm
    old_icon_arg = "                smallIconRes = android.R.drawable.ic_lock_idle_alarm,"
    new_icon_arg = "                smallIconRes = if (isEnding) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in,"
    if old_icon_arg in text:
        text = text.replace(old_icon_arg, new_icon_arg, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: uudet kuvakkeet, 5 min juokseva laskuri & ProgressStyle-etenemispalkki")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, xml in [
        ("app/src/main/res/drawable/ic_notif_stamp_in.xml", IC_NOTIF_STAMP_IN_XML),
        ("app/src/main/res/drawable/ic_notif_stamp_out.xml", IC_NOTIF_STAMP_OUT_XML),
    ]:
        p = root / rel
        if write_if_changed(p, xml):
            print(f"  [LUOTU/PÄIVITETTY] {rel}")
            changed += 1
        else:
            print(f"  [OK - jo ajantasalla] {rel}")

    srr = root / "app/src/main/java/fi/numeron/vuorovahti/ShiftReminderReceiver.kt"
    if not srr.exists():
        print("[VIRHE] ShiftReminderReceiver.kt ei löytynyt.")
        return 1
    if patch_shift_reminder_receiver(srr):
        changed += 1

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
