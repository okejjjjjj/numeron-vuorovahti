#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Live-pilleri suoraan yläpalkkiin (patch_live_pill_direct.py):
- ShiftReminderReceiver.kt:
  * Luo Live-lähtölaskentapillerille oman IMPORTANCE_DEFAULT -ilmoituskanavan
    ("numeron_vuorovahti_live_pill"), jotta Android 16 / OxygenOS 16 sijoittaa pillerin
    suoraan yläpalkkiin ilman isoa ponnahduskorttia (heads-up)
  * Lisää setOnlyAlertOnce(true) ja setSubText(subtitleText), jotta vuoron tiedot näkyvät
    kortissa myös lähtölaskennan aikana
  * Yhtenäistää Live-kortin toimintopainikkeiden kirjainkoon (esim. "Leimaa sisään" / "Ohita")
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedoston muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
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


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää CHANNEL_ID_LIVE_PILL -vakio
    old_channel_const = '        private const val CHANNEL_ID = "numeron_vuorovahti_reminders"'
    new_channel_const = (
        '        private const val CHANNEL_ID = "numeron_vuorovahti_reminders"\n'
        '        private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"'
    )
    text = replace_once(text, old_channel_const, new_channel_const, "ShiftReminderReceiver: CHANNEL_ID_LIVE_PILL-vakio")

    # 2. Lisää ensureLivePillNotificationChannel() (IMPORTANCE_DEFAULT -> suoraan pilleriin ilman heads-up-korttia)
    old_ensure_ch = """        private fun ensureNotificationChannel(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Työvuoro- ja kalenteri-ilmoitukset",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }"""

    new_ensure_ch = """        private fun ensureNotificationChannel(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Työvuoro- ja kalenteri-ilmoitukset",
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
        }"""

    text = replace_once(text, old_ensure_ch, new_ensure_ch, "ShiftReminderReceiver: IMPORTANCE_DEFAULT Live-kanava")

    # 3. Päivitä postLiveUpdateStampNotification käyttämään Live-kanavaa, subTextiä ja yhtenäistä kirjainkokoa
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
                .addAction(Notification.Action.Builder(null, dismissLabel, dismissPi).build())"""

    new_live_fn = """        @RequiresApi(36)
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

            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
                .setSmallIcon(smallIconRes)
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
                .addAction(Notification.Action.Builder(null, dismissLabel, dismissPi).build())"""

    text = replace_once(text, old_live_fn, new_live_fn, "ShiftReminderReceiver.postLiveUpdateStampNotification: suoraan pilleriin + subText + kirjainkoko")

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

    srr_path = find_file("ShiftReminderReceiver.kt")
    if srr_path is None:
        print("[VIRHE] ShiftReminderReceiver.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {srr_path}")
    srr_changed = patch_shift_reminder_receiver(srr_path)
    if srr_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=srr_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
