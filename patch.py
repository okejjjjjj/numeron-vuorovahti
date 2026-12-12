#!/usr/bin/env python3
# Numeron Vuorovahti - Käännösvirheen (YearlyReportExportHelper) ja Live-pillerin jumiutumisen korjaus (patch.py)
#
# 1. YearlyReportExportHelper.kt: korvaa puuttuvan `mutedPaint`-viittauksen olemassa olevalla
#    `kpiSubPaint`-siveltimellä (OmaVero-tiivistelmärivi PDF-viennissä).
# 2. ShiftNotificationHelper.kt: korjaa Android 16 / OxygenOS Live Updates -pillerin jumiutumisen
#    vanhaan minuuttilukemaan (esim. "4 min" vuoron päätyttyä):
#    - Poistaa turhat 2 min välein laukeavat hälytykset ennen 5 min lähtölaskentaa (säästää
#      AlarmManagerin / OxygenOS:n virransäästörajoitusta).
#    - Tahdistaa päivitykset täsmällisiin minuuttirajoihin `targetTimeMs`-ajan suhteen ja lisää
#      5 s toleranssin 5 min ikkunan aloitukseen.
#    - Lisää 5 min ikkunaan kevyen prosessinsisäisen korutiiniajastimen (nolla wakelockia unessa,
#      päivittää pillerin välittömästi näytön herätessä tai ollessa päällä) sekä erillisen
#      päättymishälytyksen (`notifId + 650`) tasan `targetTimeMs`-hetkelle, jotta pilleri
#      vaihtuu varmasti tilaan "Ulos" / "Sisään" eikä jää koskaan minuuttilukuun.
#
# Huom: app/build.gradle.kts-versioita ja .github/workflows/build.yml-tiedostoa EI muuteta!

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


