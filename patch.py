#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt)

import re
import sys
from pathlib import Path

OLD_SPAN_GROUP = '''            val weekRegularKeysByDay = Array(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val map = LinkedHashMap<String, Pair<String, String>>()
                dd?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                    if (!isCredited) {
                        val normTitle = absItem.title
                            .replace(Regex("^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"), "")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                            .lowercase()
                        val k = "${absItem.kind}|$normTitle"
                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind
                    }
                }
                map
            }
            val weekHeaderWeight = IntArray(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val shiftCnt = dd?.shifts?.size ?: 0
                val credCnt = dd?.absences?.count { absItem ->
                    absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                } ?: 0
                shiftCnt * 100 + credCnt
            }

            val weekSpans = mutableListOf<WeekAbsenceSpan>()
            val spannedKeysByDay = Array(7) { HashSet<String>() }
            val seenRunKeys = HashSet<String>()
            val laneOccupancy = mutableListOf<BooleanArray>()

            fun normAbsenceTitle(raw: String): String = raw
                .replace(Regex("^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()

            for (startOff in 0..6) {
                for ((key, pair) in weekRegularKeysByDay[startOff]) {
                    val runTag = "$startOff|$key"
                    if (runTag in seenRunKeys) continue
                    var endOff = startOff
                    while (endOff + 1 <= 6 &&
                        weekRegularKeysByDay[endOff + 1].containsKey(key)
                    ) {
                        endOff++
                        seenRunKeys.add("$endOff|$key")
                    }
                    if (endOff > startOff) {
                        val (spanTitle, spanKind) = pair
                        val targetNorm = normAbsenceTitle(spanTitle)
                        val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()
                        val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()
                        val contLeft = startOff == 0 && prevWeekAbs.any {
                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)
                        }
                        val contRight = endOff == 6 && nextWeekAbs.any {
                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)
                        }
                        var chosenLane = -1
                        for (l in laneOccupancy.indices) {
                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {
                                chosenLane = l
                                break
                            }
                        }
                        if (chosenLane == -1) {
                            chosenLane = laneOccupancy.size
                            laneOccupancy.add(BooleanArray(7))
                        }
                        var anyInMonth = false
                        for (dOff in startOff..endOff) {
                            laneOccupancy[chosenLane][dOff] = true
                            spannedKeysByDay[dOff].add(key)
                            val d = weekDates[dOff]
                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true
                        }
                        weekSpans.add(
                            WeekAbsenceSpan(
                                key = key,
                                title = spanTitle,
                                kind = spanKind,
                                startOffset = startOff,
                                endOffset = endOff,
                                continuesLeft = contLeft,
                                continuesRight = contRight,
                                lane = chosenLane,
                                hasCurrentMonthDay = anyInMonth
                            )
                        )
                    }
                }
            }'''

NEW_SPAN_GROUP = '''            val weekRegularKeysByDay = Array(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val map = LinkedHashMap<String, Pair<String, String>>()
                dd?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                    if (!isCredited) {
                        val normTitle = absItem.title
                            .replace(Regex("""^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"""), "")
                            .replace(Regex("""\\s+"""), " ")
                            .trim()
                            .lowercase()
                        val k = "${absItem.kind}|$normTitle"
                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind
                    }
                }
                map
            }
            val weekHeaderWeight = IntArray(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val shiftCnt = dd?.shifts?.size ?: 0
                val credCnt = dd?.absences?.count { absItem ->
                    absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                } ?: 0
                shiftCnt * 100 + credCnt
            }

            val weekSpans = mutableListOf<WeekAbsenceSpan>()
            val spannedKeysByDay = Array(7) { HashSet<String>() }
            val seenRunKeys = HashSet<String>()
            val laneOccupancy = mutableListOf<BooleanArray>()

            fun normAbsenceTitle(raw: String): String = raw
                .replace(Regex("""^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"""), "")
                .replace(Regex("""\\s+"""), " ")
                .trim()

            for (startOff in 0..6) {
                for ((key, pair) in weekRegularKeysByDay[startOff]) {
                    val runTag = "$startOff|$key"
                    if (runTag in seenRunKeys) continue
                    var endOff = startOff
                    while (endOff + 1 <= 6 &&
                        weekRegularKeysByDay[endOff + 1].containsKey(key)
                    ) {
                        endOff++
                        seenRunKeys.add("$endOff|$key")
                    }
                    if (endOff > startOff) {
                        val (spanTitle, spanKind) = pair
                        val targetNorm = normAbsenceTitle(spanTitle)
                        val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()
                        val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()
                        val contLeft = startOff == 0 && prevWeekAbs.any {
                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)
                        }
                        val contRight = endOff == 6 && nextWeekAbs.any {
                            it.kind == spanKind && normAbsenceTitle(it.title).equals(targetNorm, ignoreCase = true)
                        }
                        var chosenLane = -1
                        for (l in laneOccupancy.indices) {
                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {
                                chosenLane = l
                                break
                            }
                        }
                        if (chosenLane == -1) {
                            chosenLane = laneOccupancy.size
                            laneOccupancy.add(BooleanArray(7))
                        }
                        var anyInMonth = false
                        for (dOff in startOff..endOff) {
                            laneOccupancy[chosenLane][dOff] = true
                            spannedKeysByDay[dOff].add(key)
                            val d = weekDates[dOff]
                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true
                        }
                        weekSpans.add(
                            WeekAbsenceSpan(
                                key = key,
                                title = spanTitle,
                                kind = spanKind,
                                startOffset = startOff,
                                endOffset = endOff,
                                continuesLeft = contLeft,
                                continuesRight = contRight,
                                lane = chosenLane,
                                hasCurrentMonthDay = anyInMonth
                            )
                        )
                    }
                }
            }'''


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
    if NEW_SPAN_GROUP in text:
        print("  [OK - jo sovellettu] NativeShiftsView: poissaolojen avain ja regex-raakamerkkijonot")
        return False
    if OLD_SPAN_GROUP not in text:
        print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView: poissaolojen avain ja regex-raakamerkkijonot")
        return False
    updated = text.replace(OLD_SPAN_GROUP, NEW_SPAN_GROUP, 1)
    write_text_keep_nl(path, updated, nl)
    print("  [PÄIVITETTY] NativeShiftsView: poissaolojen avain ja regex-raakamerkkijonot")
    return True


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
