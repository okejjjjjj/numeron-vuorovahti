#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Estää synkronoidun aikavälin ulkopuolella olevien (kuten myöhempien kuukausien)
#   kalenterimerkintöjen virheellisen poiston tiedostossa CalendarSyncHelper.kt
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

TARGET = """        for (removedEx in unmatchedOwned) {
            val alreadyStarted = if (removedEx.isAllDay) {
                removedEx.startMs <= todayStartUtcMs
            } else {
                removedEx.startMs <= nowMs
            }
            if (alreadyStarted) continue"""

REPLACEMENT = """        val maxSyncedEndMs = shifts.maxOfOrNull { sh ->
            if (sh.isAllDayLeave) {
                sh.end.toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                sh.end.atZone(systemZone).toInstant().toEpochMilli()
            }
        }

        for (removedEx in unmatchedOwned) {
            if (maxSyncedEndMs == null || removedEx.startMs >= maxSyncedEndMs) continue
            val alreadyStarted = if (removedEx.isAllDay) {
                removedEx.startMs <= todayStartUtcMs
            } else {
                removedEx.startMs <= nowMs
            }
            if (alreadyStarted) continue"""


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

    if "val maxSyncedEndMs = shifts.maxOfOrNull" in text:
        print("  [OK - jo sovellettu] CalendarSyncHelper: aikarajan ulkopuolisten merkintöjen suojaus")
    elif TARGET in text:
        text = text.replace(TARGET, REPLACEMENT, 1)
        print("  [PÄIVITETTY] CalendarSyncHelper: suojattu synkronoidun aikarajan ulkopuoliset merkinnät poistolta")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] CalendarSyncHelper")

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
