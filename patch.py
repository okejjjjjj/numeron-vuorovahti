#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Näyttää käyttäjän omat toiveet ja niiden tilan (sekä värikoodauksen) viikkokortissa
#   kunkin toivetta koskevan päivän kohdalla
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_RENDER_HEADER = '        fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {\n            itemsHost.removeAllViews()\n            var targetView: View? = null\n            val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }'
NEW_RENDER_HEADER = '        fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {\n            itemsHost.removeAllViews()\n            var targetView: View? = null\n            val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }\n            val combinedMap = buildCombinedDayMap()\n            val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)'

OLD_COMMENTS_END = '                if (entry.comments.isNotEmpty()) {\n                    dayHasContent = true\n                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")\n                            setTextColor(Color.parseColor(cFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }'
NEW_COMMENTS_AND_OWN_REQS = '                if (entry.comments.isNotEmpty()) {\n                    dayHasContent = true\n                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")\n                            setTextColor(Color.parseColor(cFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                val dayDisplayRequests = (\n                    combinedMap[entry.date]\n                        ?: getMemoryMonth(YearMonth.from(entry.date))?.first?.days?.get(entry.date)\n                    )?.requests.orEmpty()\n                val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(\n                    date = entry.date,\n                    displayRequests = dayDisplayRequests,\n                    cachedRequests = cachedUserRequests\n                )\n                mergedDayRequests.forEach { (reqTitle, matchedReq) ->\n                    dayHasContent = true\n                    val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)\n                    val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)\n                    val prefix = if (en) "My request: " else "Oma toive: "\n                    val displayText = if (statusText.isNotEmpty()) {\n                        "$prefix$reqTitle$timeRangeText • $statusText"\n                    } else {\n                        "$prefix$reqTitle$timeRangeText"\n                    }\n                    val (rBg, rBd, rFg) = when {\n                        matchedReq == null -> UiStyleHelper.requestColors(context)\n                        matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)\n                        matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)\n                        matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)\n                        else -> UiStyleHelper.infoColors(context)\n                    }\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = displayText\n                            setTextColor(Color.parseColor(rFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            background = UiStyleHelper.hairlineBg(context, rBg, 8f, rBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                            UiStyleHelper.applyTabularNums(this)\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }'

OLD_EMPTY_CHECK = '                if (entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {'
NEW_EMPTY_CHECK = '                if (entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {'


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


def replace_once(text: str, old: str, new: str, label: str) -> tuple[str, bool]:
    if new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text, False
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1), True
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text, False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    text, c1 = replace_once(text, OLD_RENDER_HEADER, NEW_RENDER_HEADER, "NativeShiftsView: viikkokortin toivevälimuistin haku")
    text, c2 = replace_once(text, OLD_COMMENTS_END, NEW_COMMENTS_AND_OWN_REQS, "NativeShiftsView: omien toiveiden tila ja värikoodaus viikkokorttiin")
    text, c3 = replace_once(text, OLD_EMPTY_CHECK, NEW_EMPTY_CHECK, "NativeShiftsView: tyhjän päivän tarkistus omille toiveille")
    if c1 or c2 or c3:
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
