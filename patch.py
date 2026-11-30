#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Lupien pyytäminen asetusten tallentamisen yhteydessä:
- MainActivity.kt:
  * Poistaa requestNeededPermissions()-kutsun onCreate()-metodista (ei lupapopupeja ensikäynnistyksessä)
  * Pyytää vain käytössä olevien ominaisuuksien vaatimat luvat (kalenteri ja/tai ilmoitukset)
    asetusten tallentamisen yhteydessä (onSaved, kun oikea tili on käytössä)
  * Pyytää puuttuvan ilmoitusluvan testi-ilmoitusta painettaessa ja kalenteriluvan manuaalisessa
    synkronoinnissa, ja jatkaa toimintoa automaattisesti luvan myöntämisen jälkeen
  * Käynnistää ensimmäisen taustasynkronoinnin heti kun kalenterilupa myönnetään tallennuksen jälkeen
- SettingsDialogHelper.kt:
  * Näyttää kohdekalenterivalikossa selkeän tekstin ("Kalenterilupa pyydetään tallennettaessa")
    jos kalenterilupaa ei ole vielä myönnetty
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


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää lupapyyntökoodivakiot companion objectiin
    if "REQ_PERMS_ON_SAVE" in text:
        print("  [OK - jo sovellettu] MainActivity: REQ_PERMS-vakiot")
    else:
        comp_old = "    companion object {\n"
        comp_new = (
            "    companion object {\n"
            "        private const val REQ_PERMS_ON_SAVE = 101\n"
            "        private const val REQ_PERMS_TEST_NOTIF = 102\n"
            "        private const val REQ_PERMS_MANUAL_SYNC = 103\n"
        )
        text = replace_once(text, comp_old, comp_new, "MainActivity: REQ_PERMS-vakiot")

    # 2. Poista requestNeededPermissions()-kutsu onCreate()-metodista
    if "\n        requestNeededPermissions()\n" in text:
        text = text.replace("\n        requestNeededPermissions()\n", "\n", 1)
        print("  [PÄIVITETTY] MainActivity.onCreate: poistettu käynnistysvaiheen lupapyyntö")
    else:
        print("  [OK - jo sovellettu] MainActivity.onCreate: ei käynnistysvaiheen lupapyyntöä")

    # 3. Pyydä luvat asetusten tallennuksen yhteydessä (onSaved)
    old_on_saved = """                    ShiftWidgetProvider.updateAllWidgets(this)
                    QuickStampTileService.requestTileUpdate(this)
                    navigateToTab(currentTab)
                }"""
    new_on_saved = """                    ShiftWidgetProvider.updateAllWidgets(this)
                    QuickStampTileService.requestTileUpdate(this)
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                }"""
    text = replace_once(text, old_on_saved, new_on_saved, "MainActivity.onSaved: lupien pyytäminen tallennuksen yhteydessä")

    # 4. Pyydä ilmoituslupa tarvittaessa testi-ilmoitusta painettaessa
    old_test_notif_clean = """    private fun triggerTestReminderNotification() {
        val en = DemoModeHelper.isEnglish(this)
        val timeStr = LocalTime.now().plusMinutes(30).format(FMT_TIME)"""
    old_test_notif_orig = """    private fun triggerTestReminderNotification() {
        val en = DemoModeHelper.isEnglish(this)
        val timeStr = LocalTime.now().plusMinutes(30).format(DateTimeFormatter.ofPattern("HH:mm"))"""
    new_test_notif_guard = """    private fun triggerTestReminderNotification() {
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
        val en = DemoModeHelper.isEnglish(this)"""

    if "private fun triggerTestReminderNotification() {\n        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU" in text:
        print("  [OK - jo sovellettu] MainActivity.triggerTestReminderNotification: ilmoitusluvan tarkistus")
    elif old_test_notif_clean in text:
        text = text.replace(
            old_test_notif_clean,
            new_test_notif_guard + "\n        val timeStr = LocalTime.now().plusMinutes(30).format(FMT_TIME)",
            1,
        )
        print("  [PÄIVITETTY] MainActivity.triggerTestReminderNotification: ilmoitusluvan tarkistus")
    elif old_test_notif_orig in text:
        text = text.replace(
            old_test_notif_orig,
            new_test_notif_guard + '\n        val timeStr = LocalTime.now().plusMinutes(30).format(DateTimeFormatter.ofPattern("HH:mm"))',
            1,
        )
        print("  [PÄIVITETTY] MainActivity.triggerTestReminderNotification: ilmoitusluvan tarkistus")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] MainActivity.triggerTestReminderNotification")

    # 5. Pyydä kalenterilupa tarvittaessa manuaalisessa synkronoinnissa (ilman silmukkaa)
    old_sync_clean = """    private fun startCalendarSync() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", true)"""
    old_sync_orig = """    private fun startCalendarSync() {
        val prefs = getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", true)"""

    sync_guard_template = """    private fun startCalendarSync(allowPermissionPrompt: Boolean = true) {
        val prefs = getSharedPreferences(__PREFS_ARG__, Context.MODE_PRIVATE)
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", true)
        if (allowPermissionPrompt && syncCalendar) {
            val missingCal = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
            if (missingCal) {
                requestPermissionsIfMissing(
                    needCalendar = true,
                    needNotifications = true,
                    requestCode = REQ_PERMS_MANUAL_SYNC
                )
                return
            }
        }"""

    if "private fun startCalendarSync(allowPermissionPrompt: Boolean = true)" in text:
        print("  [OK - jo sovellettu] MainActivity.startCalendarSync: kalenteriluvan tarkistus")
    elif old_sync_clean in text:
        text = text.replace(old_sync_clean, sync_guard_template.replace("__PREFS_ARG__", "PREFS_NAME"), 1)
        print("  [PÄIVITETTY] MainActivity.startCalendarSync: kalenteriluvan tarkistus")
    elif old_sync_orig in text:
        text = text.replace(old_sync_orig, sync_guard_template.replace("__PREFS_ARG__", '"NumeronPrefs"'), 1)
        print("  [PÄIVITETTY] MainActivity.startCalendarSync: kalenteriluvan tarkistus")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] MainActivity.startCalendarSync")

    # 6. Päivitä requestNeededPermissions() ja onRequestPermissionsResult()
    old_perms_block = """    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            CalendarSyncHelper.scheduleShiftReminders(this)
            ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
            val calGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            if (calGranted &&
                !DemoModeHelper.isDemoEnabled(this) &&
                !CalendarSyncHelper.hasCachedShifts(this) &&
                getBaseUrl().isNotEmpty()
            ) {
                ShiftReminderReceiver.triggerImmediateSync(this)
            }
        }
    }"""

    prefs_const = "PREFS_NAME" if 'private const val PREFS_NAME = "NumeronPrefs"' in text else '"NumeronPrefs"'
    new_perms_block = """    private fun requestNeededPermissionsForSettings() {
        if (DemoModeHelper.isDemoEnabled(this)) return
        val prefs = getSharedPreferences(__PREFS_ARG__, Context.MODE_PRIVATE)
        val needCalendar = prefs.getBoolean("sync_calendar_enabled", true)
        val needNotifications = prefs.getBoolean("shift_reminders_enabled", true) ||
            prefs.getBoolean("forgotten_stamp_guard_enabled", true) ||
            prefs.getBoolean("track_requests", true) ||
            needCalendar
        requestPermissionsIfMissing(
            needCalendar = needCalendar,
            needNotifications = needNotifications,
            requestCode = REQ_PERMS_ON_SAVE
        )
    }

    private fun requestPermissionsIfMissing(
        needCalendar: Boolean,
        needNotifications: Boolean,
        requestCode: Int
    ) {
        val perms = mutableListOf<String>()
        if (needCalendar) {
            perms.add(Manifest.permission.READ_CALENDAR)
            perms.add(Manifest.permission.WRITE_CALENDAR)
        }
        if (needNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), requestCode)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_PERMS_ON_SAVE -> {
                if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                    CalendarSyncHelper.scheduleShiftReminders(this)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
                    val prefs = getSharedPreferences(__PREFS_ARG__, Context.MODE_PRIVATE)
                    val syncEnabled = prefs.getBoolean("sync_calendar_enabled", true)
                    val calGranted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.READ_CALENDAR
                    ) == PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.WRITE_CALENDAR
                        ) == PackageManager.PERMISSION_GRANTED
                    val neverSyncedCal = prefs.getLong("last_calendar_sync_ms", 0L) <= 0L
                    if (calGranted &&
                        syncEnabled &&
                        !DemoModeHelper.isDemoEnabled(this) &&
                        (neverSyncedCal || !CalendarSyncHelper.hasCachedShifts(this)) &&
                        getBaseUrl().isNotEmpty()
                    ) {
                        ShiftReminderReceiver.triggerImmediateSync(this)
                    }
                }
            }
            REQ_PERMS_TEST_NOTIF -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification()
                }
            }
            REQ_PERMS_MANUAL_SYNC -> {
                startCalendarSync(allowPermissionPrompt = false)
            }
        }
    }""".replace("__PREFS_ARG__", prefs_const)

    text = replace_once(text, old_perms_block, new_perms_block, "MainActivity: kontekstikohtainen lupapyyntö ja paluukäsittely")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_no_cal = '                spinnerCalendar.adapter = createDarkAdapter(listOf(if (en) "No writable calendars" else "Ei kirjoitettavia kalentereita"))'
    new_no_cal = """                val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val emptyLabel = if (hasCalPerm) {
                    if (en) "No writable calendars" else "Ei kirjoitettavia kalentereita"
                } else {
                    if (en) "Calendar permission requested on save" else "Kalenterilupa pyydetään tallennettaessa"
                }
                spinnerCalendar.adapter = createDarkAdapter(listOf(emptyLabel))"""

    text = replace_once(
        text,
        old_no_cal,
        new_no_cal,
        "SettingsDialogHelper: kohdekalenterin vihjeteksti ennen luvan myöntämistä"
    )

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
    changed_kt = 0

    ma_path = find_file("MainActivity.kt")
    if ma_path is None:
        print("[VIRHE] MainActivity.kt ei löytynyt!")
        return 1
    print(f"Käsitellään: {ma_path}")
    if patch_main_activity(ma_path):
        changed_kt += 1

    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is not None:
        print(f"Käsitellään: {sdh_path}")
        if patch_settings_dialog_helper(sdh_path):
            changed_kt += 1
    else:
        print("[EI LÖYTYNYT] SettingsDialogHelper.kt")

    total_changed = changed_kt
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed_kt > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
