#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Näyttää jakson (3 viikon työvuorolista) näkymässä kyseiselle jaksolle esitetyt omat toiveet
  ja niiden tilan (esim. Hyväksytty / Osittain hyväksytty / Hylätty / Odottaa käsittelyä)
- Näyttää kuukauden kokonaisuudessa (Lisät / Kuukauden tunnit ja lisät -näkymässä)
  kyseisen kuukauden omat toiveet ja niiden tilan
- Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

PERIOD_ALLOW_ANCHOR = '        // SOTE-TES haittatyölisäerittely 3 viikon jaksolta\n        val periodAllow = ShiftAllowanceHelper.computeRangeAllowances(periodStart, periodEnd, combinedMap)\n        if (periodAllow.shiftCount > 0) {\n            val allowBox = buildAllowanceCardView(periodAllow, en)\n            root.addView(\n                allowBox,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(12)\n                }\n            )\n        }'
PERIOD_ALLOW_NEW = '        // SOTE-TES haittatyölisäerittely 3 viikon jaksolta\n        val periodAllow = ShiftAllowanceHelper.computeRangeAllowances(periodStart, periodEnd, combinedMap)\n        if (periodAllow.shiftCount > 0) {\n            val allowBox = buildAllowanceCardView(periodAllow, en)\n            root.addView(\n                allowBox,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(12)\n                }\n            )\n        }\n\n        val periodReqBox = buildRequestsSummaryCardView(periodStart, periodEnd, combinedMap, en)\n        if (periodReqBox != null) {\n            root.addView(\n                periodReqBox,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(12)\n                }\n            )\n        }'

ALLOW_SHEET_ANCHOR = '        root.addView(\n            buildAllowanceCardView(summary, en),\n            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                bottomMargin = dp(10)\n            }\n        )'
ALLOW_SHEET_NEW = '        root.addView(\n            buildAllowanceCardView(summary, en),\n            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                bottomMargin = dp(10)\n            }\n        )\n\n        val monthStart = displayedMonth.atDay(1)\n        val monthEnd = displayedMonth.atEndOfMonth()\n        val monthReqBox = buildRequestsSummaryCardView(monthStart, monthEnd, buildCombinedDayMap(), en)\n        if (monthReqBox != null) {\n            root.addView(\n                monthReqBox,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(10)\n                }\n            )\n        }'

