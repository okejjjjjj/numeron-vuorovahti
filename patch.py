#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (SettingsDialogHelper.kt):
1) Yleiset-välilehti: jättää Tila ja aikataulut -korttiin vain synkronoinnin ja akun virransäästön
2) Kalenteri-välilehti: siirtää Hae ja päivitä työvuorot nyt & Hallitse kalenterimuutoksia -painikkeet
   omaan Kalenteritoiminnot-korttiin ja päivittää alimman kortin otsikoksi "Jaksot, saldo ja korostukset"
3) Ilmoitukset-välilehti: siirtää testi-ilmoituspainikkeen muistutuskorttiin ja kokoaa ilmoitusten
   tilat, aikataulut ("leimausmuistutus") ja järjestelmäluvat Ilmoitusten tila ja luvat -korttiin
4) app/build.gradle.kts: nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

OLD_STATUS_VARS = '        val lastSyncMs = prefs.getLong("last_calendar_sync_ms", 0L)\n        val lastNotifMs = prefs.getLong("last_reminder_sent_ms", 0L)\n        val lastNotifLabel = prefs.getString("last_reminder_sent_label", "") ?: ""\n        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)\n        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""'
NEW_STATUS_VARS = '        val lastSyncMs = prefs.getLong("last_calendar_sync_ms", 0L)'

OLD_STATUS_NOTIF_BLOCK = '        addStatusRow(\n            statusCard,\n            if (en) "Last stamp notification sent" else "Edellinen leimausnotifikaatio lähetetty",\n            formatTimestamp(lastNotifMs, if (en) "Not sent yet" else "Ei vielä lähetetty", en),\n            if (lastNotifMs > 0L) lastNotifLabel else null\n        )\n        addStatusRow(\n            statusCard,\n            if (en) "Next stamp notification scheduled" else "Seuraava leimausnotifikaatio lähetetään",\n            when {\n                !initialShiftReminders -> if (en) "Stamp reminders disabled" else "Leimausmuistutukset pois käytöstä"\n                nextNotifMs > System.currentTimeMillis() -> formatTimestamp(nextNotifMs, "", en)\n                else -> if (en) "No upcoming scheduled alarms" else "Ei tulevia ajoitettuja hälytyksiä"\n            },\n            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null\n        )\n\n        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager\n        val (batteryOptValueTv, batteryOptSubTv) = addStatusRow(\n            statusCard,\n            if (en) "Battery optimization" else "Akun virransäästörajoitukset",\n            "",\n            ""\n        )\n        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openBatteryOptimizationSettings() }\n\n        val (exactAlarmValueTv, exactAlarmSubTv) = addStatusRow(\n            statusCard,\n            if (en) "Exact alarms" else "Tarkat leimaushälytykset",\n            "",\n            ""\n        )\n        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openExactAlarmSettings() }\n\n        val (notifPermValueTv, notifPermSubTv) = addStatusRow(\n            statusCard,\n            if (en) "Notification permission" else "Ilmoitusten tila",\n            "",\n            ""\n        )\n        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openNotificationSettings() }\n\n        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {\n            addStatusRow(\n                statusCard,\n                if (en) "Live Updates pill (status bar)" else "Yläpalkin Live-ilmoitukset",\n                "",\n                ""\n            ).also {\n                statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openLiveUpdatesSettings() }\n            }\n        } else {\n            null\n        }'
NEW_STATUS_NOTIF_BLOCK = '        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager\n        val (batteryOptValueTv, batteryOptSubTv) = addStatusRow(\n            statusCard,\n            if (en) "Battery optimization" else "Akun virransäästörajoitukset",\n            "",\n            ""\n        )\n        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openBatteryOptimizationSettings() }'

OLD_CAL_AFTER_DETAILS = '        calDetailsContainer.addView(editUserTag)\n        calCard.addView(calDetailsContainer)\n\n        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)'
NEW_CAL_AFTER_DETAILS = '        calDetailsContainer.addView(editUserTag)\n        calCard.addView(calDetailsContainer)\n\n        val calActionsCard = createSectionCard(secCal, if (en) "Calendar actions" else "Kalenteritoiminnot")\n        val btnSync = Button(context).apply {\n            text = if (en) "Fetch and update shifts now" else "Hae ja päivitä työvuorot nyt"\n            styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")\n        }\n        calActionsCard.addView(btnSync)\n\n        val btnChanges = Button(context).apply {\n            text = if (en) "Manage calendar changes" else "Hallitse kalenterimuutoksia"\n            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)\n        }\n        calActionsCard.addView(btnChanges)\n\n        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)'

