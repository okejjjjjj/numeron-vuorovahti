#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py: kuukauden vaihteen yli jatkuvat poissaolot

import re
import sys
from pathlib import Path

OLD_NP_SPAN = '                val spanDays = parseAbsenceSpanDays(item.attr("style"))\n                for (offset in 0 until spanDays) {\n                    val targetDate = date.plusDays(offset.toLong())\n                    if (targetDate.monthValue == currentMonth && targetDate.year == currentYear) {\n                        val list = absencesByDate.getOrPut(targetDate) { mutableListOf() }\n                        if (list.none { it.title.equals(displayTitle, ignoreCase = true) }) {\n                            list.add(CalendarDisplayAbsence(displayTitle, kind, if (offset == 0) spanDays else 1))\n                        }\n                    }\n                }'
NEW_NP_SPAN = '                val spanDays = parseAbsenceSpanDays(item.attr("style"))\n                for (offset in 0 until spanDays) {\n                    val targetDate = date.plusDays(offset.toLong())\n                    val targetYm = YearMonth.from(targetDate)\n                    val curYm = YearMonth.of(currentYear, currentMonth)\n                    if (targetYm == curYm || targetYm == curYm.minusMonths(1) || targetYm == curYm.plusMonths(1)) {\n                        val list = absencesByDate.getOrPut(targetDate) { mutableListOf() }\n                        if (list.none { it.title.equals(displayTitle, ignoreCase = true) }) {\n                            list.add(CalendarDisplayAbsence(displayTitle, kind, if (offset == 0) spanDays else 1))\n                        }\n                    }\n                }'

OLD_NSV_BADGE = '                dayData?.absences?.forEach { absItem ->\n                    val isCredited = absItem.kind == "sick" &&\n                        dayBalance?.isCreditedSick == true &&\n                        dayBalance.plannedStartText.isNotEmpty() &&\n                        dayData.shifts.isEmpty()\n                    val itemKey = "${absItem.kind}|${absItem.title.trim().lowercase()}"\n                    if (!isCredited && itemKey !in spannedKeysByDay[offset]) {\n                        val connectedLeft = prevAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }\n                        val connectedRight = nextAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }\n                        val (bgColor, fgColor) = when (absItem.kind) {\n                            "vacation" -> vacBgColor to Color.WHITE\n                            "sick" -> sickBgColor to Color.WHITE\n                            else -> otherAbsBgColor to otherAbsFgColor\n                        }\n                        val r = dp(5).toFloat()\n                        val rL = if (connectedLeft) 0f else r\n                        val rR = if (connectedRight) 0f else r\n                        val badge = TextView(context).apply {\n                            text = if (connectedLeft && offset > 0) " " else absItem.title\n                            setTextColor(fgColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            maxLines = 1\n                            ellipsize = TextUtils.TruncateAt.END\n                            includeFontPadding = false\n                            background = GradientDrawable().apply {\n                                shape = GradientDrawable.RECTANGLE\n                                setColor(bgColor)\n                                cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)\n                            }\n                            setPadding(if (connectedLeft && offset > 0) 0 else dp(3), dp(2), if (connectedRight && offset < 6) 0 else dp(3), dp(2))\n                            alpha = contentAlpha\n                        }\n                        cell.addView(\n                            badge,\n                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                                bottomMargin = dp(2)\n                            }\n                        )\n                    }\n                }\n'
NEW_NSV_BADGE = '                dayData?.absences?.forEach { absItem ->\n                    val isCredited = absItem.kind == "sick" &&\n                        dayBalance?.isCreditedSick == true &&\n                        dayBalance.plannedStartText.isNotEmpty() &&\n                        dayData.shifts.isEmpty()\n                    val itemNormTitle = normAbsenceKeyTitle(absItem.title)\n                    val itemKey = "${absItem.kind}|$itemNormTitle"\n                    if (!isCredited && itemKey !in spannedKeysByDay[offset]) {\n                        val connectedLeft = prevAbsences.any {\n                            normAbsenceKeyTitle(it.title) == itemNormTitle\n                        }\n                        val connectedRight = nextAbsences.any {\n                            normAbsenceKeyTitle(it.title) == itemNormTitle\n                        }\n                        val (bgColor, fgColor) = when (absItem.kind) {\n                            "vacation" -> vacBgColor to Color.WHITE\n                            "sick" -> sickBgColor to Color.WHITE\n                            else -> otherAbsBgColor to otherAbsFgColor\n                        }\n                        val r = dp(5).toFloat()\n                        val rL = if (connectedLeft) 0f else r\n                        val rR = if (connectedRight) 0f else r\n                        val badge = TextView(context).apply {\n                            text = if (connectedLeft && offset > 0) " " else absItem.title\n                            setTextColor(fgColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            maxLines = 1\n                            ellipsize = TextUtils.TruncateAt.END\n                            includeFontPadding = false\n                            background = GradientDrawable().apply {\n                                shape = GradientDrawable.RECTANGLE\n                                setColor(bgColor)\n                                cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)\n                            }\n                            setPadding(if (connectedLeft && offset > 0) 0 else dp(3), dp(2), if (connectedRight && offset < 6) 0 else dp(3), dp(2))\n                            alpha = contentAlpha\n                        }\n                        cell.addView(\n                            badge,\n                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                                bottomMargin = dp(2)\n                            }\n                        )\n                    }\n                }\n\n'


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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1)
    if new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_NP_SPAN, NEW_NP_SPAN, "NumeronParser: salli poissaolopäivät viereisen kuukauden puolelle")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_NSV_BADGE, NEW_NSV_BADGE, "NativeShiftsView: normalisoitu poissaoloavain ja reunajatkuvuus")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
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
    for fn, handler in [
        ("NumeronParser.kt", patch_numeron_parser),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        p = find_file(fn)
        if p is not None:
            print(f"Käsitellään: {p}")
            if handler(p):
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
