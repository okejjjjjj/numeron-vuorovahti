#!/usr/bin/env python3
# Numeron Vuorovahti - Kellojen siirron (kesä-/talviaika, DST) huomiointi (patch.py)
# - ShiftDomainUtils.kt:
#   * Lisää resolveShiftZonedBounds(date, startMinutes, endMinutes, zone) ja päivämäärätietoiset
#     shiftDurationMinutes(date, ...) -ylikuormitukset, jotka laskevat todellisen keston ZonedDateTime-erotuksena
#     (esim. 21:00–07:00 yövuoro on kesäaikaan siirryttäessä 9 h ja talviaikaan siirryttäessä 11 h)
# - ShiftAllowanceHelper.kt:
#   * Lisää dstAdjustmentMinutes-kentän ShiftAllowanceSummary-malliin
#   * Laskee haittatyölisät (ilta, yö, lauantai, sunnuntai/pyhä) todellisen kuluneen ajan mukaan
#     ZonedDateTime-siirtymärajat huomioiden
# - ShiftSummaryCardsHelper.kt:
#   * Näyttää haittalisäkortissa erillisen korostusrivin, kun jaksolla/kuukaudella on kellojen siirron ylittävä vuoro
#     ("Kellojen siirto huomioitu: +1 h (talviaika)" / "−1 h (kesäaika)")
#   * Päivittää kortin alahuomautuksen kertomaan, että kellojen siirto on laskelmassa huomioitu
# - PeriodBalanceManager.kt, NativeShiftsView.kt & ScheduleShareHelper.kt:
#   * Käyttävät päivämäärätietoista DST-kestolaskentaa vuorojen kokonaistunneissa, saldolaskennassa,
#     lyhyen lepoajan tarkistuksessa (computeShortRestMinutes) ja vuorolistan jaossa
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import java.time.Duration",
        "import java.time.LocalDateTime",
        "import java.time.LocalTime",
        "import java.time.ZoneId",
        "import java.time.ZonedDateTime",
    ]:
        text = ensure_import_exact(text, imp)

    old_dur = """    fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        shiftDurationMinutes(shift.startMinutes, shift.endMinutes)"""

    new_dur = """    fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        shiftDurationMinutes(shift.startMinutes, shift.endMinutes)

    fun resolveShiftZonedBounds(
        date: LocalDate,
        startMinutes: Int,
        endMinutes: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<ZonedDateTime, ZonedDateTime> {
        val safeStart = startMinutes.coerceIn(0, 24 * 60 - 1)
        val safeEnd = endMinutes.coerceIn(0, 24 * 60)
        val startDt = LocalDateTime.of(date, LocalTime.of(safeStart / 60, safeStart % 60))
        val endDate = if (safeEnd < safeStart || safeEnd == 24 * 60) date.plusDays(1) else date
        val endTime = if (safeEnd == 24 * 60) LocalTime.MIDNIGHT else LocalTime.of(safeEnd / 60, safeEnd % 60)
        val endDt = LocalDateTime.of(endDate, endTime)
        val startZdt = startDt.atZone(zone)
        var endZdt = endDt.atZone(zone)
        if (!endZdt.isAfter(startZdt) && endDt.isAfter(startDt)) {
            endZdt = endZdt.withLaterOffsetAtOverlap()
        }
        return startZdt to endZdt
    }

    fun shiftDurationMinutes(
        date: LocalDate,
        startMinutes: Int,
        endMinutes: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int {
        val (startZdt, endZdt) = resolveShiftZonedBounds(date, startMinutes, endMinutes, zone)
        return Duration.between(startZdt, endZdt).toMinutes().toInt().coerceAtLeast(0)
    }

    fun shiftDurationMinutes(
        date: LocalDate,
        shift: CalendarDisplayShift,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = shiftDurationMinutes(date, shift.startMinutes, shift.endMinutes, zone)"""

    if "fun resolveShiftZonedBounds(" not in text and old_dur in text:
        text = text.replace(old_dur, new_dur, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: ZonedDateTime-pohjainen DST-kestolaskenta")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. ShiftAllowanceHelper.kt
def patch_shift_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import java.time.Duration",
        "import java.time.ZoneId",
    ]:
        text = ensure_import_exact(text, imp)

    old_model = """data class ShiftAllowanceSummary(
    val shiftCount: Int,
    val totalMinutes: Int,
    val eveningMinutes: Int,
    val nightMinutes: Int,
    val saturdayMinutes: Int,
    val sundayMinutes: Int
)"""

    new_model = """data class ShiftAllowanceSummary(
    val shiftCount: Int,
    val totalMinutes: Int,
    val eveningMinutes: Int,
    val nightMinutes: Int,
    val saturdayMinutes: Int,
    val sundayMinutes: Int,
    val dstAdjustmentMinutes: Int = 0
)"""

    if "val dstAdjustmentMinutes: Int = 0" not in text and old_model in text:
        text = text.replace(old_model, new_model, 1)

    old_compute = """    fun computeRangeAllowances(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>
    ): ShiftAllowanceSummary {
        var shiftCount = 0
        var totalMin = 0
        var eveningMin = 0
        var nightMin = 0
        var saturdayMin = 0
        var sundayMin = 0

        var d = startDate
        while (!d.isAfter(endDate)) {
            val shifts = dayMap[d]?.shifts.orEmpty()
            for (shift in shifts) {
                val dur = if (shift.endMinutes >= shift.startMinutes) {
                    shift.endMinutes - shift.startMinutes
                } else {
                    (24 * 60 - shift.startMinutes) + shift.endMinutes
                }
                if (dur <= 0) continue
                shiftCount++
                totalMin += dur

                var curDate = d
                var curMin = shift.startMinutes.coerceIn(0, 24 * 60 - 1)
                var remaining = dur
                while (remaining > 0) {
                    val minsInThisDay = minOf(remaining, 24 * 60 - curMin)
                    val segStart = curMin
                    val segEnd = curMin + minsInThisDay

                    // Iltatyö 18:00–22:00
                    eveningMin += overlap(segStart, segEnd, 18 * 60, 22 * 60)

                    // Yötyö 00:00–07:00 ja 22:00–24:00
                    nightMin += overlap(segStart, segEnd, 0, 7 * 60)
                    nightMin += overlap(segStart, segEnd, 22 * 60, 24 * 60)

                    // Sunnuntai / pyhä / aatto vs. lauantai
                    if (isSundayOrOfficialHoliday(curDate)) {
                        sundayMin += minsInThisDay
                    } else {
                        if (isEveOfSundayOrHoliday(curDate)) {
                            sundayMin += overlap(segStart, segEnd, 18 * 60, 24 * 60)
                        }
                        if (curDate.dayOfWeek == DayOfWeek.SATURDAY) {
                            saturdayMin += overlap(segStart, segEnd, 6 * 60, 18 * 60)
                        }
                    }

                    remaining -= minsInThisDay
                    curDate = curDate.plusDays(1)
                    curMin = 0
                }
            }
            d = d.plusDays(1)
        }

        return ShiftAllowanceSummary(
            shiftCount = shiftCount,
            totalMinutes = totalMin,
            eveningMinutes = eveningMin,
            nightMinutes = nightMin,
            saturdayMinutes = saturdayMin,
            sundayMinutes = sundayMin
        )
    }"""

    new_compute = """    fun computeRangeAllowances(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        zone: ZoneId = ZoneId.systemDefault()
    ): ShiftAllowanceSummary {
        var shiftCount = 0
        var totalMin = 0
        var eveningMin = 0
        var nightMin = 0
        var saturdayMin = 0
        var sundayMin = 0
        var dstAdjMin = 0
        val zoneRules = zone.rules

        var d = startDate
        while (!d.isAfter(endDate)) {
            val shifts = dayMap[d]?.shifts.orEmpty()
            for (shift in shifts) {
                val wallDur = ShiftDomainUtils.shiftDurationMinutes(shift.startMinutes, shift.endMinutes)
                val (startZdt, endZdt) = ShiftDomainUtils.resolveShiftZonedBounds(
                    d,
                    shift.startMinutes,
                    shift.endMinutes,
                    zone
                )
                val dur = Duration.between(startZdt, endZdt).toMinutes().toInt()
                if (dur <= 0) continue
                shiftCount++
                totalMin += dur
                if (wallDur > 0 && dur != wallDur) {
                    dstAdjMin += (dur - wallDur)
                }

                // Käydään vuoro läpi todellisina aikaväleinä pilkkoen keskiyön ja kellojen siirron rajoilta,
                // jolloin jokaisen välin sisällä kellonaika etenee 1:1 todellisen työajan kanssa.
                var cur = startZdt
                while (cur.isBefore(endZdt)) {
                    val curDate = cur.toLocalDate()
                    val nextMidnight = curDate.plusDays(1).atStartOfDay(zone)
                    var segEndZdt = if (nextMidnight.isAfter(cur) && nextMidnight.isBefore(endZdt)) {
                        nextMidnight
                    } else {
                        endZdt
                    }
                    val nextTrans = zoneRules.nextTransition(cur.toInstant())
                    if (nextTrans != null) {
                        val transZdt = nextTrans.instant.atZone(zone)
                        if (transZdt.isAfter(cur) && transZdt.isBefore(segEndZdt)) {
                            segEndZdt = transZdt
                        }
                    }

                    val minsInSeg = Duration.between(cur, segEndZdt).toMinutes().toInt()
                    if (minsInSeg <= 0) break

                    val segStart = cur.hour * 60 + cur.minute
                    val segEnd = (segStart + minsInSeg).coerceAtMost(24 * 60)

                    // Iltatyö 18:00–22:00
                    eveningMin += overlap(segStart, segEnd, 18 * 60, 22 * 60)

                    // Yötyö 00:00–07:00 ja 22:00–24:00
                    nightMin += overlap(segStart, segEnd, 0, 7 * 60)
                    nightMin += overlap(segStart, segEnd, 22 * 60, 24 * 60)

                    // Sunnuntai / pyhä / aatto vs. lauantai
                    if (isSundayOrOfficialHoliday(curDate)) {
                        sundayMin += minsInSeg
                    } else {
                        if (isEveOfSundayOrHoliday(curDate)) {
                            sundayMin += overlap(segStart, segEnd, 18 * 60, 24 * 60)
                        }
                        if (curDate.dayOfWeek == DayOfWeek.SATURDAY) {
                            saturdayMin += overlap(segStart, segEnd, 6 * 60, 18 * 60)
                        }
                    }

                    cur = segEndZdt
                }
            }
            d = d.plusDays(1)
        }

        return ShiftAllowanceSummary(
            shiftCount = shiftCount,
            totalMinutes = totalMin,
            eveningMinutes = eveningMin,
            nightMinutes = nightMin,
            saturdayMinutes = saturdayMin,
            sundayMinutes = sundayMin,
            dstAdjustmentMinutes = dstAdjMin
        )
    }"""

    if "val zoneRules = zone.rules" not in text and old_compute in text:
        text = text.replace(old_compute, new_compute, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftAllowanceHelper.kt: todellisen ajan DST-haittalisälaskenta")
        return True
    print("  [OK - jo sovellettu] ShiftAllowanceHelper.kt")
    return False


# 3. ShiftSummaryCardsHelper.kt
def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_footer = """        box.addView(
            TextView(context).apply {
                text = if (en) {
                    "Calculated from scheduled/worked times without unpaid break deductions."
                } else {
                    "Laskettu kalenterin kellonajoista (ei sisällä mahdollisia palkattomia ruokataukoja)."
                }
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
            }
        )"""

    new_footer = """        if (summary.dstAdjustmentMinutes != 0) {
            val dstDeltaStr = PeriodBalanceManager.formatSignedExact(summary.dstAdjustmentMinutes, en)
            val dstSeasonLabel = if (summary.dstAdjustmentMinutes > 0) {
                if (en) "winter time" else "talviaika"
            } else {
                if (en) "summer time" else "kesäaika"
            }
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            box.addView(
                TextView(context).apply {
                    text = if (en) {
                        "DST change included: $dstDeltaStr ($dstSeasonLabel)"
                    } else {
                        "Kellojen siirto huomioitu: $dstDeltaStr ($dstSeasonLabel)"
                    }
                    setTextColor(Color.parseColor(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                    setPadding(
                        UiStyleHelper.dp(context, 10),
                        UiStyleHelper.dp(context, 5),
                        UiStyleHelper.dp(context, 10),
                        UiStyleHelper.dp(context, 5)
                    )
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = UiStyleHelper.dp(context, 6)
                }
            )
        }

        box.addView(
            TextView(context).apply {
                text = if (en) {
                    "Calculated from calendar times (DST changes included; excludes unpaid breaks)."
                } else {
                    "Laskettu kalenterin kellonajoista (kellojen siirto huomioitu, ei sisällä palkattomia ruokataukoja)."
                }
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
            }
        )"""

    if "summary.dstAdjustmentMinutes != 0" not in text and old_footer in text:
        text = text.replace(old_footer, new_footer, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt: kellojen siirron huomiointi näkyviin haittalisäkortissa")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


# 4. PeriodBalanceManager.kt
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)

    private fun summarizeDayShifts(shifts: List<CalendarDisplayShift>): PlannedDayBaseline? {
        if (shifts.isEmpty()) return null
        val total = shifts.sumOf { shiftDurationMinutes(it) }"""

    new_fn = """    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int =
        ShiftDomainUtils.shiftDurationMinutes(date, shift)

    private fun summarizeDayShifts(date: LocalDate, shifts: List<CalendarDisplayShift>): PlannedDayBaseline? {
        if (shifts.isEmpty()) return null
        val total = shifts.sumOf { shiftDurationMinutes(date, it) }"""

    if "private fun summarizeDayShifts(date: LocalDate," not in text and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    text = text.replace("summarizeDayShifts(day.shifts)", "summarizeDayShifts(d, day.shifts)")
    text = text.replace("val actualMin = shifts.sumOf { shiftDurationMinutes(it) }", "val actualMin = shifts.sumOf { shiftDurationMinutes(d, it) }")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: saldolaskennan kestot huomioivat kellojen siirron")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 5. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.ZonedDateTime")

    old_dur_fn = "    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)"
    new_dur_fn = "    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(date, shift)"
    if old_dur_fn in text:
        text = text.replace(old_dur_fn, new_dur_fn, 1)

    text = text.replace("mins += shiftDurationMinutes(shift)", "mins += shiftDurationMinutes(d, shift)")
    text = text.replace("totalMinutes += shiftDurationMinutes(shift)", "totalMinutes += shiftDurationMinutes(date, shift)")

    old_rest = """        val firstToday = todayShifts.minByOrNull { it.startMinutes } ?: return null
        val firstStartDt = LocalDateTime.of(
            date,
            LocalTime.of((firstToday.startMinutes / 60).coerceIn(0, 23), (firstToday.startMinutes % 60).coerceIn(0, 59))
        )

        var latestPrevEnd: LocalDateTime? = null
        val prevDate = date.minusDays(1)
        combinedMap[prevDate]?.shifts?.forEach { prevShift ->
            val endDate = if (prevShift.endMinutes < prevShift.startMinutes) date else prevDate
            val endDt = LocalDateTime.of(
                endDate,
                LocalTime.of((prevShift.endMinutes / 60).coerceIn(0, 23), (prevShift.endMinutes % 60).coerceIn(0, 59))
            )
            if (!endDt.isAfter(firstStartDt) && (latestPrevEnd == null || endDt.isAfter(latestPrevEnd))) {
                latestPrevEnd = endDt
            }
        }

        val prevEnd = latestPrevEnd ?: return null
        val restMins = Duration.between(prevEnd, firstStartDt).toMinutes()"""

    new_rest = """        val zone = ZoneId.systemDefault()
        val firstToday = todayShifts.minByOrNull { it.startMinutes } ?: return null
        val firstStartZdt = ShiftDomainUtils.resolveShiftZonedBounds(
            date,
            firstToday.startMinutes,
            firstToday.endMinutes,
            zone
        ).first

        var latestPrevEnd: ZonedDateTime? = null
        val prevDate = date.minusDays(1)
        combinedMap[prevDate]?.shifts?.forEach { prevShift ->
            val prevEndZdt = ShiftDomainUtils.resolveShiftZonedBounds(
                prevDate,
                prevShift.startMinutes,
                prevShift.endMinutes,
                zone
            ).second
            if (!prevEndZdt.isAfter(firstStartZdt) && (latestPrevEnd == null || prevEndZdt.isAfter(latestPrevEnd))) {
                latestPrevEnd = prevEndZdt
            }
        }

        val prevEnd = latestPrevEnd ?: return null
        val restMins = Duration.between(prevEnd, firstStartZdt).toMinutes()"""

    if "val firstStartZdt = ShiftDomainUtils.resolveShiftZonedBounds(" not in text and old_rest in text:
        text = text.replace(old_rest, new_rest, 1)

    text = remove_unused_imports(
        text,
        [
            "import java.time.LocalDateTime",
            "import java.time.LocalTime",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: DST-kestolaskenta kuukausi-/jaksotunneissa ja lyhyessä lepoajassa")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 6. ScheduleShareHelper.kt
def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = "    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)"
    new_fn = "    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(date, shift)"
    if old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    text = text.replace("totalMin += shiftDurationMinutes(s)", "totalMin += shiftDurationMinutes(d, s)")
    text = text.replace("totalMinutes += shiftDurationMinutes(shift)", "totalMinutes += shiftDurationMinutes(date, shift)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt: DST-kestolaskenta jaetuissa vuorolistoissa")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("ShiftAllowanceHelper.kt", patch_shift_allowance_helper),
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
