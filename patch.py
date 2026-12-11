#!/usr/bin/env python3
# Numeron Vuorovahti - Peräkkäisten työvuoropätkien niputus (!) sovelluksen kalenteriin & Google-kalenteriin (patch.py)
#
# 1. ShiftDomainUtils.kt:
#    - Lisää `BundledDisplayShift`-mallin ja `bundleConsecutiveDisplayShifts`-funktion, joka niputtaa
#      samana päivänä enintään 15 min välillä peräkkäin olevat vuoropätkät yhdeksi merkinnäksi.
# 2. NativeShiftsGridRenderer.kt:
#    - Piirtää peräkkäiset vuoropätkät kuukausikalenterin päiväsoluun yhtenä palkkina (`(!)`-merkillä),
#      laskee ne kuukausikoosteessa yhdeksi vuoroksi (tunnit osapätkistä) ja huomioi myös yövuorot.
# 3. NativeShiftsView.kt:
#    - Päivittää `computePeriodStats`-laskennan laskemaan niputetut pätkät yhdeksi vuoroksi jakson
#      otsikkopalkissa ja jaksoyhteenvedossa (tunnit edelleen tarkasti osapätkistä).
# 4. NumeronParser.kt:
#    - Lisää `mergeConsecutiveWorkShifts`-funktion ja kutsuu sitä `mergeConsecutiveLeaves`-metodissa,
#      jolloin Google-kalenteri, paikallinen vuorovälimuisti ja kotinäytön widget saavat peräkkäiset
#      pätkät yhtenä `(!)`-tapahtumana osapätkien erittelyllä tapahtuman kuvauksessa.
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


