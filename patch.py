#!/usr/bin/env python3
# Numeron Vuorovahti - Kalenterin kuukausikoostekortti myös toiveille ja tyhjälle kuukaudelle (patch.py)
#
# 1. ShiftSummaryCardsHelper.kt:
#    - Erottaa kuukauden/aikavälin toiveiden keräämisen (collectRangeRequests) ja
#      tilajakauman muotoilun (formatRequestStatusBreakdown) omiksi apumetodeiksi
#    - Sallii showAllowanceBottomSheet()-metodille nullable-parametrin summary: ShiftAllowanceSummary?,
#      jolloin pelkkien toiveiden kuukaudessa näytetään suoraan "ESITETYT TOIVEET JA TILA"
#      ilman tyhjää haittatyölisälaatikkoa
# 2. NativeShiftsView.kt:
#    - Lisää lastMonthRequestCount-kentän ja sallii monthSummaryCard-kortin avaamisen
#      myös silloin, kun vuoroja on 0 mutta toiveita on >= 1
# 3. NativeShiftsGridRenderer.kt:
#    - Kun vuoroja = 0 ja toiveita > 0: näyttää kortissa toiveiden määrän, tilajakauman ja "Toiveet >"
#    - Kun vuoroja = 0 ja toiveita = 0: näyttää passiivisen kortin "Ei vuoroja tai toiveita"
#      (himmeämpi teksti, ei nuolta/vihjettä, ei klikattavuutta)
# 4. values-fi/strings.xml & values/strings.xml:
#    - Lisää merkkijonon shifts_month_empty ("Ei vuoroja tai toiveita" / "No shifts or requests")
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


