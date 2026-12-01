#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Leimauksen varmistukset (patch_stamp_confirmation_guards.py):
- NativeStampView.kt:
  * Varmistaa sisäänleimauksen, jos käyttäjälle ei ole merkitty suunniteltua työvuoroa
    ("EI SUUNNITELTUA TYÖVUOROA")
  * Varmistaa ulosleimauksen, jos työvuoron päättymiseen on vielä vähintään 30 minuuttia
    ("AIKAINEN ULOSLEIMAUS" – näyttää vuoron päättymisajan ja jäljellä olevan ajan)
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
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_handle_punch = """    private fun handlePunchClick() {
        if (isSubmitting) return
        UiStyleHelper.performTickHaptic(btnPunch, strong = true)

        val state = currentState
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val completedToday = if (state != null && !isDemo) detectCompletedShiftToday(state) else null
        val recentTime = recentStampTimeLabel()
        val needConfirm = !isDemo && (recentTime != null || completedToday != null)
        if (needConfirm) {
            val en = DemoModeHelper.isEnglish(context)
            val root = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            val headerTxt = if (recentTime != null) {
                if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
            } else {
                if (en) "SHIFT ALREADY COMPLETED" else "VUORO JO PÄÄTTYNYT"
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = if (recentTime != null) {
                if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
            } else {
                if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?"
            }"""

    new_handle_punch = """    private fun hasScheduledShiftForClockIn(state: StampingPageState): Boolean {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        if (state.shiftTimes.isNotBlank()) {
            val bounds = parseShiftBounds(state.shiftTimes, null)
            return if (bounds != null) {
                !now.isBefore(bounds.first.minusHours(4)) && now.isBefore(bounds.second)
            } else {
                true
            }
        }
        val shifts = cachedWorkShifts.orEmpty()
        for (s in shifts) {
            if (s.isAllDayLeave) continue
            if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                !now.isBefore(s.start.minusHours(4)) &&
                now.isBefore(s.end)
            ) {
                return true
            }
        }
        return false
    }

    private fun detectEarlyClockOut(state: StampingPageState): Pair<Long, LocalDateTime>? {
        if (!state.nextDirection.equals("OUT", ignoreCase = true)) return null
        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        var bounds = if (state.shiftTimes.isNotBlank()) parseShiftBounds(state.shiftTimes, inDt) else null
        if (bounds == null) {
            val matched = cachedWorkShifts.orEmpty()
                .filter { !it.isAllDayLeave }
                .firstOrNull { s ->
                    if (inDt != null) {
                        abs(Duration.between(s.start, inDt).toMinutes()) <= 4L * 60L
                    } else {
                        !now.isBefore(s.start.minusHours(1)) && now.isBefore(s.end.plusHours(2))
                    }
                }
            if (matched != null) {
                bounds = matched.start to matched.end
            }
        }
        val (_, shiftEnd) = bounds ?: return null
        val remainingMins = Duration.between(now, shiftEnd).toMinutes()
        return if (remainingMins in 30L..(16L * 60L)) {
            remainingMins to shiftEnd
        } else {
            null
        }
    }

    private fun handlePunchClick() {
        if (isSubmitting) return
        UiStyleHelper.performTickHaptic(btnPunch, strong = true)

        val state = currentState
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val completedToday = if (state != null && !isDemo) detectCompletedShiftToday(state) else null
        val recentTime = recentStampTimeLabel()
        val earlyClockOut = if (state != null && !isDemo) detectEarlyClockOut(state) else null
        val noScheduledShiftIn = state != null &&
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

    text = replace_once(text, old_handle_punch, new_handle_punch, "NativeStampView: sisäänleimaus ilman vuoroa & aikainen ulosleimaus (>= 30 min)")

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

    nsv_path = find_file("NativeStampView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeStampView.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {nsv_path}")
    nsv_changed = patch_native_stamp_view(nsv_path)
    if nsv_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=nsv_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
