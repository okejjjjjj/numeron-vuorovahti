#!/usr/bin/env python3
# Numeron Vuorovahti - Ulosleimausnapin harmaannus sisäänleimauksen jälkeen (väri palaa 1,5 h ennen vuoron loppua) (patch.py)
#
# Muutokset:
# 1. NativeStampShiftLogic.kt:
#    - Eriyttää aktiivisen vuoron loppuajan haun apufunktioon `findActiveShiftEndForClockOut(state)`.
#    - Lisää `isClockOutReadyWindow(state)`: palauttaa false, kun ulosleimaukseen on vielä yli 90 min (1,5 h)
#      ja alle 16 h; palauttaa true 90 min ennen loppuaikaa (sekä jos vuoron loppuaika ei ole tiedossa).
#    - Varmistuskyselyn raja (`detectEarlyClockOut`) säilyy 30 minuutissa ennen vuoron päättymistä.
# 2. NativeStampView.kt:
#    - Näyttää ulosleimausnapin harmaana (`EARLY_OUT`) heti sisäänleimauksen jälkeen ja palauttaa
#      punaisen värin (sekä kortin korostusreunan) pehmeällä värianimaatiolla 1,5 h ennen vuoron loppua.
#    - Nappi pysyy klikattavana myös harmaana (ennenaikainen ulosleimaus onnistuu varmistuksen kautta).
#    - Päivittää `renderStateIfChanged`-tarkistuksen (`lastRenderedClockOutReady`) sekä 30 s ajastimen
#      (`liveDurationRunnable` ja `onWindowVisibilityChanged`), jotta väri vaihtuu automaattisesti 1,5 h kohdalla.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


OLD_SHIFT_LOGIC = """internal fun NativeStampView.detectEarlyClockOut(state: StampingPageState): Pair<Long, LocalDateTime>? {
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
    val zone = ZoneId.systemDefault()
    val remainingMins = Duration.between(Instant.now().atZone(zone), shiftEnd.atZone(zone)).toMinutes()
    return if (remainingMins in 30L..(16L * 60L)) {
        remainingMins to shiftEnd
    } else {
        null
    }
}"""

NEW_SHIFT_LOGIC = """internal fun NativeStampView.findActiveShiftEndForClockOut(state: StampingPageState): LocalDateTime? {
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
    return bounds?.second
}

internal fun NativeStampView.isClockOutReadyWindow(state: StampingPageState): Boolean {
    val shiftEnd = findActiveShiftEndForClockOut(state) ?: return true
    val zone = ZoneId.systemDefault()
    val nowZdt = Instant.now().atZone(zone)
    val endZdt = shiftEnd.atZone(zone)
    return nowZdt.isBefore(endZdt.minusHours(16)) || !nowZdt.isBefore(endZdt.minusMinutes(90))
}

internal fun NativeStampView.detectEarlyClockOut(state: StampingPageState): Pair<Long, LocalDateTime>? {
    val shiftEnd = findActiveShiftEndForClockOut(state) ?: return null
    val zone = ZoneId.systemDefault()
    val remainingMins = Duration.between(Instant.now().atZone(zone), shiftEnd.atZone(zone)).toMinutes()
    return if (remainingMins in 30L..(16L * 60L)) {
        remainingMins to shiftEnd
    } else {
        null
    }
}"""


