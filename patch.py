#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Korjaa Kotlin-regexien escape-merkkivirheen (Illegal escape: '\d' / '\s') käyttämällä
  Kotlin-raakamerkkijonoja
- Normalisoi poissaolojen yhdistämisavaimen ja reunajatkuvuuden kuun- ja viikkovaihteissa
- Varmistaa poissaolopalkkien (spanTv) requestLayout- ja post-päivityksen
- Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä
"""

import re
import sys
from pathlib import Path

OLD_SPAN_GROUP = '            val weekRegularKeysByDay = Array(7) { off ->\n                val dd = weekDayData[off]\n                val db = weekDayBalances[off]\n                val map = LinkedHashMap<String, Pair<String, String>>()\n                dd?.absences?.forEach { absItem ->\n                    val isCredited = absItem.kind == "sick" &&\n                        db?.isCreditedSick == true &&\n                        db.plannedStartText.isNotEmpty() &&\n                        dd.shifts.isEmpty()\n                    if (!isCredited) {\n                        val k = "${absItem.kind}|${absItem.title.trim().lowercase()}"\n                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind\n                    }\n                }\n                map\n            }\n            val weekHeaderWeight = IntArray(7) { off ->\n                val dd = weekDayData[off]\n                val db = weekDayBalances[off]\n                val shiftCnt = dd?.shifts?.size ?: 0\n                val credCnt = dd?.absences?.count { absItem ->\n                    absItem.kind == "sick" &&\n                        db?.isCreditedSick == true &&\n                        db.plannedStartText.isNotEmpty() &&\n                        dd.shifts.isEmpty()\n                } ?: 0\n                shiftCnt * 100 + credCnt\n            }\n\n            val weekSpans = mutableListOf<WeekAbsenceSpan>()\n            val spannedKeysByDay = Array(7) { HashSet<String>() }\n            val seenRunKeys = HashSet<String>()\n            val laneOccupancy = mutableListOf<BooleanArray>()\n\n            for (startOff in 0..6) {\n                for ((key, pair) in weekRegularKeysByDay[startOff]) {\n                    val runTag = "$startOff|$key"\n                    if (runTag in seenRunKeys) continue\n                    var endOff = startOff\n                    while (endOff + 1 <= 6 &&\n                        weekRegularKeysByDay[endOff + 1].containsKey(key)\n                    ) {\n                        endOff++\n                        seenRunKeys.add("$endOff|$key")\n                    }\n                    if (endOff > startOff) {\n                        val (spanTitle, spanKind) = pair\n                        val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()\n                        val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()\n                        val contLeft = startOff == 0 && prevWeekAbs.any {\n                            it.kind == spanKind && it.title.trim().equals(spanTitle.trim(), ignoreCase = true)\n                        }\n                        val contRight = endOff == 6 && nextWeekAbs.any {\n                            it.kind == spanKind && it.title.trim().equals(spanTitle.trim(), ignoreCase = true)\n                        }\n                        var chosenLane = -1\n                        for (l in laneOccupancy.indices) {\n                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {\n                                chosenLane = l\n                                break\n                            }\n                        }\n                        if (chosenLane == -1) {\n                            chosenLane = laneOccupancy.size\n                            laneOccupancy.add(BooleanArray(7))\n                        }\n                        var anyInMonth = false\n                        for (dOff in startOff..endOff) {\n                            laneOccupancy[chosenLane][dOff] = true\n                            spannedKeysByDay[dOff].add(key)\n                            val d = weekDates[dOff]\n                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true\n                        }\n                        weekSpans.add(\n                            WeekAbsenceSpan(\n                                key = key,\n                                title = spanTitle,\n                                kind = spanKind,\n                                startOffset = startOff,\n                                endOffset = endOff,\n                                continuesLeft = contLeft,\n                                continuesRight = contRight,\n                                lane = chosenLane,\n                                hasCurrentMonthDay = anyInMonth\n                            )\n                        )\n                    }\n                }\n            }\n'
NEW_SPAN_GROUP = '            val weekRegularKeysByDay = Array(7) { off ->\n                val dd = weekDayData[off]\n                val db = weekDayBalances[off]\n                val map = LinkedHashMap<String, Pair<String, String>>()\n                dd?.absences?.forEach { absItem ->\n                    val isCredited = absItem.kind == "sick" &&\n                        db?.isCreditedSick == true &&\n                        db.plannedStartText.isNotEmpty() &&\n                        dd.shifts.isEmpty()\n                    if (!isCredited) {\n                        val normTitle = absItem.title\n                            .replace(Regex("""^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"""), "")\n                            .replace(Regex("""\\s+"""), " ")\n                            .trim()\n                            .lowercase()\n                        val k = "${absItem.kind}|$normTitle"\n                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind\n                    }\n                }\n                map\n            }\n            val weekHeaderWeight = IntArray(7) { off ->\n                val dd = weekDayData[off]\n                val db = weekDayBalances[off]\n                val shiftCnt = dd?.shifts?.size ?: 0\n                val credCnt = dd?.absences?.count { absItem ->\n                    absItem.kind == "sick" &&\n                        db?.isCreditedSick == true &&\n                        db.plannedStartText.isNotEmpty() &&\n                        dd.shifts.isEmpty()\n                } ?: 0\n                shiftCnt * 100 + credCnt\n            }\n\n            val weekSpans = mutableListOf<WeekAbsenceSpan>()\n            val spannedKeysByDay = Array(7) { HashSet<String>() }\n            val seenRunKeys = HashSet<String>()\n            val laneOccupancy = mutableListOf<BooleanArray>()\n\n            fun normAbsenceTitle(raw: String): String = raw\n                .replace(Regex("""^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"""), "")\n                .replace(Regex("""\\s+"""), " ")\n                .trim()\n\n            for (startOff in 0..6) {\n                for ((key, pair) in weekRegularKeysByDay[startOff]) {\n                    val runTag = "$startOff|$key"\n                    if (runTag in seenRunKeys) continue\n                    var endOff = startOff\n                    while (endOff + 1 <= 6 &&\n                        weekRegularKeysByDay[endOff + 1].containsKey(key)\n                    ) {\n                        endOff++\n                        seenRunKeys.add("$endOff|$key")\n                    }\n                    if (endOff > startOff) {\n                        val (spanTitle, spanKind) = pair\n                        val targetNorm = normAbsenceTitle(spanTitle)\n                        val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()\n                        val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()\n                        val contLeft = startOff == 0 && prevWeekAbs.any {\n                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)\n                        }\n                        val contRight = endOff == 6 && nextWeekAbs.any {\n                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)\n                        }\n                        var chosenLane = -1\n                        for (l in laneOccupancy.indices) {\n                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {\n                                chosenLane = l\n                                break\n                            }\n                        }\n                        if (chosenLane == -1) {\n                            chosenLane = laneOccupancy.size\n                            laneOccupancy.add(BooleanArray(7))\n                        }\n                        var anyInMonth = false\n                        for (dOff in startOff..endOff) {\n                            laneOccupancy[chosenLane][dOff] = true\n                            spannedKeysByDay[dOff].add(key)\n                            val d = weekDates[dOff]\n                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true\n                        }\n                        weekSpans.add(\n                            WeekAbsenceSpan(\n                                key = key,\n                                title = spanTitle,\n                                kind = spanKind,\n                                startOffset = startOff,\n                                endOffset = endOff,\n                                continuesLeft = contLeft,\n                                continuesRight = contRight,\n                                lane = chosenLane,\n                                hasCurrentMonthDay = anyInMonth\n                            )\n                        )\n                    }\n                }\n            }'

OLD_LISTENER = '                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->\n                    val insetPx = dp(2)\n                    for ((span, spanTv, placeholder) in spanBindings) {\n                        val startCell = dayCells[span.startOffset] ?: continue\n                        val endCell = dayCells[span.endOffset] ?: continue\n                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx\n                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx\n                        val targetW = (rightPx - leftPx).coerceAtLeast(0)\n                        val targetH = placeholder.height\n                        val topPx = row.top + startCell.top + placeholder.top\n                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                            }\n                            spanTv.measure(\n                                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                            )\n                            spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }\n                    }\n                }\n'
NEW_LISTENER = '                val applySpanBounds: () -> Unit = {\n                    val insetPx = dp(2)\n                    for ((span, spanTv, placeholder) in spanBindings) {\n                        val startCell = dayCells[span.startOffset] ?: continue\n                        val endCell = dayCells[span.endOffset] ?: continue\n                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx\n                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx\n                        val targetW = (rightPx - leftPx).coerceAtLeast(0)\n                        val targetH = placeholder.height\n                        val topPx = row.top + startCell.top + placeholder.top\n                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                                spanTv.requestLayout()\n                            }\n                            spanTv.measure(\n                                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                            )\n                            spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }\n                    }\n                }\n                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->\n                    applySpanBounds()\n                    row.post { applySpanBounds() }\n                }\n                weekFrame.post { applySpanBounds() }'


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
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, OLD_SPAN_GROUP, NEW_SPAN_GROUP, "NativeShiftsView: kuunrajan yli jatkuvien poissaolojen avain ja reunajatkuvuus")
    text = replace_once(text, OLD_LISTENER, NEW_LISTENER, "NativeShiftsView: poissaolopalkin requestLayout ja post-asettelu")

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
    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_path}")
    if patch_native_shifts_view(nsv_path):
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
