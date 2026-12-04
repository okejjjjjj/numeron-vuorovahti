#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Leimausnappi muuttuu vihreäksi vasta 1,5 h (90 min) ennen työvuoron alkua
# - Aikaisempi sisäänleimaus (tai leimaus ilman vuoroa) varmistetaan lyhyellä dialogilla
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

RENDER_TARGET = """        } else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals("IN", ignoreCase = true) && !hasScheduledShiftForClockIn(state)) {"""
RENDER_REPLACEMENT = """        } else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals("IN", ignoreCase = true) && !isClockInReadyWindow(state)) {"""

HELPER_TARGET = """    private fun hasScheduledShiftForClockIn(state: StampingPageState): Boolean {"""
HELPER_REPLACEMENT = """    private fun findUpcomingShiftStartForClockIn(state: StampingPageState): LocalDateTime? {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        if (state.shiftTimes.isNotBlank()) {
            val bounds = parseShiftBounds(state.shiftTimes, null)
            if (bounds != null && now.isBefore(bounds.second)) {
                return bounds.first
            }
        }
        val shifts = cachedWorkShifts.orEmpty()
        for (s in shifts) {
            if (s.isAllDayLeave) continue
            if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                now.isBefore(s.end)
            ) {
                return s.start
            }
        }
        return null
    }

    private fun isClockInReadyWindow(state: StampingPageState): Boolean {
        val shiftStart = findUpcomingShiftStartForClockIn(state) ?: return false
        val now = LocalDateTime.now()
        return !now.isBefore(shiftStart.minusMinutes(90))
    }

    private fun hasScheduledShiftForClockIn(state: StampingPageState): Boolean {"""

CLICK_TARGET = """        val noScheduledShiftIn = state != null &&
            !isDemo &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !hasScheduledShiftForClockIn(state)

        val needConfirm = !isDemo && (
            recentTime != null ||
                completedToday != null ||
                earlyClockOut != null ||
                noScheduledShiftIn
            )
        if (needConfirm) {
            val en = DemoModeHelper.isEnglish(context)
            val root = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            val headerTxt = when {
                recentTime != null -> if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
                completedToday != null -> if (en) "SHIFT ALREADY COMPLETED" else "VUORO JO PÄÄTTYNYT"
                earlyClockOut != null -> if (en) "EARLY CLOCK-OUT" else "AIKAINEN ULOSLEIMAUS"
                else -> if (en) "NO SCHEDULED SHIFT" else "EI SUUNNITELTUA TYÖVUOROA"
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                    else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
                }
                completedToday != null -> {
                    if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                    else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?"
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins, en)
                    if (en) "Your shift does not end until $endStr ($remStr remaining). Are you sure you want to clock out now?"
                    else "Työvuorosi päättyy vasta klo $endStr (jäljellä $remStr). Haluatko varmasti leimata ulos nyt?"
                }
                else -> {
                    if (en) "You have no scheduled shift today. Are you sure you want to clock in?"
                    else "Sinulle ei ole merkitty työvuoroa tälle päivälle. Haluatko varmasti leimata sisään?"
                }
            }"""

CLICK_REPLACEMENT = """        val upcomingShiftStart = if (state != null && !isDemo && state.nextDirection.equals("IN", ignoreCase = true)) {
            findUpcomingShiftStartForClockIn(state)
        } else {
            null
        }
        val earlyClockIn = state != null &&
            !isDemo &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)

        val needConfirm = !isDemo && (
            recentTime != null ||
                completedToday != null ||
                earlyClockOut != null ||
                earlyClockIn
            )
        if (needConfirm) {
            val en = DemoModeHelper.isEnglish(context)
            val root = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            val headerTxt = when {
                recentTime != null -> if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
                completedToday != null -> if (en) "SHIFT ALREADY COMPLETED" else "VUORO JO PÄÄTTYNYT"
                earlyClockOut != null -> if (en) "EARLY CLOCK-OUT" else "AIKAINEN ULOSLEIMAUS"
                upcomingShiftStart != null -> if (en) "EARLY CLOCK-IN" else "AIKAINEN SISÄÄNLEIMAUS"
                else -> if (en) "NO SCHEDULED SHIFT" else "EI SUUNNITELTUA TYÖVUOROA"
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                    else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
                }
                completedToday != null -> {
                    if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                    else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?"
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins, en)
                    if (en) "Your shift does not end until $endStr ($remStr remaining). Are you sure you want to clock out now?"
                    else "Työvuorosi päättyy vasta klo $endStr (jäljellä $remStr). Haluatko varmasti leimata ulos nyt?"
                }
                upcomingShiftStart != null -> {
                    val startStr = upcomingShiftStart.format(FMT_TIME)
                    if (en) "Your shift does not start until $startStr (more than 1.5h away). Clock in now?"
                    else "Työvuorosi alkaa vasta klo $startStr (yli 1,5 h päässä). Leimataanko sisään nyt?"
                }
                else -> {
                    if (en) "You have no scheduled shift today. Are you sure you want to clock in?"
                    else "Sinulle ei ole merkitty työvuoroa tälle päivälle. Haluatko varmasti leimata sisään?"
                }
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


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun isClockInReadyWindow(" not in text and HELPER_TARGET in text:
        text = text.replace(HELPER_TARGET, HELPER_REPLACEMENT, 1)

    if RENDER_TARGET in text:
        text = text.replace(RENDER_TARGET, RENDER_REPLACEMENT, 1)

    if CLICK_TARGET in text:
        text = text.replace(CLICK_TARGET, CLICK_REPLACEMENT, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView: vihreä nappi 1,5 h ennen alkua ja varmistusdialogi aikaiselle sisäänleimaukselle")
        return True
    print("  [OK - jo sovellettu] NativeStampView")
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
    nsv_p = find_file("NativeStampView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeStampView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_stamp_view(nsv_p):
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