BUNDLE_HELPER_KT = r'''    data class BundledDisplayShift(
        val primary: CalendarDisplayShift,
        val parts: List<CalendarDisplayShift>,
        val isBundled: Boolean
    )

    fun bundleConsecutiveDisplayShifts(
        shifts: List<CalendarDisplayShift>,
        maxGapMinutes: Int = 15
    ): List<BundledDisplayShift> {
        if (shifts.isEmpty()) return emptyList()
        if (shifts.size == 1) {
            val s = shifts.first()
            return listOf(BundledDisplayShift(primary = s, parts = listOf(s), isBundled = false))
        }
        val sorted = shifts.sortedWith(compareBy<CalendarDisplayShift> { it.startMinutes }.thenBy { it.endMinutes })
        val result = ArrayList<BundledDisplayShift>(sorted.size)
        var chain = mutableListOf(sorted.first())

        fun flushChain() {
            if (chain.size == 1) {
                val single = chain.first()
                result.add(BundledDisplayShift(primary = single, parts = listOf(single), isBundled = false))
            } else {
                val first = chain.first()
                val last = chain.last()
                val locs = chain.map { it.location.trim() }.filter { it.isNotEmpty() }.distinct()
                val names = chain.map { it.shiftName.trim() }.filter { it.isNotEmpty() }.distinct()
                val roles = chain.map { it.role.trim() }.filter { it.isNotEmpty() }.distinct()
                val merged = CalendarDisplayShift(
                    startText = first.startText,
                    endText = last.endText,
                    startMinutes = first.startMinutes,
                    endMinutes = last.endMinutes,
                    location = locs.joinToString(" • "),
                    shiftName = names.joinToString(" / "),
                    role = roles.joinToString(" / "),
                    rawTitle = first.rawTitle
                )
                result.add(BundledDisplayShift(primary = merged, parts = chain.toList(), isBundled = true))
            }
        }

        for (i in 1 until sorted.size) {
            val prev = chain.last()
            val next = sorted[i]
            val prevCrossesMidnight = prev.endMinutes < prev.startMinutes
            val gap = next.startMinutes - prev.endMinutes
            if (!prevCrossesMidnight && gap in (-maxGapMinutes)..maxGapMinutes) {
                chain.add(next)
            } else {
                flushChain()
                chain = mutableListOf(next)
            }
        }
        flushChain()
        return result
    }
'''
MERGE_WORK_SHIFTS_KT = r'''    fun mergeConsecutiveWorkShifts(
        rawWorkShifts: List<WorkShift>,
        maxGapMinutes: Long = 15L
    ): List<WorkShift> {
        if (rawWorkShifts.size <= 1) return rawWorkShifts
        val sorted = rawWorkShifts.sortedWith(compareBy<WorkShift> { it.start }.thenBy { it.end })
        val merged = ArrayList<WorkShift>(sorted.size)
        var chain = mutableListOf(sorted.first())
        var chainEnd = sorted.first().end

        fun flushChain() {
            if (chain.size == 1) {
                merged.add(chain.first())
                return
            }
            val first = chain.first()
            val rawBaseTitle = first.title.trim()
                .removeSuffix("(!)")
                .trim()
                .ifEmpty { "Työvuoro" }
            val bundledTitle = "$rawBaseTitle (!)"
            val uniqueLocations = chain.map { it.location.trim() }.filter { it.isNotEmpty() }.distinct()
            val mergedLocation = uniqueLocations.joinToString(" • ")

            val detailLines = ArrayList<String>(chain.size)
            for (part in chain) {
                val timeRange = "${part.start.format(FMT_TIME_H_MM)}–${part.end.format(FMT_TIME_H_MM)}"
                val locText = part.location.trim()
                val descFirst = part.description.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" • ")
                val lineParts = listOf(timeRange, locText, descFirst).filter { it.isNotEmpty() }
                detailLines.add(lineParts.joinToString(" • "))
            }
            merged.add(
                WorkShift(
                    title = bundledTitle,
                    start = first.start,
                    end = chainEnd,
                    isAllDayLeave = false,
                    location = mergedLocation,
                    description = detailLines.joinToString("\n")
                )
            )
        }

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val gapMins = Duration.between(chainEnd, next.start).toMinutes()
            if (gapMins in (-maxGapMinutes)..maxGapMinutes) {
                chain.add(next)
                if (next.end.isAfter(chainEnd)) {
                    chainEnd = next.end
                }
            } else {
                flushChain()
                chain = mutableListOf(next)
                chainEnd = next.end
            }
        }
        flushChain()
        return merged
    }
'''


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun bundleConsecutiveDisplayShifts(" in text:
        print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
        return False

    anchor = "    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String {"
    if anchor not in text:
        print("  [VIRHE] formatHoursDecimal-ankkuria ei löytynyt: ShiftDomainUtils.kt")
        return False
    text = text.replace(anchor, BUNDLE_HELPER_KT + "\n" + anchor, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "bundleConsecutiveDisplayShifts(" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    # 1. Previous Sunday overnight shifts
    old_prev_sun = """        prevSunData?.shifts?.forEach { prevSh ->
            if (ShiftDomainUtils.isOvernightShift(prevSh)) {
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLoc = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val isAddedFromPlan = prevSunBalance?.changeKind == DayShiftChangeKind.ADDED
                val isModifiedShift = prevSunBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                    prevSunDate in movedOrModifiedDates
                val prefix = when {
                    isOtherLoc && isAddedFromPlan -> "↗ + "
                    isOtherLoc && isModifiedShift -> "↗ ~ "
                    isOtherLoc -> "↗ "
                    isAddedFromPlan -> "+ "
                    isModifiedShift -> "~ "
                    else -> ""
                }"""

    new_prev_sun = """        ShiftDomainUtils.bundleConsecutiveDisplayShifts(prevSunData?.shifts.orEmpty()).forEach { bundledPrev ->
            val prevSh = bundledPrev.primary
            if (ShiftDomainUtils.isOvernightShift(prevSh)) {
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLoc = highlightOther && bundledPrev.parts.any { isOtherLocationShift(it, homeUnit) }
                val isAddedFromPlan = prevSunBalance?.changeKind == DayShiftChangeKind.ADDED
                val isModifiedShift = prevSunBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                    prevSunDate in movedOrModifiedDates
                val prefixParts = mutableListOf<String>()
                if (isOtherLoc) prefixParts.add("↗")
                if (bundledPrev.isBundled) prefixParts.add("(!)")
                if (isAddedFromPlan) prefixParts.add("+")
                else if (isModifiedShift) prefixParts.add("~")
                val prefix = if (prefixParts.isEmpty()) "" else "${prefixParts.joinToString(" ")} " """.rstrip()

    if old_prev_sun not in text:
        print("  [VIRHE] prevSunData-ankkuria ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_prev_sun, new_prev_sun, 1)

    # 2. Week overnight shifts
    old_week_night = """            dd?.shifts?.forEach { sh ->
                if (ShiftDomainUtils.isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && isOtherLocationShift(sh, homeUnit)
                    val isAddedFromPlan = db?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = db?.changeKind == DayShiftChangeKind.CHANGED ||
                        d in movedOrModifiedDates
                    val prefix = when {
                        isOtherLoc && isAddedFromPlan -> "↗ + "
                        isOtherLoc && isModifiedShift -> "↗ ~ "
                        isOtherLoc -> "↗ "
                        isAddedFromPlan -> "+ "
                        isModifiedShift -> "~ "
                        else -> ""
                    }"""

    new_week_night = """            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dd?.shifts.orEmpty()).forEach { bundledSh ->
                val sh = bundledSh.primary
                if (ShiftDomainUtils.isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && bundledSh.parts.any { isOtherLocationShift(it, homeUnit) }
                    val isAddedFromPlan = db?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = db?.changeKind == DayShiftChangeKind.CHANGED ||
                        d in movedOrModifiedDates
                    val prefixParts = mutableListOf<String>()
                    if (isOtherLoc) prefixParts.add("↗")
                    if (bundledSh.isBundled) prefixParts.add("(!)")
                    if (isAddedFromPlan) prefixParts.add("+")
                    else if (isModifiedShift) prefixParts.add("~")
                    val prefix = if (prefixParts.isEmpty()) "" else "${prefixParts.joinToString(" ")} " """.rstrip()

    if old_week_night not in text:
        print("  [VIRHE] dd?.shifts overnight-ankkuria ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_week_night, new_week_night, 1)

    # 3. Monthly summary shift counters (bundled = 1 shift, minutes summed from parts)
    old_counts = """            if (isCurrentMonth && dayData != null) {
                for (shift in dayData.shifts) {
                    shiftCount++
                    totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, shift)
                    when (classifyShift(shift)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                }
            }"""

    new_counts = """            if (isCurrentMonth && dayData != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData.shifts)) {
                    shiftCount++
                    for (part in bundled.parts) {
                        totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                }
            }"""

    if old_counts not in text:
        print("  [VIRHE] shiftCount-laskurilohkoa ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_counts, new_counts, 1)

    # 4. Day cell non-overnight badges
    old_day_badges = """            dayData?.shifts?.filter { !ShiftDomainUtils.isOvernightShift(it) }?.forEach { shift ->
                val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)
                val isAddedFromPlan = dayBalance?.changeKind == DayShiftChangeKind.ADDED
                val isModifiedShift = dayBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                    date in movedOrModifiedDates
                val timeLines = "${shift.startText}\\n${shift.endText}"
                val label = when {
                    isOtherLoc && isAddedFromPlan -> "↗ + $timeLines"
                    isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"
                    isOtherLoc -> "↗ $timeLines"
                    isAddedFromPlan -> "+ $timeLines"
                    isModifiedShift -> "~ $timeLines"
                    else -> timeLines
                }"""

    new_day_badges = """            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData?.shifts.orEmpty())
                .filter { !ShiftDomainUtils.isOvernightShift(it.primary) }
                .forEach { bundled ->
                val shift = bundled.primary
                val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLoc = highlightOther && bundled.parts.any { isOtherLocationShift(it, homeUnit) }
                val isAddedFromPlan = dayBalance?.changeKind == DayShiftChangeKind.ADDED
                val isModifiedShift = dayBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                    date in movedOrModifiedDates
                val timeLines = "${shift.startText}\\n${shift.endText}"
                val prefixParts = mutableListOf<String>()
                if (isOtherLoc) prefixParts.add("↗")
                if (bundled.isBundled) prefixParts.add("(!)")
                if (isAddedFromPlan) prefixParts.add("+")
                else if (isModifiedShift) prefixParts.add("~")
                val label = if (prefixParts.isEmpty()) timeLines else "${prefixParts.joinToString(" ")} $timeLines" """.rstrip()

    if old_day_badges not in text:
        print("  [VIRHE] dayData?.shifts badge-lohkoa ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_day_badges, new_day_badges, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "bundleConsecutiveDisplayShifts(day.shifts)" in text:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")
        return False

    old_stats = """            if (day != null) {
                for (shift in day.shifts) {
                    count++
                    mins += ShiftDomainUtils.shiftDurationMinutes(d, shift)
                    when (classifyShift(shift)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> night++
                        ShiftDomainUtils.ShiftCategory.EVENING -> evening++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morning++
                    }
                }
            }"""

    new_stats = """            if (day != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                    count++
                    for (part in bundled.parts) {
                        mins += ShiftDomainUtils.shiftDurationMinutes(d, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> night++
                        ShiftDomainUtils.ShiftCategory.EVENING -> evening++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morning++
                    }
                }
            }"""

    if old_stats not in text:
        print("  [VIRHE] computePeriodStats-lohkoa ei löytynyt: NativeShiftsView.kt")
        return False
    text = text.replace(old_stats, new_stats, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    return False


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun mergeConsecutiveWorkShifts(" in text:
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False

    if "import java.time.Duration" not in text:
        text = text.replace(
            "import java.time.DayOfWeek\n",
            "import java.time.DayOfWeek\nimport java.time.Duration\n",
            1,
        )

    old_merge = """    fun mergeConsecutiveLeaves(rawShifts: List<WorkShift>): List<WorkShift> {
        val workShifts = rawShifts.filter { !it.isAllDayLeave }.toMutableList()"""
    new_merge = (
        MERGE_WORK_SHIFTS_KT
        + "\n    fun mergeConsecutiveLeaves(rawShifts: List<WorkShift>): List<WorkShift> {\n"
        + "        val workShifts = mergeConsecutiveWorkShifts(rawShifts.filter { !it.isAllDayLeave }).toMutableList()"
    )
    if old_merge not in text:
        print("  [VIRHE] mergeConsecutiveLeaves-ankkuria ei löytynyt: NumeronParser.kt")
        return False
    text = text.replace(old_merge, new_merge, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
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
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NumeronParser.kt", patch_numeron_parser),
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