def patch_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal fun NativeStampView.isClockOutReadyWindow(" in text:
        print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
        return False
    if OLD_SHIFT_LOGIC not in text:
        print("  [VIRHE] detectEarlyClockOut-ankkuri puuttuu: NativeStampShiftLogic.kt")
        return False
    text = text.replace(OLD_SHIFT_LOGIC, NEW_SHIFT_LOGIC, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    return False


def patch_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "private var lastRenderedClockOutReady: Boolean? = null" in text and 'mode = "EARLY_OUT"' in text:
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 1. Lisää lastRenderedClockOutReady-kenttä
    a_field = "    private var lastRenderedClockInReady: Boolean? = null\n"
    if "private var lastRenderedClockOutReady: Boolean? = null" not in text:
        if a_field not in text:
            print("  [VIRHE] lastRenderedClockInReady-kenttä puuttuu: NativeStampView.kt")
            return False
        text = text.replace(a_field, a_field + "    private var lastRenderedClockOutReady: Boolean? = null\n", 1)

    # 2. Päivitä liveDurationRunnable tarkistamaan myös ulosleimauksen valmiusikkuna (1,5 h)
    old_ticker = """            if (state != null) {
                if (state.nextDirection.equals("OUT", ignoreCase = true)) {
                    updateWorkingStatusPill()
                } else {
                    renderStateIfChanged(state)
                }
            }"""
    new_ticker = """            if (state != null) {
                renderStateIfChanged(state)
            }"""
    if old_ticker in text:
        text = text.replace(old_ticker, new_ticker, 2)

    # 3. Lisää clockOutReady renderStateIfChanged-tarkistukseen & loadState-nollaukseen
    old_check_var = '        val clockInReady = isDemo || !state.nextDirection.equals("IN", ignoreCase = true) || isClockInReadyWindow(state)\n'
    new_check_var = (
        old_check_var
        + '        val clockOutReady = isDemo || !state.nextDirection.equals("OUT", ignoreCase = true) || isClockOutReadyWindow(state)\n'
    )
    if "val clockOutReady =" not in text:
        if old_check_var not in text:
            print("  [VIRHE] clockInReady-laskenta puuttuu: NativeStampView.kt")
            return False
        text = text.replace(old_check_var, new_check_var, 1)

    old_cond = "            lastRenderedClockInReady == clockInReady &&\n"
    new_cond = old_cond + "            lastRenderedClockOutReady == clockOutReady &&\n"
    if "lastRenderedClockOutReady == clockOutReady" not in text:
        if old_cond not in text:
            print("  [VIRHE] lastRenderedClockInReady == clockInReady puuttuu: NativeStampView.kt")
            return False
        text = text.replace(old_cond, new_cond, 1)

    old_assign = "        lastRenderedClockInReady = clockInReady\n"
    new_assign = old_assign + "        lastRenderedClockOutReady = clockOutReady\n"
    if "lastRenderedClockOutReady = clockOutReady" not in text:
        if old_assign not in text:
            print("  [VIRHE] lastRenderedClockInReady = clockInReady puuttuu: NativeStampView.kt")
            return False
        text = text.replace(old_assign, new_assign, 1)

    old_reset = "            lastRenderedClockInReady = null\n"
    new_reset = old_reset + "            lastRenderedClockOutReady = null\n"
    if "lastRenderedClockOutReady = null" not in text:
        if old_reset not in text:
            print("  [VIRHE] lastRenderedClockInReady = null puuttuu: NativeStampView.kt")
            return False
        text = text.replace(old_reset, new_reset, 1)

    # 4. Harmaanna ulosleimausnappi (EARLY_OUT) sisäänleimauksen jälkeen, kunnes 1,5 h ennen loppua
    old_btn_logic = """        val isUnscheduledIn = !isOutNext && completed == null &&
            !DemoModeHelper.isDemoEnabled(context) &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)
        val isNeutralPunchBtn = !isOutNext && (completed != null || isUnscheduledIn)
        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else UiStyleHelper.onAccentTextHex()
        val punchIcon = UiStyleHelper.tintedIconDrawable(context, punchIconRes, punchIconHex, 19)
        if (punchIcon != null) {
            val ssb = SpannableStringBuilder("  ").append(punchLabel)
            val align = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
            ssb.setSpan(ImageSpan(punchIcon, align), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            btnPunch.text = ssb
        } else {
            btnPunch.text = punchLabel
        }
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            val (outStart, outEnd) = UiStyleHelper.negativeButtonGradient(context)
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = UiStyleHelper.parseColorCached(outStart),
                endColor = UiStyleHelper.parseColorCached(outEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.negativeButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.negativeAccentHex(context),
                strong = true
            )
        } else if (completed != null) {"""

    new_btn_logic = """        val isDemoMode = DemoModeHelper.isDemoEnabled(context)
        val isEarlyOut = isOutNext &&
            !isDemoMode &&
            !isClockOutReadyWindow(state)
        val isUnscheduledIn = !isOutNext && completed == null &&
            !isDemoMode &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)
        val isNeutralPunchBtn = if (isOutNext) isEarlyOut else (completed != null || isUnscheduledIn)
        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else UiStyleHelper.onAccentTextHex()
        val punchIcon = UiStyleHelper.tintedIconDrawable(context, punchIconRes, punchIconHex, 19)
        if (punchIcon != null) {
            val ssb = SpannableStringBuilder("  ").append(punchLabel)
            val align = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
            ssb.setSpan(ImageSpan(punchIcon, align), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            btnPunch.text = ssb
        } else {
            btnPunch.text = punchLabel
        }
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext && isEarlyOut) {
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            val neutRipple = UiStyleHelper.neutralRippleHex(context)
            applyPunchButtonStyle(
                mode = "EARLY_OUT",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = neutRipple,
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    neutRipple,
                    borderHex
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else if (isOutNext) {
            val (outStart, outEnd) = UiStyleHelper.negativeButtonGradient(context)
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = UiStyleHelper.parseColorCached(outStart),
                endColor = UiStyleHelper.parseColorCached(outEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.negativeButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.negativeAccentHex(context),
                strong = true
            )
        } else if (completed != null) {"""

    if old_btn_logic not in text:
        print("  [VIRHE] isUnscheduledIn / isOutNext -ankkuri puuttuu: NativeStampView.kt")
        return False
    text = text.replace(old_btn_logic, new_btn_logic, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("NativeStampShiftLogic.kt", patch_shift_logic),
        ("NativeStampView.kt", patch_stamp_view),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
