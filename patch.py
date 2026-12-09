#!/usr/bin/env python3
# Numeron Vuorovahti - Työvuoromuutosilmoitus ilman kalenterisynkronointia (ilman perumis-/hylkäysnappeja) (patch.py)
#
# 1. ShiftReminderReceiver.kt:
#    - showCalendarChangesNotification(): jos kaikki muutokset ovat paikallisia (calendarId == 0L,
#      eli kalenterisynkronointi ei ole päällä), käyttää otsikkoa "Työvuoroja päivitetty (%1$s)"
#      eikä lisää "Muokkaa / Peru"- tai "Peru kaikki"-toimintopainikkeita ilmoitukseen
#      (vain "Näytä muutokset" -painike / ilmoituksen napautus).
# 2. CalendarChangeTracker.kt:
#    - showManageChangesDialog(): näyttää paikallisille työvuoromuutoksille otsikon "TYÖVUOROMUUTOKSET"
#      ja kuvaustekstin "Havaitut muutokset työvuoroissasi:" ilman perumis-/muokkausohjeita.
# 3. values-fi/strings.xml & values/strings.xml:
#    - Lisää/päivittää tarvittavat tekstit suomeksi ja englanniksi.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


def upsert_string(text: str, key: str, value: str) -> str:
    pattern = rf'(<string name="{re.escape(key)}">)[^<]*(</string>)'
    if re.search(pattern, text):
        return re.sub(pattern, lambda m: f"{m.group(1)}{value}{m.group(2)}", text, count=1)
    if "</resources>" in text:
        return text.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    return text


# 1. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_notif_block = """            val collapsedText = shownItems.firstOrNull()
                ?: DemoModeHelper.str(context, R.string.ui_957dc1cb)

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
                    DemoModeHelper.str(context, R.string.notif_cal_updated_title, summary)
                )
                .setContentText(collapsedText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detailsLines))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(managePi)
                .addAction(android.R.drawable.ic_menu_edit, DemoModeHelper.str(context, R.string.ui_18bbaf38), managePi)
                .addAction(android.R.drawable.ic_menu_revert, DemoModeHelper.str(context, R.string.ui_7c373b8f), revertAllPi)
                .build()"""

    new_notif_block = """            val hasCalendarRevertible = changes.any { it.calendarId != 0L }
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

            val notification = builder.build()"""

    if "val hasCalendarRevertible = changes.any { it.calendarId != 0L }" not in text and old_notif_block in text:
        text = text.replace(old_notif_block, new_notif_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. CalendarChangeTracker.kt
def patch_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_header = """        rootLayout.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_2d75348a)
            textSize = 11.5f"""

    new_header = """        val allLocalOnly = changes.isNotEmpty() && changes.none { it.calendarId != 0L }

        rootLayout.addView(TextView(context).apply {
            text = DemoModeHelper.str(
                context,
                if (allLocalOnly) R.string.cal_chg_local_header else R.string.ui_2d75348a
            )
            textSize = 11.5f"""

    if "val allLocalOnly =" not in text and old_header in text:
        text = text.replace(old_header, new_header, 1)

    old_sub = """        } else {
            rootLayout.addView(TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_af7df873)
                setTextColor(textMutedColor)"""

    new_sub = """        } else {
            rootLayout.addView(TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (allLocalOnly) R.string.cal_chg_local_sub else R.string.ui_af7df873
                )
                setTextColor(textMutedColor)"""

    if "R.string.cal_chg_local_sub" not in text and old_sub in text:
        text = text.replace(old_sub, new_sub, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# 3. strings.xml (FI & EN)
STRINGS_FI = [
    ("notif_shifts_updated_title", "Työvuoroja päivitetty (%1$s)"),
    ("notif_shifts_updated_sub_fallback", "Napauta nähdäksesi havaitut työvuoromuutokset"),
    ("notif_shifts_view_changes", "Näytä muutokset"),
    ("cal_chg_local_header", "TYÖVUOROMUUTOKSET"),
    ("cal_chg_local_sub", "Havaitut uudet ja muuttuneet työvuorot:"),
]

STRINGS_EN = [
    ("notif_shifts_updated_title", "Work shifts updated (%1$s)"),
    ("notif_shifts_updated_sub_fallback", "Tap to view detected shift changes"),
    ("notif_shifts_view_changes", "View changes"),
    ("cal_chg_local_header", "SHIFT CHANGES"),
    ("cal_chg_local_sub", "Detected new and modified work shifts:"),
]


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    pairs = STRINGS_FI if is_fi else STRINGS_EN
    for key, val in pairs:
        text = upsert_string(text, key, val)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("CalendarChangeTracker.kt", patch_change_tracker),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
