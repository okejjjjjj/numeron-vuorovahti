#!/usr/bin/env python3
"""
Numeron Vuorovahti – NativeStampView.kt:
- Korjaa isDemo-viittauksen renderState-metodissa
- Neutraalimpi sisäänleimausnappi, kun tänään ei ole suunniteltua työvuoroa
- Varmistaa seuraavan työvuoron haun myös kuukausivälimuistista tarvittaessa
- Nostaa versionCode +1 ja versionName +1 build.gradle.kts-tiedostossa vain muuttuessa
"""

import re
import sys
from pathlib import Path

OLD_ELSE_IN = '        } else {\n            applyPunchButtonStyle(\n                mode = "IN",\n                startColor = Color.parseColor("#16A34A"),\n                endColor = Color.parseColor("#15803D"),\n                textColor = Color.WHITE,\n                rippleHex = "#44FFFFFF",\n                strokeHex = "#26FFFFFF",\n                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)\n            )\n            stampCard.background = UiStyleHelper.cardCornerAccentBg(\n                context = context,\n                fillHex = stampCardHex,\n                radiusDp = 16f,\n                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",\n                strong = true\n            )\n        }'

NEW_ELSE_IN = '        } else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals("IN", ignoreCase = true) && !hasScheduledShiftForClockIn(state)) {\n            val neutralColor = Color.parseColor(UiStyleHelper.headerCellHex(context))\n            val borderHex = UiStyleHelper.borderHex(context)\n            applyPunchButtonStyle(\n                mode = "UNSCHEDULED_IN",\n                startColor = neutralColor,\n                endColor = neutralColor,\n                textColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context)),\n                rippleHex = "#2294A3B8",\n                strokeHex = borderHex,\n                finalDrawable = UiStyleHelper.rippleHairlineBg(\n                    context,\n                    UiStyleHelper.headerCellHex(context),\n                    12f,\n                    "#2294A3B8",\n                    borderHex\n                )\n            )\n            stampCard.background = UiStyleHelper.cardCornerAccentBg(\n                context = context,\n                fillHex = stampCardHex,\n                radiusDp = 16f,\n                accentHex = UiStyleHelper.accentHex(context),\n                strong = false\n            )\n        } else {\n            applyPunchButtonStyle(\n                mode = "IN",\n                startColor = Color.parseColor("#16A34A"),\n                endColor = Color.parseColor("#15803D"),\n                textColor = Color.WHITE,\n                rippleHex = "#44FFFFFF",\n                strokeHex = "#26FFFFFF",\n                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)\n            )\n            stampCard.background = UiStyleHelper.cardCornerAccentBg(\n                context = context,\n                fillHex = stampCardHex,\n                radiusDp = 16f,\n                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",\n                strong = true\n            )\n        }'

OLD_FIND_NEXT = '    private fun findNextUpcomingShiftText(preloadedShifts: List<WorkShift>? = null): String? {\n        val en = DemoModeHelper.isEnglish(context)\n        val shifts = preloadedShifts ?: if (DemoModeHelper.isDemoEnabled(context)) {\n            DemoModeHelper.generateDemoWorkShifts(context)\n        } else {\n            CalendarSyncHelper.loadCachedShifts(context)\n        } ?: return null\n\n        val now = LocalDateTime.now()\n        val next = shifts\n            .filter { !it.isAllDayLeave && it.start.isAfter(now) }\n            .minByOrNull { it.start }\n            ?: return null\n\n        val dow = (if (en) EN_DOW else FI_DOW)[next.start.dayOfWeek.value - 1]\n        val datePart = next.start.format(FMT_SHORT_DATE)\n        val timePart = "${next.start.format(FMT_TIME)}–${next.end.format(FMT_TIME)}"\n        val locPart = next.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()\n        return if (en) {\n            "Next shift: $dow $datePart $timePart$locPart"\n        } else {\n            "Seuraava vuoro: $dow $datePart klo $timePart$locPart"\n        }\n    }'

