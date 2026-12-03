#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Rikastaa ja yhdenmukaistaa demotilan vuorolistan (DemoModeHelper.kt):
#   sisältää menneen sairauslomapäivän, menneen vuoron, tämän päivän vuoron,
#   osapäivä-/lyhyen vuoron sekä useampia aamu-, ilta- ja yövuoroja
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

TARGET = """        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(leaveTitle, today.plusDays(5).atStartOfDay(), today.plusDays(7).atStartOfDay(), true)

        return if ((variant and 1) == 0) {
            listOf(
                demoShift(1, 7, 1, 15, morningDesc),
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave
            )
        } else {
            listOf(
                demoShift(1, 13, 1, 21, eveningDesc),
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave
            )
        }"""

REPLACEMENT = """        val pastSickLeave = WorkShift(
            title = if (en) "Sick Leave (Demo)" else "Sairausloma (Demo)",
            start = today.minusDays(4).atStartOfDay(),
            end = today.minusDays(3).atStartOfDay(),
            isAllDayLeave = true,
            location = unitName,
            description = if (en) "Past sick leave" else "Mennyt sairauslomapäivä"
        )
        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val todayShift = demoShift(0, 7, 0, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            if (en) "Partial shift • Nurse" else "Osapäivä / lyhyt vuoro • Hoitaja"
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(5).atStartOfDay(),
            today.plusDays(7).atStartOfDay(),
            true,
            unitName,
            if (en) "Annual leave" else "Vuosiloma"
        )

        return if ((variant and 1) == 0) {
            listOf(
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(8, 12, 8, 20, eveningDesc),
                demoShift(10, 7, 10, 15, morningDesc)
            )
        } else {
            listOf(
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                demoShift(1, 13, 1, 21, eveningDesc),
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(9, 21, 10, 7, nightDesc)
            )
        }"""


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


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "val pastSickLeave = WorkShift(" in text:
        print("  [OK - jo sovellettu] DemoModeHelper: rikastettu demovuorolista")
    elif TARGET in text:
        text = text.replace(TARGET, REPLACEMENT, 1)
        print("  [PÄIVITETTY] DemoModeHelper: lisätty mennyt sairausloma, nykypäivän vuoro, osapäivävuoro ja lisävuoroja")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] DemoModeHelper")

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
    dm_p = find_file("DemoModeHelper.kt")
    if dm_p is None:
        print("[VIRHE] DemoModeHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {dm_p}")
    if patch_demo_mode_helper(dm_p):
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
