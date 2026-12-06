#!/usr/bin/env python3
# Numeron Vuorovahti - Live-ilmoituksen tekstitoiston poisto & yhteneväiset leimauskuvakkeet (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - Poistaa duplikaattisen .setSubText(subtitleText) -rivin postLiveUpdateStampNotification()-metodista
#      (tekstin "Työvuoro (Aamu · Hoitaja)" toisto katoaa ilman ylimääräisiä kellonaikoja)
#    - Muuttaa createColoredStampBadgeBitmap()-metodin piirtämään saman vektorikuvakkeen
#      (ic_notif_stamp_in / ic_notif_stamp_out) kuin ilmoituksen pieni kuvake, jolloin molemmat
#      kuvakkeet osoittavat aina täsmälleen samaan suuntaan (Sisään: ->], Ulos: [->)
#    - Poistaa käyttämättömäksi jääneen import android.graphics.Path -rivin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path(filename),
    ]:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_badge_fn = """        private fun createColoredStampBadgeBitmap(accentColor: Int, isEnding: Boolean): Bitmap {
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
        }"""

    new_badge_fn = """        private fun createColoredStampBadgeBitmap(context: Context, accentColor: Int, isEnding: Boolean): Bitmap {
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
        }"""

    if old_badge_fn in text:
        text = text.replace(old_badge_fn, new_badge_fn, 1)

    old_live_builder = """            val badgeBitmap = createColoredStampBadgeBitmap(accentColor, isEnding)
            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
                .setSmallIcon(smallIconRes)
                .setLargeIcon(badgeBitmap)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)
                .setSubText(subtitleText)"""

    new_live_builder = """            val badgeBitmap = createColoredStampBadgeBitmap(context, accentColor, isEnding)
            val builder = Notification.Builder(context, CHANNEL_ID_LIVE_PILL)
                .setSmallIcon(smallIconRes)
                .setLargeIcon(badgeBitmap)
                .setContentTitle(contentTitle)
                .setContentText(subtitleText)"""

    if old_live_builder in text:
        text = text.replace(old_live_builder, new_live_builder, 1)

    # Poista käyttämätön android.graphics.Path -import
    body_no_imports = "\n".join(
        l for l in text.splitlines() if not l.strip().startswith(("import ", "package "))
    )
    if not re.search(r"\bPath\b", body_no_imports):
        text = re.sub(r"^import android\.graphics\.Path\s*\n", "", text, flags=re.MULTILINE)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: poistettu setSubText-toisto & yhtenäistetty leimauskuvakkeet")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def main() -> int:
    p = find_file("ShiftReminderReceiver.kt")
    if p is None:
        print("[VIRHE] ShiftReminderReceiver.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_shift_reminder_receiver(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