NEW_FIND_NEXT = '    private fun findNextUpcomingShiftText(preloadedShifts: List<WorkShift>? = null): String? {\n        val en = DemoModeHelper.isEnglish(context)\n        val now = LocalDateTime.now()\n        val shifts = preloadedShifts ?: if (DemoModeHelper.isDemoEnabled(context)) {\n            DemoModeHelper.generateDemoWorkShifts(context)\n        } else {\n            CalendarSyncHelper.loadCachedShifts(context)\n        }\n\n        val nextFromShifts = shifts\n            ?.filter { !it.isAllDayLeave && it.start.isAfter(now) }\n            ?.minByOrNull { it.start }\n\n        if (nextFromShifts != null) {\n            val dow = (if (en) EN_DOW else FI_DOW)[nextFromShifts.start.dayOfWeek.value - 1]\n            val datePart = nextFromShifts.start.format(FMT_SHORT_DATE)\n            val timePart = "${nextFromShifts.start.format(FMT_TIME)}–${nextFromShifts.end.format(FMT_TIME)}"\n            val locPart = nextFromShifts.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()\n            return if (en) {\n                "Next shift: $dow $datePart $timePart$locPart"\n            } else {\n                "Seuraava vuoro: $dow $datePart klo $timePart$locPart"\n            }\n        }\n\n        if (!DemoModeHelper.isDemoEnabled(context)) {\n            val today = now.toLocalDate()\n            val months = listOf(java.time.YearMonth.from(today), java.time.YearMonth.from(today).plusMonths(1))\n            var bestDt: LocalDateTime? = null\n            var bestLabel = ""\n            for (ym in months) {\n                val monthCache = NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue\n                for ((d, day) in monthCache.days) {\n                    if (d.isBefore(today)) continue\n                    for (sh in day.shifts) {\n                        val sTime = try {\n                            val parts = sh.startText.split(":")\n                            LocalTime.of(parts[0].toInt(), parts[1].toInt())\n                        } catch (_: Exception) {\n                            null\n                        } ?: continue\n                        val eTime = try {\n                            val parts = sh.endText.split(":")\n                            LocalTime.of(parts[0].toInt(), parts[1].toInt())\n                        } catch (_: Exception) {\n                            null\n                        }\n                        val dt = LocalDateTime.of(d, sTime)\n                        if (dt.isAfter(now) && (bestDt == null || dt.isBefore(bestDt))) {\n                            bestDt = dt\n                            val dow = (if (en) EN_DOW else FI_DOW)[d.dayOfWeek.value - 1]\n                            val datePart = d.format(FMT_SHORT_DATE)\n                            val endStr = eTime?.format(FMT_TIME) ?: sh.endText\n                            val timePart = "${sTime.format(FMT_TIME)}–$endStr"\n                            val locPart = sh.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()\n                            bestLabel = if (en) {\n                                "Next shift: $dow $datePart $timePart$locPart"\n                            } else {\n                                "Seuraava vuoro: $dow $datePart klo $timePart$locPart"\n                            }\n                        }\n                    }\n                }\n            }\n            if (bestDt != null && bestLabel.isNotEmpty()) {\n                return bestLabel\n            }\n        }\n        return null\n    }'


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

    # Fix accidental `isDemo` reference if present
    broken_cond = "} else if (!isDemo && state.nextDirection.equals(\"IN\", ignoreCase = true) && !hasScheduledShiftForClockIn(state)) {"
    fixed_cond = "} else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals(\"IN\", ignoreCase = true) && !hasScheduledShiftForClockIn(state)) {"
    if broken_cond in text:
        text = text.replace(broken_cond, fixed_cond, 1)
        print("  [KORJATTU] isDemo -> DemoModeHelper.isDemoEnabled(context)")

    if 'mode = "UNSCHEDULED_IN"' in text:
        print("  [OK - jo sovellettu] neutraali leimausnappi ilman suunniteltua vuoroa")
    elif OLD_ELSE_IN in text:
        text = text.replace(OLD_ELSE_IN, NEW_ELSE_IN, 1)
        print("  [PÄIVITETTY] neutraali leimausnappi ilman suunniteltua vuoroa")
    else:
        print("  [VAROITUS] leimausnapin kohdetta ei löytynyt")

    if "val monthCache = NumeronApiClient.loadMonthDisplayCache(" in text:
        print("  [OK - jo sovellettu] kuukausivälimuistin haku seuraavalle vuorolle")
    elif OLD_FIND_NEXT in text:
        text = text.replace(OLD_FIND_NEXT, NEW_FIND_NEXT, 1)
        print("  [PÄIVITETTY] kuukausivälimuistin haku seuraavalle vuorolle")
    else:
        print("  [VAROITUS] findNextUpcomingShiftText-kohdetta ei löytynyt")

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
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_path = find_file("NativeStampView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeStampView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_path}")
    if patch_native_stamp_view(nsv_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
