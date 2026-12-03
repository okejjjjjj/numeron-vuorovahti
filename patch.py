#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Poistaa päällekkäisen vanhan PeriodNumbering- ja resolvePeriodNumbering-lohkon
# - Varmistaa enemmistöpäiväsääntöön perustuvan PeriodNumbering-, majorityYearOfPeriod- ja resolvePeriodNumbering-toteutuksen
# - Varmistaa muodon "Lista <nro>/<vuosi> (<pvm>)" ("List <nro>/<vuosi> (<pvm>)") kalenterissa ja jaksokortissa
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_DUPLICATE_BLOCK = '    private data class PeriodNumbering(\n        val numberText: String,\n        val year: Int,\n        val isUncertain: Boolean\n    )\n\n    private fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {\n        val defaultAnchor = LocalDate.of(2026, 12, 28)\n        val idxFromAnchor = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, periodStart), PERIOD_DAYS)\n        val listYear = if (periodEnd.monthValue == 1 && periodEnd.dayOfMonth <= 21) periodEnd.year else periodStart.year\n\n        if (anchorMonday == defaultAnchor) {\n            if (idxFromAnchor >= 0L && listYear == 2027) {\n                val num = (idxFromAnchor + 1L).coerceAtLeast(1L)\n                return PeriodNumbering(\n                    numberText = num.toString(),\n                    year = 2027,\n                    isUncertain = false\n                )\n            }\n            return PeriodNumbering(\n                numberText = "?",\n                year = listYear,\n                isUncertain = true\n            )\n        }\n\n        val uncertain = idxFromAnchor < 0L\n        val numStr = if (uncertain) "?" else (idxFromAnchor + 1L).coerceAtLeast(1L).toString()\n        return PeriodNumbering(\n            numberText = numStr,\n            year = listYear,\n            isUncertain = uncertain\n        )\n    }\n\n'
CLEAN_BLOCK = '    private data class PeriodNumbering(\n        val number: Int,\n        val year: Int\n    ) {\n        val numberText: String get() = number.toString()\n    }\n\n    private fun majorityYearOfPeriod(periodStart: LocalDate): Int {\n        var countStartYear = 0\n        val startYear = periodStart.year\n        for (offset in 0 until PERIOD_DAYS.toInt()) {\n            if (periodStart.plusDays(offset.toLong()).year == startYear) {\n                countStartYear++\n            }\n        }\n        return if (countStartYear * 2 >= PERIOD_DAYS.toInt()) startYear else startYear + 1\n    }\n\n    private fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {\n        val k = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, periodStart), PERIOD_DAYS)\n        val targetYear = majorityYearOfPeriod(periodStart)\n        var firstKInYear = k\n        while (majorityYearOfPeriod(anchorMonday.plusDays((firstKInYear - 1L) * PERIOD_DAYS)) == targetYear) {\n            firstKInYear--\n        }\n        val num = ((k - firstKInYear) + 1L).coerceAtLeast(1L).toInt()\n        return PeriodNumbering(\n            number = num,\n            year = targetYear\n        )\n    }\n'
ANCHOR_INSERT_TARGET = '    private fun resolvePeriodAnchorMonday(): LocalDate {'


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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if OLD_DUPLICATE_BLOCK in text:
        text = text.replace(OLD_DUPLICATE_BLOCK, "", 1)
        print("  [PÄIVITETTY] NativeShiftsView: poistettu päällekkäinen vanha PeriodNumbering/resolvePeriodNumbering-lohko")

    if "private fun majorityYearOfPeriod(" not in text and ANCHOR_INSERT_TARGET in text:
        text = text.replace(ANCHOR_INSERT_TARGET, CLEAN_BLOCK + "\n" + ANCHOR_INSERT_TARGET, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty majorityYearOfPeriod- ja resolvePeriodNumbering-logiikka")
    else:
        print("  [OK - jo paikallaan] NativeShiftsView: majorityYearOfPeriod- ja resolvePeriodNumbering-logiikka")

    old_bar_space = re.sub(
        r'("List\s+\$\{pNum\.numberText\})\s+(\$\{pNum\.year\}\s+\(\$shortRange\)")',
        r"\1/\2",
        text,
    )
    if old_bar_space != text:
        text = old_bar_space
        print("  [PÄIVITETTY] NativeShiftsView: väliotsikon kauttaviiva korjattu")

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
    nsv_p = find_file("NativeShiftsView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_shifts_view(nsv_p):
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