# 1. ShiftSummaryCardsHelper.kt
def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_req_head = """    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)

        val overlappingCached = cachedReqs.filter { item ->
            val fromD = item.dateFrom ?: return@filter false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(rangeStart) && !fromD.isAfter(rangeEnd)
        }.sortedBy { it.dateFrom ?: LocalDate.MAX }

        data class RangeReqEntry(
            val label: String,
            val detail: String,
            val statusCode: Int? = null,
            val targetDate: LocalDate,
            val endDate: LocalDate? = null
        )

        val entries = mutableListOf<RangeReqEntry>()

        for (item in overlappingCached) {
            val fromD = item.dateFrom ?: continue
            val toD = item.dateTo ?: fromD
            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD
            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD
            val dateRangeStr = if (clampedStart == clampedEnd) {
                clampedStart.format(FMT_SHORT_DATE)
            } else {
                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"
            }
            val timeStr = ShiftRequestsHelper.formatTimeRange(item)
            val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
            val detailParts = mutableListOf<String>()
            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())
            if (statusStr.isNotEmpty()) detailParts.add(statusStr)

            entries.add(
                RangeReqEntry(
                    label = "$dateRangeStr • ${item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }}",
                    detail = detailParts.joinToString(" • "),
                    statusCode = item.statusCode,
                    targetDate = clampedStart,
                    endDate = if (clampedEnd.isAfter(clampedStart)) clampedEnd else null
                )
            )
        }

        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            val day = combinedMap[d]
            day?.requests?.forEach { req ->
                val alreadyInCached = overlappingCached.any { item ->
                    val f = item.dateFrom ?: return@any false
                    val t = item.dateTo ?: f
                    !d.isBefore(f) && !d.isAfter(t) &&
                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))
                }
                if (!alreadyInCached) {
                    entries.add(
                        RangeReqEntry(
                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",
                            detail = "",
                            statusCode = null,
                            targetDate = d,
                            endDate = null
                        )
                    )
                }
            }
            d = d.plusDays(1)
        }

        if (entries.isEmpty()) return null"""

    new_req_head = """    internal data class RangeReqEntry(
        val label: String,
        val detail: String,
        val statusCode: Int? = null,
        val statusDescription: String = "",
        val targetDate: LocalDate,
        val endDate: LocalDate? = null
    )

    internal fun collectRangeRequests(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): List<RangeReqEntry> {
        if (DemoModeHelper.isDemoEnabled(context)) return emptyList()
        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)

        val overlappingCached = cachedReqs.filter { item ->
            val fromD = item.dateFrom ?: return@filter false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(rangeStart) && !fromD.isAfter(rangeEnd)
        }.sortedBy { it.dateFrom ?: LocalDate.MAX }

        val entries = mutableListOf<RangeReqEntry>()

        for (item in overlappingCached) {
            val fromD = item.dateFrom ?: continue
            val toD = item.dateTo ?: fromD
            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD
            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD
            val dateRangeStr = if (clampedStart == clampedEnd) {
                clampedStart.format(FMT_SHORT_DATE)
            } else {
                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"
            }
            val timeStr = ShiftRequestsHelper.formatTimeRange(item)
            val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
            val detailParts = mutableListOf<String>()
            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())
            if (statusStr.isNotEmpty()) detailParts.add(statusStr)

            entries.add(
                RangeReqEntry(
                    label = "$dateRangeStr • ${item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }}",
                    detail = detailParts.joinToString(" • "),
                    statusCode = item.statusCode,
                    statusDescription = item.statusDescription,
                    targetDate = clampedStart,
                    endDate = if (clampedEnd.isAfter(clampedStart)) clampedEnd else null
                )
            )
        }

        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            val day = combinedMap[d]
            day?.requests?.forEach { req ->
                val alreadyInCached = overlappingCached.any { item ->
                    val f = item.dateFrom ?: return@any false
                    val t = item.dateTo ?: f
                    !d.isBefore(f) && !d.isAfter(t) &&
                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))
                }
                if (!alreadyInCached) {
                    entries.add(
                        RangeReqEntry(
                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",
                            detail = "",
                            statusCode = null,
                            statusDescription = "",
                            targetDate = d,
                            endDate = null
                        )
                    )
                }
            }
            d = d.plusDays(1)
        }

        return entries
    }

    internal fun formatRequestStatusBreakdown(context: Context, entries: List<RangeReqEntry>): String {
        var pending = 0
        var approved = 0
        var partial = 0
        var rejected = 0
        for (e in entries) {
            val code = e.statusCode ?: continue
            when (ShiftRequestsHelper.resolveStatusCode(code, e.statusDescription)) {
                10 -> pending++
                50 -> approved++
                40 -> partial++
                80 -> rejected++
            }
        }
        val parts = mutableListOf<String>()
        if (pending > 0) parts.add("$pending ${DemoModeHelper.str(context, R.string.req_status_pending).lowercase()}")
        if (approved > 0) parts.add("$approved ${DemoModeHelper.str(context, R.string.req_status_approved).lowercase()}")
        if (partial > 0) parts.add("$partial ${DemoModeHelper.str(context, R.string.req_status_partial).lowercase()}")
        if (rejected > 0) parts.add("$rejected ${DemoModeHelper.str(context, R.string.req_status_rejected).lowercase()}")
        return parts.joinToString("  •  ")
    }

    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {
        val entries = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap)
        if (entries.isEmpty()) return null"""

    if "internal fun collectRangeRequests(" not in text and old_req_head in text:
        text = text.replace(old_req_head, new_req_head, 1)

    old_sheet = """    fun showAllowanceBottomSheet(
        context: Context,
        periodTitle: String,
        summary: ShiftAllowanceSummary,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_99b60cf4)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
        val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        root.addView(
            TextView(context).apply {
                text = "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        root.addView(
            buildAllowanceCardView(context, summary),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )"""

    new_sheet = """    fun showAllowanceBottomSheet(
        context: Context,
        periodTitle: String,
        summary: ShiftAllowanceSummary?,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (summary != null) R.string.ui_99b60cf4 else R.string.ui_b12fdc7f
                )
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val subtitleText = if (summary != null) {
            val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
            val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
        } else {
            val reqCount = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap).size
            val reqLabel = if (reqCount == 1) {
                DemoModeHelper.str(context, R.string.req_count_one)
            } else {
                DemoModeHelper.str(context, R.string.req_count_many, reqCount)
            }
            "$periodTitle  •  $reqLabel"
        }
        root.addView(
            TextView(context).apply {
                text = subtitleText
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        if (summary != null) {
            root.addView(
                buildAllowanceCardView(context, summary),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }"""

    if old_sheet in text:
        text = text.replace(old_sheet, new_sheet, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt: collectRangeRequests, formatRequestStatusBreakdown & nullable summary")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


# 2. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = "    internal var lastMonthAllowance: ShiftAllowanceSummary? = null"
    new_field = """    internal var lastMonthAllowance: ShiftAllowanceSummary? = null
    internal var lastMonthRequestCount: Int = 0"""
    if "internal var lastMonthRequestCount: Int = 0" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    old_click = """        monthSummaryCard.setOnClickListener {
            val summary = lastMonthAllowance ?: return@setOnClickListener
            val mName = getMonthsFull(context)[displayedMonth.monthValue - 1]
            showAllowanceBottomSheet("$mName ${displayedMonth.year}", summary)
        }"""
    new_click = """        monthSummaryCard.setOnClickListener {
            val summary = lastMonthAllowance
            if (summary == null && lastMonthRequestCount <= 0) return@setOnClickListener
            val mName = getMonthsFull(context)[displayedMonth.monthValue - 1]
            showAllowanceBottomSheet("$mName ${displayedMonth.year}", summary)
        }"""
    if old_click in text:
        text = text.replace(old_click, new_click, 1)

    old_sig = """    private fun showAllowanceBottomSheet(
        periodTitle: String,
        summary: ShiftAllowanceSummary,
        onDismissReturn: (() -> Unit)? = null
    )"""
    new_sig = """    private fun showAllowanceBottomSheet(
        periodTitle: String,
        summary: ShiftAllowanceSummary?,
        onDismissReturn: (() -> Unit)? = null
    )"""
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: lastMonthRequestCount & klikkaus pelkillä toiveilla")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 3. NativeShiftsGridRenderer.kt
def patch_native_shifts_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """    // Kaksiosainen kuukausikooste + SOTE-TES lisälaskenta napautukselle
    if (shiftCount > 0) {
        lastMonthAllowance = ShiftAllowanceHelper.computeRangeAllowances(firstOfMonth, lastOfMonth, combinedMap)
        val hoursStr = ScheduleShareHelper.formatHours(totalMinutes, en)
        val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount)

        val shiftWord = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        txtSummaryMain.text = "$shiftCount $shiftWord  •  $hoursStr h"
        if (breakdown.isNotEmpty()) {
            txtSummarySub.text = breakdown
            txtSummarySub.visibility = View.VISIBLE
        } else {
            txtSummarySub.visibility = View.GONE
        }

        txtSummaryHint.text = DemoModeHelper.str(context, R.string.ui_56d5a02a)
        monthSummaryCard.visibility = View.VISIBLE
    } else {
        lastMonthAllowance = null
        monthSummaryCard.visibility = View.GONE
    }"""

    new_block = """    // Kaksiosainen kuukausikooste + SOTE-TES lisälaskenta tai pelkät toiveet / tyhjä tila
    val sumPrimaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val sumMutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    if (shiftCount > 0) {
        lastMonthAllowance = ShiftAllowanceHelper.computeRangeAllowances(firstOfMonth, lastOfMonth, combinedMap)
        lastMonthRequestCount = 0
        val hoursStr = ScheduleShareHelper.formatHours(totalMinutes, en)
        val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount)

        val shiftWord = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        txtSummaryMain.text = "$shiftCount $shiftWord  •  $hoursStr h"
        txtSummaryMain.setTextColor(sumPrimaryColor)
        if (breakdown.isNotEmpty()) {
            txtSummarySub.text = breakdown
            txtSummarySub.visibility = View.VISIBLE
        } else {
            txtSummarySub.visibility = View.GONE
        }

        txtSummaryHint.text = DemoModeHelper.str(context, R.string.ui_56d5a02a)
        txtSummaryHint.visibility = View.VISIBLE
        sumArrow.visibility = View.VISIBLE
        monthSummaryCard.isClickable = true
        monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, cardHex, 16f, accentHex = accentHex, strong = false)
        monthSummaryCard.visibility = View.VISIBLE
    } else {
        lastMonthAllowance = null
        val monthReqs = ShiftSummaryCardsHelper.collectRangeRequests(context, firstOfMonth, lastOfMonth, combinedMap)
        if (monthReqs.isNotEmpty()) {
            lastMonthRequestCount = monthReqs.size
            txtSummaryMain.text = if (monthReqs.size == 1) {
                DemoModeHelper.str(context, R.string.req_count_one)
            } else {
                DemoModeHelper.str(context, R.string.req_count_many, monthReqs.size)
            }
            txtSummaryMain.setTextColor(sumPrimaryColor)
            val reqBreakdown = ShiftSummaryCardsHelper.formatRequestStatusBreakdown(context, monthReqs)
            if (reqBreakdown.isNotEmpty()) {
                txtSummarySub.text = reqBreakdown
                txtSummarySub.visibility = View.VISIBLE
            } else {
                txtSummarySub.visibility = View.GONE
            }
            txtSummaryHint.text = DemoModeHelper.str(context, R.string.nav_requests)
            txtSummaryHint.visibility = View.VISIBLE
            sumArrow.visibility = View.VISIBLE
            monthSummaryCard.isClickable = true
            monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, cardHex, 16f, accentHex = accentHex, strong = false)
            monthSummaryCard.visibility = View.VISIBLE
        } else {
            lastMonthRequestCount = 0
            txtSummaryMain.text = DemoModeHelper.str(context, R.string.shifts_month_empty)
            txtSummaryMain.setTextColor(sumMutedColor)
            txtSummarySub.visibility = View.GONE
            txtSummaryHint.visibility = View.GONE
            sumArrow.visibility = View.GONE
            monthSummaryCard.isClickable = false
            monthSummaryCard.background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, accentHex = accentHex, strong = false)
            monthSummaryCard.visibility = View.VISIBLE
        }
    }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt: toivekortti & tyhjä kuukausikortti")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


# 4. strings.xml (FI & EN)
def patch_strings_xml(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    val = "Ei vuoroja tai toiveita" if is_fi else "No shifts or requests"
    if 'name="shifts_month_empty"' not in text and "</resources>" in text:
        text = text.replace(
            "</resources>",
            f'    <string name="shifts_month_empty">{val}</string>\n</resources>',
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: shifts_month_empty")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsGridRenderer.kt", patch_native_shifts_grid_renderer),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
