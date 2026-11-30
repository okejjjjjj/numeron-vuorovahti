#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Live-pillerin värit, tekstin katkaisukorjaus ja testi-ilmoituksen aika:
- ShiftReminderReceiver.kt:
  * Lisää värillisen pyöreän largeIcon-merkin (vihreä #16A34A sisäänleimaukselle, oranssi #EA580C ulosleimaukselle)
    Android 16+ Live Alerts -korttiin (monokromaattisen järjestelmäikonin sijaan)
  * Asettaa lyhyen setShortCriticalText()-tekstin ("Sisään"/"Ulos", EN "In"/"Out") aina mukaan,
    jotta OxygenOS 16:n yläpalkin pilleri ei katkaise pitkää otsikkoa muotoon "Vuoro alkaa kl",
    samalla kun lähtölaskenta tikittää avatussa kortissa
- MainActivity.kt & SettingsDialogHelper.kt:
  * Testi-ilmoitus lukee nyt asetuksista valitun muistutusajan (editReminder / reminder_minutes)
    kovakoodatun 30 minuutin sijaan – toimii myös heti kentän muokkauksen jälkeen ennen tallennusta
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

    # 1. Importit värillisen pillerimerkin (Bitmap/Canvas/Paint) piirtämiseen
    old_color_import = "import android.graphics.Color\n"
    new_color_imports = (
        "import android.graphics.Bitmap\n"
        "import android.graphics.Canvas\n"
        "import android.graphics.Color\n"
        "import android.graphics.Paint\n"
        "import android.graphics.Path\n"
    )
    if "import android.graphics.Bitmap\n" not in text:
        text = replace_once(text, old_color_import, new_color_imports, "ShiftReminderReceiver: Bitmap/Canvas/Paint-importit")
    else:
        print("  [OK - jo sovellettu] ShiftReminderReceiver: Bitmap/Canvas/Paint-importit")

    # 2. Lisää createColoredStampBadgeBitmap() ja päivitä postLiveUpdateStampNotification()
    old_live_tail = """            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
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

            nm.notify(notifId, builder.build())"""

    new_live_tail = """            val badgeBitmap = createColoredStampBadgeBitmap(accentColor, isEnding)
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

            nm.notify(notifId, builder.build())"""

    text = replace_once(text, old_live_tail, new_live_tail, "ShiftReminderReceiver: värillinen largeIcon + siisti pilleriteksti")

    old_live_marker = "        @RequiresApi(36)\n        private fun postLiveUpdateStampNotification("
    badge_helper = """        private fun createColoredStampBadgeBitmap(accentColor: Int, isEnding: Boolean): Bitmap {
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
        private fun postLiveUpdateStampNotification("""

    if "private fun createColoredStampBadgeBitmap(" not in text:
        text = replace_once(text, old_live_marker, badge_helper, "ShiftReminderReceiver: createColoredStampBadgeBitmap()")
    else:
        print("  [OK - jo sovellettu] ShiftReminderReceiver: createColoredStampBadgeBitmap()")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = """        onTestNotification: () -> Unit,"""
    new_sig = """        onTestNotification: (Int) -> Unit,"""
    text = replace_once(text, old_sig, new_sig, "SettingsDialogHelper: onTestNotification(Int)-allekirjoitus")

    old_btn_click = """        btnTestNotif.setOnClickListener { onTestNotification() }"""
    new_btn_click = """        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins)
        }"""
    text = replace_once(text, old_btn_click, new_btn_click, "SettingsDialogHelper: testi-ilmoitus lukee editReminder-ajan")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää pendingTestNotifMinutes-jäsenmuuttuja
    old_field = "    private var pendingAction: Action = Action.NONE\n"
    new_field = (
        "    private var pendingAction: Action = Action.NONE\n"
        "    private var pendingTestNotifMinutes: Int? = null\n"
    )
    if "pendingTestNotifMinutes" not in text:
        text = replace_once(text, old_field, new_field, "MainActivity: pendingTestNotifMinutes-kenttä")
    else:
        print("  [OK - jo sovellettu] MainActivity: pendingTestNotifMinutes-kenttä")

    # 2. Välitä minuutit SettingsDialogHelperin onTestNotification-callbackista
    old_cb = """                onTestNotification = { triggerTestReminderNotification() },"""
    new_cb = """                onTestNotification = { mins -> triggerTestReminderNotification(mins) },"""
    text = replace_once(text, old_cb, new_cb, "MainActivity: onTestNotification välittää minuutit")

    # 3. Käytä asetettua minuuttimäärää triggerTestReminderNotification()-metodissa
    old_fn = """    private fun triggerTestReminderNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        val en = DemoModeHelper.isEnglish(this)
        val timeStr = LocalTime.now().plusMinutes(30).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = if (en) "Morning Shift (Test notification)" else "Aamuvuoro (Testi-ilmoitus)",
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + 30L * 60_000L
        )
    }"""

    new_fn = """    private fun triggerTestReminderNotification(overrideMinutes: Int? = null) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reminderMins = (overrideMinutes ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTestNotifMinutes = reminderMins
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        pendingTestNotifMinutes = null
        val en = DemoModeHelper.isEnglish(this)
        val timeStr = LocalTime.now().plusMinutes(reminderMins.toLong()).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = if (en) "Morning Shift (Test notification)" else "Aamuvuoro (Testi-ilmoitus)",
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + reminderMins * 60_000L
        )
    }"""

    text = replace_once(text, old_fn, new_fn, "MainActivity.triggerTestReminderNotification: dynaaminen muistutusaika")

    # 4. Välitä talteen otettu pendingTestNotifMinutes lupapyynnön jälkeen
    old_perm_res = """            REQ_PERMS_TEST_NOTIF -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification()
                }
            }"""
    new_perm_res = """            REQ_PERMS_TEST_NOTIF -> {
                val mins = pendingTestNotifMinutes
                pendingTestNotifMinutes = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification(mins)
                }
            }"""
    text = replace_once(text, old_perm_res, new_perm_res, "MainActivity.onRequestPermissionsResult: pendingTestNotifMinutes")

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
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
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