def patch_yearly_export_paint(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ellipsize(taxLinePdf, kpiSubPaint, contentW - 28f)" in text:
        print("  [OK - jo sovellettu] YearlyReportExportHelper.kt")
        return False

    old_bug = """                        canvas.drawText(
                            ellipsize(taxLinePdf, mutedPaint, contentW - 28f),
                            margin + 14f,
                            cyRow + 34f,
                            mutedPaint
                        )"""
    new_fix = """                        canvas.drawText(
                            ellipsize(taxLinePdf, kpiSubPaint, contentW - 28f),
                            margin + 14f,
                            cyRow + 34f,
                            kpiSubPaint
                        )"""
    if old_bug in text:
        text = text.replace(old_bug, new_fix, 1)
    elif "mutedPaint" in text:
        text = text.replace("mutedPaint", "kpiSubPaint")
    else:
        print("  [OK - ei korjattavaa] YearlyReportExportHelper.kt")
        return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportExportHelper.kt")
        return True
    return False


def patch_live_pill_updates(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private val livePillTickers = ConcurrentHashMap<Int, Job>()" in text:
        print("  [OK - jo sovellettu] ShiftNotificationHelper.kt")
        return False

    # 1. Lisää tarvittavat importit
    imp_anchor = "import androidx.core.content.ContextCompat\n"
    if imp_anchor not in text:
        print("  [VIRHE] import-ankkuri puuttuu: ShiftNotificationHelper.kt")
        return False
    add_imps = []
    for imp in [
        "import java.util.concurrent.ConcurrentHashMap",
        "import kotlinx.coroutines.Job",
        "import kotlinx.coroutines.delay",
    ]:
        if imp not in text:
            add_imps.append(imp + "\n")
    if add_imps:
        text = text.replace(imp_anchor, imp_anchor + "".join(add_imps), 1)

    # 2. Lisää livePillTickers-kartta ja päättymishälytyksen offset
    const_anchor = "    private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L\n"
    if const_anchor not in text:
        print("  [VIRHE] LIVE_PILL_COUNTDOWN_WINDOW_MS puuttuu: ShiftNotificationHelper.kt")
        return False
    text = text.replace(
        const_anchor,
        const_anchor
        + "    private const val LIVE_PILL_TICK_REQ_OFFSET = 600\n"
        + "    private const val LIVE_PILL_END_REQ_OFFSET = 650\n"
        + "    private val livePillTickers = ConcurrentHashMap<Int, Job>()\n",
        1,
    )

    # 3. Korvaa cancelLivePillUpdateAlarm & scheduleLivePillUpdateAlarm (peruuttaa molemmat hälytykset + tickerin)
    old_cancel_sched = """    internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_LIVE_PILL_UPDATE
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
    }"""

    new_cancel_sched = """    private fun cancelSingleLivePillAlarm(context: Context, reqCode: Int) {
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
    }"""

    if old_cancel_sched not in text:
        print("  [VIRHE] cancel/scheduleLivePillUpdateAlarm-ankkuri puuttuu: ShiftNotificationHelper.kt")
        return False
    text = text.replace(old_cancel_sched, new_cancel_sched, 1)

    # 4. Korjaa 5 min ikkunan rajat ja minuuttilaskenta
    old_window = """        val hasFutureCountdown = hasTargetTime && remainingMs > 30_000L
        val showLiveCountdownInPill = hasFutureCountdown && remainingMs <= LIVE_PILL_COUNTDOWN_WINDOW_MS"""
    new_window = """        val hasFutureCountdown = hasTargetTime && remainingMs > 15_000L
        val showLiveCountdownInPill = hasFutureCountdown && remainingMs <= LIVE_PILL_COUNTDOWN_WINDOW_MS + 5_000L"""
    if old_window not in text:
        print("  [VIRHE] hasFutureCountdown-ankkuri puuttuu: ShiftNotificationHelper.kt")
        return False
    text = text.replace(old_window, new_window, 1)

    old_mins = "            val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)"
    new_mins = "            val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceIn(1L, 5L)"
    if old_mins not in text:
        print("  [VIRHE] minsLeft-ankkuri puuttuu: ShiftNotificationHelper.kt")
        return False
    text = text.replace(old_mins, new_mins, 1)

    # 5. Korvaa päivityksen uudelleenajastus (ei turhia 2 min hälytyksiä ennen 5 min ikkunaa,
    #    täsmällinen minuuttiraja + erillinen päättymishälytys + korutiinitickeri 5 min ikkunassa)
    old_resched = """        if (hasFutureCountdown) {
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
        }"""

    new_resched = """        if (hasFutureCountdown) {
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
                val tickerJob = AppCoroutines.launchIo {
                    while (true) {
                        val waitMs = nextUpdateMs - System.currentTimeMillis()
                        if (waitMs <= 0L) break
                        delay(minOf(waitMs, 5_000L))
                    }
                    if (!ShiftReminderReceiver.isLivePillEnabled(appCtx) ||
                        !ShiftReminderReceiver.canPostPromotedNotifications(appCtx)
                    ) {
                        cancelLivePillUpdateAlarm(appCtx, notifId)
                        return@launchIo
                    }
                    val nmCheck = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val stillActive = try {
                        nmCheck.activeNotifications.any { it.id == notifId }
                    } catch (_: Exception) {
                        false
                    }
                    if (!stillActive) {
                        cancelLivePillUpdateAlarm(appCtx, notifId)
                        return@launchIo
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
            } else {
                livePillTickers.remove(notifId)?.cancel()
            }
        } else {
            cancelLivePillUpdateAlarm(context, notifId)
        }"""

    if old_resched not in text:
        print("  [VIRHE] hasFutureCountdown-reschedule-ankkuri puuttuu: ShiftNotificationHelper.kt")
        return False
    text = text.replace(old_resched, new_resched, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftNotificationHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("YearlyReportExportHelper.kt", patch_yearly_export_paint),
        ("ShiftNotificationHelper.kt", patch_live_pill_updates),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
