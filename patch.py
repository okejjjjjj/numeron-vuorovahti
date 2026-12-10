#!/usr/bin/env python3
# Numeron Vuorovahti - Viimeistelykorjaukset: null-turvallisuus, yövuorojen demoleimaus,
# lokalisoitavat merkkijonot & desimaalituntien yhdistäminen (patch.py)
#
# 1. QuickStampActivity.kt:
#    - Poistaa molemmat `cachedState!!`-pakotukset ja käyttää turvallista paikallista muuttujaa.
# 2. DemoModeHelper.kt:
#    - defaultDemoStampHistory(): käyttää OUT-leimauksen päivämääränä vuoron päättymispäivää
#      (ws.end.toLocalDate()), jotta yövuorot kirjautuvat seuraavan aamun päivälle.
#    - applyDemoStampOverridesToShifts(): tukee yövuorojen ulosleimausta seuraavalta päivältä
#      (d + 1 ennen klo 12), kun samalta päivältä ei löydy sisäänleimauksen jälkeistä ulosleimausta.
# 3. values/strings.xml, values-fi/strings.xml, NativeBulletinsSheet.kt & NativeShiftsView.kt:
#    - Siirtää 5 kovakoodattua `if (en)` -käyttöliittymätekstiä merkkijonoresursseihin.
# 4. ShiftDomainUtils.kt, PeriodBalanceManager.kt, ScheduleShareHelper.kt & ShiftAllowanceHelper.kt:
#    - Keskittää desimaalituntien muotoilun (formatHoursDecimal) ShiftDomainUtils-luokkaan
#      ja poistaa tarpeettomiksi jäävät `java.util.Locale`-importit.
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def apply_replacements(path: Path, replacements: list[tuple[str, str]], add_imports: list[str] | None = None) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if add_imports:
        for imp in add_imports:
            text = ensure_import(text, imp)
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


EN_STRINGS_BLOCK = """    <string name="bulletin_open_period_in_calendar">Open period in calendar</string>
    <string name="cal_actual_times_info_header">SHIFT TIMES IN CALENDAR</string>
    <string name="cal_actual_times_info_body_1">Completed shifts are shown with the actual times approved by your supervisor in Numeron.</string>
    <string name="cal_actual_times_info_body_2">If the actual times differ from the original schedule, the original planned shift is shown in the day\\'s details (and the +/- difference when period balance tracking is enabled).</string>
    <string name="cal_actual_times_info_ok">Got it</string>
"""

FI_STRINGS_BLOCK = """    <string name="bulletin_open_period_in_calendar">Avaa jakso kalenterissa</string>
    <string name="cal_actual_times_info_header">TYÖVUOROJEN AJAT KALENTERISSA</string>
    <string name="cal_actual_times_info_body_1">Toteutuneiden työvuorojen kellonajat näkyvät kalenterissa siinä muodossa kuin esihenkilö on ne Numeronissa hyväksynyt.</string>
    <string name="cal_actual_times_info_body_2">Jos toteutunut aika eroaa alkuperäisestä listasta, alkuperäinen suunniteltu vuoro näkyy päivän tiedoissa viikkolistassa (ja saldoseurannan ollessa päällä myös +/- erotus).</string>
    <string name="cal_actual_times_info_ok">Selvä</string>
"""


