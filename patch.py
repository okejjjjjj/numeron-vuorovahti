#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Päivittää vain värien täsmäytyksen (mapAppRgbToGoogleTargetRgb) tiedostossa CalendarSyncHelper.kt
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

MAP_BLOCK_RE = re.compile(
    r"    private fun mapAppRgbToGoogleTargetRgb\(appRgb: Int\): Int = when \(appRgb\) \{[\s\S]*?\n    \}"
)

NEW_MAP_BLOCK = """    private fun mapAppRgbToGoogleTargetRgb(appRgb: Int): Int = when (appRgb) {
        Color.rgb(22, 101, 74) -> Color.rgb(11, 128, 67)     // Havunvihreä -> Eukalyptus / Basilika
        Color.rgb(62, 138, 110) -> Color.rgb(51, 182, 121)   // Salvia -> Salvia
        Color.rgb(32, 98, 148) -> Color.rgb(3, 155, 229)     // Meren sininen -> Sininen
        Color.rgb(58, 92, 138) -> Color.rgb(63, 81, 181)     // Teräksensininen -> Koboltti
        Color.rgb(106, 58, 128) -> Color.rgb(142, 36, 170)   // Luumu -> Viinirypäle
        Color.rgb(138, 78, 124) -> Color.rgb(121, 134, 203)  // Kanerva -> Ametisti / Laventeli
        Color.rgb(166, 86, 46) -> Color.rgb(244, 81, 30)     // Kupari -> Mandariini
        Color.rgb(168, 124, 38) -> Color.rgb(246, 191, 38)   // Okra -> Banaani
        Color.rgb(156, 58, 58) -> Color.rgb(213, 0, 0)       // Ruosteenpunainen -> Tomaatti
        Color.rgb(82, 92, 108) -> Color.rgb(97, 97, 97)      // Liuskekivi -> Grafiitti
        else -> appRgb
    }"""

RGB_CALL_OLD = """        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)"""

RGB_CALL_NEW = """        val morningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB))
        val eveningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB))
        val nightRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB))"""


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


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if NEW_MAP_BLOCK in text:
        print("  [OK - jo sovellettu] CalendarSyncHelper: 10-värin täsmäytys")
    elif MAP_BLOCK_RE.search(text):
        text, n_sub = MAP_BLOCK_RE.subn(NEW_MAP_BLOCK, text, count=1)
        if n_sub > 0:
            print("  [PÄIVITETTY] CalendarSyncHelper: päivitetty 10-värin täsmäytys")
    else:
        anchor = "    private fun resolveGoogleShiftColorKeys("
        if anchor in text:
            text = text.replace(anchor, NEW_MAP_BLOCK + "\n\n" + anchor, 1)
            print("  [PÄIVITETTY] CalendarSyncHelper: lisätty 10-värin täsmäytys")

    if RGB_CALL_OLD in text:
        text = text.replace(RGB_CALL_OLD, RGB_CALL_NEW, 1)
        print("  [PÄIVITETTY] CalendarSyncHelper: kytketty värikartoitus aamu/ilta/yö-RGB-arvoihin")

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
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    csh_p = find_file("CalendarSyncHelper.kt")
    if csh_p is None:
        print("[VIRHE] CalendarSyncHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {csh_p}")
    if patch_calendar_sync_helper(csh_p):
        changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