HELPER_INSERT_ANCHOR = '    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)'
HELPER_INSERT_NEW = '    private fun resolveRequestStatusLabel(item: PersonRequestItem?, en: Boolean): String {\n        if (item == null) return ""\n        val raw = item.statusDescription.trim()\n        if (raw.isNotEmpty()) return raw\n        return when (item.statusCode) {\n            50 -> if (en) "Approved" else "Hyväksytty"\n            40 -> if (en) "Partially approved" else "Osittain hyväksytty"\n            80 -> if (en) "Rejected" else "Hylätty"\n            10 -> if (en) "Pending" else "Odottaa käsittelyä"\n            else -> ""\n        }\n    }\n\n    private fun buildRequestsSummaryCardView(\n        rangeStart: LocalDate,\n        rangeEnd: LocalDate,\n        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n        en: Boolean\n    ): LinearLayout? {\n        if (DemoModeHelper.isDemoEnabled(context)) return null\n        val cachedReqs = try {\n            (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                NumeronApiClient.loadCachedRequests(context, "old").orEmpty())\n                .distinctBy { it.id }\n        } catch (_: Exception) {\n            emptyList()\n        }\n\n        val overlappingCached = cachedReqs.filter { item ->\n            val fromD = item.dateFrom ?: return@filter false\n            val toD = item.dateTo ?: fromD\n            !toD.isBefore(rangeStart) && !fromD.isAfter(rangeEnd)\n        }.sortedBy { it.dateFrom ?: LocalDate.MAX }\n\n        data class RangeReqEntry(\n            val label: String,\n            val detail: String\n        )\n\n        val entries = mutableListOf<RangeReqEntry>()\n        val seenCachedIds = HashSet<String>()\n\n        for (item in overlappingCached) {\n            val fromD = item.dateFrom ?: continue\n            val toD = item.dateTo ?: fromD\n            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD\n            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD\n            val dateRangeStr = if (clampedStart == clampedEnd) {\n                clampedStart.format(FMT_SHORT_DATE)\n            } else {\n                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"\n            }\n            val timeStr = if (item.timeFromText.isNotEmpty() && item.timeToText.isNotEmpty()) {\n                " (${item.timeFromText}–${item.timeToText})"\n            } else {\n                ""\n            }\n            val statusStr = resolveRequestStatusLabel(item, en)\n            val detailParts = mutableListOf<String>()\n            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())\n            if (statusStr.isNotEmpty()) detailParts.add(statusStr)\n\n            entries.add(\n                RangeReqEntry(\n                    label = "$dateRangeStr • ${item.type.ifBlank { if (en) "Request" else "Toive" }}",\n                    detail = detailParts.joinToString(" • ")\n                )\n            )\n            if (item.id.isNotEmpty()) seenCachedIds.add(item.id)\n        }\n\n        var d = rangeStart\n        while (!d.isAfter(rangeEnd)) {\n            val day = combinedMap[d]\n            day?.requests?.forEach { req ->\n                val alreadyInCached = overlappingCached.any { item ->\n                    val f = item.dateFrom ?: return@any false\n                    val t = item.dateTo ?: f\n                    !d.isBefore(f) && !d.isAfter(t) &&\n                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))\n                }\n                if (!alreadyInCached) {\n                    entries.add(\n                        RangeReqEntry(\n                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",\n                            detail = ""\n                        )\n                    )\n                }\n            }\n            d = d.plusDays(1)\n        }\n\n        if (entries.isEmpty()) return null\n\n        val altBg = UiStyleHelper.cardAltHex(context)\n        val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n        val rFgColor = Color.parseColor(rFg)\n        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))\n\n        val box = LinearLayout(context).apply {\n            orientation = VERTICAL\n            background = UiStyleHelper.hairlineBg(context, altBg, 14f)\n            setPadding(dp(14), dp(11), dp(14), dp(11))\n        }\n        box.addView(\n            TextView(context).apply {\n                text = if (en) "MY REQUESTS & STATUS" else "ESITETYT TOIVEET JA TILA"\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)\n                setTypeface(null, Typeface.BOLD)\n                letterSpacing = 0.06f\n                setPadding(0, 0, 0, dp(8))\n            }\n        )\n\n        for (entry in entries) {\n            val row = LinearLayout(context).apply {\n                orientation = HORIZONTAL\n                gravity = Gravity.CENTER_VERTICAL\n                background = UiStyleHelper.hairlineBg(context, rBg, 10f, rBd)\n                setPadding(dp(10), dp(7), dp(10), dp(7))\n            }\n            row.addView(\n                TextView(context).apply {\n                    text = entry.label\n                    setTextColor(rFgColor)\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                    setTypeface(null, Typeface.BOLD)\n                    UiStyleHelper.applyTabularNums(this)\n                },\n                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n            )\n            if (entry.detail.isNotEmpty()) {\n                row.addView(\n                    TextView(context).apply {\n                        text = entry.detail\n                        setTextColor(rFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        setPadding(dp(8), 0, 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            box.addView(\n                row,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(5)\n                }\n            )\n        }\n\n        if (entries.isNotEmpty()) {\n            box.addView(\n                TextView(context).apply {\n                    text = if (en) {\n                        "Based on cached requests; open Requests tab to refresh statuses."\n                    } else {\n                        "Perustuu välimuistin toiveisiin; päivitä tilat Toiveet-välilehdeltä."\n                    }\n                    setTextColor(mutedColor)\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)\n                    setPadding(0, dp(2), 0, 0)\n                }\n            )\n        }\n\n        return box\n    }\n\n    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)'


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

    text = replace_once(text, HELPER_INSERT_ANCHOR, HELPER_INSERT_NEW, "NativeShiftsView: apumetodi jakson ja kuukauden toiveille")
    text = replace_once(text, PERIOD_ALLOW_ANCHOR, PERIOD_ALLOW_NEW, "NativeShiftsView: omat toiveet ja tila työvuorolistan näkymässä")
    text = replace_once(text, ALLOW_SHEET_ANCHOR, ALLOW_SHEET_NEW, "NativeShiftsView: omat toiveet ja tila kuukauden kokonaisuudessa")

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