def patch_strings_xml(path: Path, block: str) -> bool:
    text, nl = read_text_keep_nl(path)
    if 'name="bulletin_open_period_in_calendar"' in text:
        print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
        return False
    if "</resources>" not in text:
        print(f"  [VIRHE] </resources> ei löytynyt: {path}")
        return False
    new_text = text.replace("</resources>", block + "</resources>", 1)
    write_text_keep_nl(path, new_text, nl)
    print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
    return True


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0

    # 1. strings.xml (EN & FI)
    for rel, blk in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS_BLOCK),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS_BLOCK),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, blk):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"

    # 2. QuickStampActivity.kt: remove !!
    p = pkg / "QuickStampActivity.kt"
    if apply_replacements(
        p,
        [
            (
                """            if (!cachedState?.shiftTimes.isNullOrBlank()) {
                val bounds = parseShiftBoundsFromText(cachedState!!.shiftTimes, null)
                if (bounds != null && now.isBefore(bounds.second)) {
                    upcomingStart = bounds.first
                }
            }""",
                """            val cachedShiftTimes = cachedState?.shiftTimes
            if (!cachedShiftTimes.isNullOrBlank()) {
                val bounds = parseShiftBoundsFromText(cachedShiftTimes, null)
                if (bounds != null && now.isBefore(bounds.second)) {
                    upcomingStart = bounds.first
                }
            }""",
            ),
            (
                """            var bounds = if (!cachedState?.shiftTimes.isNullOrBlank()) {
                parseShiftBoundsFromText(cachedState!!.shiftTimes, inDt)
            } else {
                null
            }""",
                """            val cachedOutShiftTimes = cachedState?.shiftTimes
            var bounds = if (!cachedOutShiftTimes.isNullOrBlank()) {
                parseShiftBoundsFromText(cachedOutShiftTimes, inDt)
            } else {
                null
            }""",
            ),
        ],
    ):
        changed += 1

    # 3. DemoModeHelper.kt: overnight shift support in demo stamps
    p = pkg / "DemoModeHelper.kt"
    if apply_replacements(
        p,
        [
            (
                """        for (ws in pastWorks) {
            val dStr = ws.start.toLocalDate().format(FMT_FULL_DATE)
            val sStr = ws.start.toLocalTime().format(FMT_TIME)
            val eStr = ws.end.toLocalTime().format(FMT_TIME)
            rows.add("$dStr | $eStr | OUT")
            rows.add("$dStr | $sStr | IN")
        }""",
                """        for (ws in pastWorks) {
            val startDateStr = ws.start.toLocalDate().format(FMT_FULL_DATE)
            val endDateStr = ws.end.toLocalDate().format(FMT_FULL_DATE)
            val sStr = ws.start.toLocalTime().format(FMT_TIME)
            val eStr = ws.end.toLocalTime().format(FMT_TIME)
            rows.add("$endDateStr | $eStr | OUT")
            rows.add("$startDateStr | $sStr | IN")
        }""",
            ),
            (
                """        val stampsByDate = entries.groupBy { it.first }
        return baseShifts.map { ws ->
            if (ws.isAllDayLeave) return@map ws
            val d = ws.start.toLocalDate()
            val dayStamps = stampsByDate[d] ?: return@map ws
            val inTime = dayStamps.filter { it.third }.minOfOrNull { it.second } ?: return@map ws
            val outTime = dayStamps.filter { !it.third }.maxOfOrNull { it.second } ?: return@map ws
            val newStart = LocalDateTime.of(d, inTime)
            val endDate = if (!outTime.isAfter(inTime)) d.plusDays(1) else d
            val newEnd = LocalDateTime.of(endDate, outTime)
            ws.copy(start = newStart, end = newEnd)
        }""",
                """        val stampsByDate = entries.groupBy { it.first }
        return baseShifts.map { ws ->
            if (ws.isAllDayLeave) return@map ws
            val d = ws.start.toLocalDate()
            val dayStamps = stampsByDate[d] ?: return@map ws
            val inTime = dayStamps.filter { it.third }.minOfOrNull { it.second } ?: return@map ws
            val isOvernightBase = ws.end.toLocalDate().isAfter(d)
            val sameDayOut = dayStamps.filter { !it.third && it.second.isAfter(inTime) }.maxOfOrNull { it.second }
            val nextDayMorningOut = stampsByDate[d.plusDays(1)]
                ?.filter { !it.third && it.second.isBefore(LocalTime.NOON) }
                ?.minOfOrNull { it.second }
            val (endDate, outTime) = when {
                isOvernightBase && nextDayMorningOut != null -> d.plusDays(1) to nextDayMorningOut
                sameDayOut != null -> d to sameDayOut
                nextDayMorningOut != null -> d.plusDays(1) to nextDayMorningOut
                else -> {
                    val fallbackOut = dayStamps.filter { !it.third }.maxOfOrNull { it.second } ?: return@map ws
                    val fallbackDate = if (!fallbackOut.isAfter(inTime)) d.plusDays(1) else d
                    fallbackDate to fallbackOut
                }
            }
            val newStart = LocalDateTime.of(d, inTime)
            val newEnd = LocalDateTime.of(endDate, outTime)
            ws.copy(start = newStart, end = newEnd)
        }""",
            ),
        ],
    ):
        changed += 1

    # 4. NativeBulletinsSheet.kt: use strings.xml
    p = pkg / "NativeBulletinsSheet.kt"
    if apply_replacements(
        p,
        [
            (
                """        if (parsedDeadline != null && onOpenCalendarDate != null) {
            val en = DemoModeHelper.isEnglish(context)
            val btnOpenCal = Button(context).apply {
                text = if (en) "Open period in calendar" else "Avaa jakso kalenterissa\"""",
                """        if (parsedDeadline != null && onOpenCalendarDate != null) {
            val btnOpenCal = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletin_open_period_in_calendar)""",
            ),
        ],
    ):
        changed += 1

    # 5. NativeShiftsView.kt: use strings.xml
    p = pkg / "NativeShiftsView.kt"
    if apply_replacements(
        p,
        [
            (
                """        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "SHIFT TIMES IN CALENDAR" else "TYÖVUOROJEN AJAT KALENTERISSA"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = if (en) {
                    "Completed shifts are shown with the actual times approved by your supervisor in Numeron."
                } else {
                    "Toteutuneiden työvuorojen kellonajat näkyvät kalenterissa siinä muodossa kuin esihenkilö on ne Numeronissa hyväksynyt."
                }
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, dp(8))
            }
        )
        root.addView(
            TextView(context).apply {
                text = if (en) {
                    "If the actual times differ from the original schedule, the original planned shift is shown in the day's details (and the +/- difference when period balance tracking is enabled)."
                } else {
                    "Jos toteutunut aika eroaa alkuperäisestä listasta, alkuperäinen suunniteltu vuoro näkyy päivän tiedoissa viikkolistassa (ja saldoseurannan ollessa päällä myös +/- erotus)."
                }
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, dp(16))
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnOk = Button(context).apply {
            text = if (en) "Got it" else "Selvä\"""",
                """        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_actual_times_info_header)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_actual_times_info_body_1)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, dp(8))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_actual_times_info_body_2)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, dp(16))
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnOk = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.cal_actual_times_info_ok)""",
            ),
        ],
    ):
        changed += 1

    # 6. ShiftDomainUtils.kt: add centralized formatHoursDecimal
    p = pkg / "ShiftDomainUtils.kt"
    sdu_txt = p.read_text(encoding="utf-8")
    if "fun formatHoursDecimal(" not in sdu_txt:
        if apply_replacements(
            p,
            [
                (
                    """    fun shiftDurationMinutes(
        date: LocalDate,
        shift: CalendarDisplayShift,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = shiftDurationMinutes(date, shift.startMinutes, shift.endMinutes, zone)""",
                    """    fun shiftDurationMinutes(
        date: LocalDate,
        shift: CalendarDisplayShift,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = shiftDurationMinutes(date, shift.startMinutes, shift.endMinutes, zone)

    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        return String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", sep)
    }""",
                ),
            ],
            add_imports=["java.util.Locale"],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] ShiftDomainUtils.kt")

    # 7. PeriodBalanceManager.kt: delegate formatHoursDecimal & remove unused Locale import
    p = pkg / "PeriodBalanceManager.kt"
    if apply_replacements(
        p,
        [
            (
                '        val hoursStr = String.format(Locale.US, "%.1f", absMin / 60.0).replace(".", sep)',
                '        val hoursStr = ShiftDomainUtils.formatHoursDecimal(absMin, en)',
            ),
            (
                """    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        return String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", sep)
    }""",
                """    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String =
        ShiftDomainUtils.formatHoursDecimal(totalMinutes, en)""",
            ),
            ("import java.util.Locale\n", ""),
        ],
    ):
        changed += 1

    # 8. ScheduleShareHelper.kt: delegate formatHoursDecimal & remove unused Locale import
    p = pkg / "ScheduleShareHelper.kt"
    if apply_replacements(
        p,
        [
            (
                '            String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", if (en) "." else ",")',
                '            ShiftDomainUtils.formatHoursDecimal(totalMinutes, en)',
            ),
            ("import java.util.Locale\n", ""),
        ],
    ):
        changed += 1

    # 9. ShiftAllowanceHelper.kt: delegate formatHoursDecimal & remove unused Locale import
    p = pkg / "ShiftAllowanceHelper.kt"
    if apply_replacements(
        p,
        [
            (
                '        val dec = String.format(Locale.US, "%.1f", safeMin / 60.0).replace(".", if (en) "." else ",")',
                '        val dec = ShiftDomainUtils.formatHoursDecimal(safeMin, en)',
            ),
            ("import java.util.Locale\n", ""),
        ],
    ):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
