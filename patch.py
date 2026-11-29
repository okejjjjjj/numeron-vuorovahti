#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Pikaherätyksen poisto (patch_remove_alarm.py):
- NativeShiftsView.kt: poistetaan herätysnappi päivädialogista, launchShiftAlarm() sekä käyttämättömät
  Intent- ja AlarmClock-importit
- SettingsDialogHelper.kt: poistetaan pikaherätyksen esiaika-kenttä (editAlarmLead) ja alarm_lead_minutes-tallennus
- AndroidManifest.xml: poistetaan tarpeeton com.android.alarm.permission.SET_ALARM -lupa
- app/build.gradle.kts: versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app/src/main") / filename,
        Path("src/main") / filename,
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


def remove_exact(content: str, target: str, label: str) -> str:
    if target not in content:
        print(f"  [OK - jo poistettu] {label}")
        return content
    print(f"  [POISTETTU] {label}")
    return content.replace(target, "", 1)


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = remove_exact(
        text,
        "import android.content.Intent\n",
        "NativeShiftsView: käyttämätön Intent-import"
    )
    text = remove_exact(
        text,
        "import android.provider.AlarmClock\n",
        "NativeShiftsView: käyttämätön AlarmClock-import"
    )

    old_launch_fn = """    private fun launchShiftAlarm(shift: CalendarDisplayShift) {
        val en = DemoModeHelper.isEnglish(context)
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val leadMins = prefs.getInt("alarm_lead_minutes", 75).coerceIn(5, 240)
        val alarmTotal = ((shift.startMinutes - leadMins) % (24 * 60) + (24 * 60)) % (24 * 60)
        val hour = alarmTotal / 60
        val minute = alarmTotal % 60
        val locPart = shift.location.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val msg = if (en) {
            "Work shift ${shift.startText}$locPart"
        } else {
            "Työvuoro klo ${shift.startText}$locPart"
        }

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, msg)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                if (en) "Clock app not found" else "Kellosovellusta ei löytynyt",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

"""
    text = remove_exact(text, old_launch_fn, "NativeShiftsView: launchShiftAlarm()-funktio")

    old_btn_block = """        // Aseta herätys yhdellä napautuksella
        val earliestShift = dayData?.shifts?.minByOrNull { it.startMinutes }
        if (earliestShift != null) {
            val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            val leadMins = prefs.getInt("alarm_lead_minutes", 75).coerceIn(5, 240)
            val alarmTotal = ((earliestShift.startMinutes - leadMins) % (24 * 60) + (24 * 60)) % (24 * 60)
            val alarmTimeStr = String.format("%02d:%02d", alarmTotal / 60, alarmTotal % 60)

            val btnAlarm = Button(context).apply {
                text = if (en) "⏰ Set alarm ($alarmTimeStr)" else "⏰ Aseta herätys (klo $alarmTimeStr)"
                isAllCaps = false
                setTextColor(Color.parseColor("#E0F2FE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleRoundedBg(context, "#1E3A5F", "#0284C7", 8f)
                setOnClickListener {
                    dialog.dismiss()
                    launchShiftAlarm(earliestShift)
                }
            }
            root.addView(
                btnAlarm,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
                    bottomMargin = dp(8)
                }
            )
        }

"""
    text = remove_exact(text, old_btn_block, "NativeShiftsView: herätyspainike päivädialogista")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ui_block = """        calCard.addView(
            createLabel(if (en) "One-tap alarm lead time before shift (min)" else "Pikaherätys ennen vuoron alkua (min)")
        )
        val editAlarmLead = EditText(context).apply {
            setText(prefs.getInt("alarm_lead_minutes", 75).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            styleEditText(this)
        }
        calCard.addView(editAlarmLead)

"""
    text = remove_exact(text, old_ui_block, "SettingsDialogHelper: pikaherätyksen esiaika-kenttä")

    text = remove_exact(
        text,
        "            val alarmLeadMins = (editAlarmLead.text.toString().toIntOrNull() ?: 75).coerceIn(5, 240)\n",
        "SettingsDialogHelper: alarmLeadMins-muuttuja"
    )
    text = remove_exact(
        text,
        '                .putInt("alarm_lead_minutes", alarmLeadMins)\n',
        "SettingsDialogHelper: alarm_lead_minutes-tallennus"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_android_manifest(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = remove_exact(
        text,
        '    <uses-permission android:name="com.android.alarm.permission.SET_ALARM" />\n',
        "AndroidManifest: SET_ALARM-käyttöoikeus"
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
    changed = 0
    any_code_changed = False

    for filename, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("AndroidManifest.xml", patch_android_manifest),
    ]:
        p = find_file(filename)
        if p is None:
            print(f"[EI LÖYTYNYT] {filename}")
            continue
        print(f"Käsitellään: {p}")
        if fn(p):
            changed += 1
            any_code_changed = True

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=any_code_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