OLD_DISPLAY_TITLE = '        val displayCard = createSectionCard(secCal, if (en) "Periods, balance & calendar" else "Jaksot, saldo ja kalenteri")'
NEW_DISPLAY_TITLE = '        val displayCard = createSectionCard(secCal, if (en) "Periods, balance & highlights" else "Jaksot, saldo ja korostukset")'

OLD_TOOLS_CARD = '        val toolsCard = createSectionCard(secNotif, if (en) "Actions" else "Pikatoiminnot")\n        val btnSync = Button(context).apply {\n            text = if (en) "Fetch and update shifts now" else "Hae ja päivitä työvuorot nyt"\n            styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")\n        }\n        toolsCard.addView(btnSync)\n\n        val btnChanges = Button(context).apply {\n            text = if (en) "Manage calendar changes" else "Hallitse kalenterimuutoksia"\n            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)\n        }\n        toolsCard.addView(btnChanges)\n\n        val btnTestNotif = Button(context).apply {\n            text = if (en) "Send test notification" else "Lähetä testi-ilmoitus"\n            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)\n        }\n        toolsCard.addView(btnTestNotif)'
NEW_NOTIF_STATUS_CARD = '        val btnTestNotif = Button(context).apply {\n            text = if (en) "Send test notification" else "Lähetä testi-ilmoitus"\n            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)\n        }\n        actionCard.addView(btnTestNotif)\n\n        val notifStatusCard = createSectionCard(secNotif, if (en) "Notification status & permissions" else "Ilmoitusten tila ja luvat")\n        val lastNotifMs = prefs.getLong("last_reminder_sent_ms", 0L)\n        val lastNotifLabel = prefs.getString("last_reminder_sent_label", "") ?: ""\n        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)\n        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""\n\n        addStatusRow(\n            notifStatusCard,\n            if (en) "Last stamp reminder sent" else "Edellinen leimausmuistutus lähetetty",\n            formatTimestamp(lastNotifMs, if (en) "Not sent yet" else "Ei vielä lähetetty", en),\n            if (lastNotifMs > 0L) lastNotifLabel else null\n        )\n        addStatusRow(\n            notifStatusCard,\n            if (en) "Next stamp reminder scheduled" else "Seuraava leimausmuistutus lähetetään",\n            when {\n                !initialShiftReminders -> if (en) "Stamp reminders disabled" else "Leimausmuistutukset pois käytöstä"\n                nextNotifMs > System.currentTimeMillis() -> formatTimestamp(nextNotifMs, "", en)\n                else -> if (en) "No upcoming scheduled alarms" else "Ei tulevia ajoitettuja hälytyksiä"\n            },\n            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null\n        )\n\n        val (exactAlarmValueTv, exactAlarmSubTv) = addStatusRow(\n            notifStatusCard,\n            if (en) "Exact alarms" else "Tarkat leimaushälytykset",\n            "",\n            ""\n        )\n        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openExactAlarmSettings() }\n\n        val (notifPermValueTv, notifPermSubTv) = addStatusRow(\n            notifStatusCard,\n            if (en) "Notification permission" else "Ilmoitusten tila",\n            "",\n            ""\n        )\n        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openNotificationSettings() }\n\n        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {\n            addStatusRow(\n                notifStatusCard,\n                if (en) "Live Updates pill (status bar)" else "Yläpalkin Live-ilmoitukset",\n                "",\n                ""\n            ).also {\n                notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openLiveUpdatesSettings() }\n            }\n        } else {\n            null\n        }'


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
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(
        text,
        OLD_STATUS_VARS,
        NEW_STATUS_VARS,
        "Yleiset: siirretty ilmoitusmuuttujat pois statusCardista",
    )
    text = replace_once(
        text,
        OLD_STATUS_NOTIF_BLOCK,
        NEW_STATUS_NOTIF_BLOCK,
        "Yleiset: jätetty statusCardiin vain synkronointi ja akkuasetukset",
    )
    text = replace_once(
        text,
        OLD_CAL_AFTER_DETAILS,
        NEW_CAL_AFTER_DETAILS,
        "Kalenteri: lisätty Kalenteritoiminnot-kortti (synkronointi & muutosten hallinta)",
    )
    text = replace_once(
        text,
        OLD_DISPLAY_TITLE,
        NEW_DISPLAY_TITLE,
        "Kalenteri: päivitetty otsikoksi Jaksot, saldo ja korostukset",
    )
    text = replace_once(
        text,
        OLD_TOOLS_CARD,
        NEW_NOTIF_STATUS_CARD,
        "Ilmoitukset: testi-ilmoitus muistutuskorttiin ja Ilmoitusten tila ja luvat -kortti",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {sdh_path}")
    if patch_settings_dialog_helper(sdh_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
