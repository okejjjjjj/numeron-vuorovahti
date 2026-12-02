#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Yhdistää kalenterin toiveiden haun ja aikaleimat ShiftRequestsHelperiin
# - Karsii käyttämättömät muuttujat ja kääre-/apufunktiot tiedostoista
#   NativeShiftsView.kt, NumeronParser.kt, ShiftRequestsHelper.kt,
#   ShiftAllowanceHelper.kt ja UiStyleHelper.kt
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_NSV_REQ_TS = '        val reqCacheTs = if (!isDemo) {\n            NumeronApiClient.getRequestsCacheSavedAtMs(context, "active") +\n                NumeronApiClient.getRequestsCacheSavedAtMs(context, "old")\n        } else {\n            0L\n        }'
NEW_NSV_REQ_TS = '        val reqCacheTs = ShiftRequestsHelper.getRequestsCacheTimestamp(context)'

OLD_NSV_REQ_FG = '        val negativeTextColor = Color.parseColor(UiStyleHelper.negativeTextHex(context))\n        val reqFgColor = Color.parseColor(reqFgHex)\n        val commentDotColor = Color.parseColor("#F59E0B")'
NEW_NSV_REQ_FG = '        val negativeTextColor = Color.parseColor(UiStyleHelper.negativeTextHex(context))\n        val commentDotColor = Color.parseColor("#F59E0B")'

OLD_NSV_WHW = '            val weekHeaderWeight = IntArray(7) { off ->\n                val dd = weekDayData[off]\n                val db = weekDayBalances[off]\n                val shiftCnt = dd?.shifts?.size ?: 0\n                val credCnt = dd?.absences?.count { absItem ->\n                    absItem.kind == "sick" &&\n                        db?.isCreditedSick == true &&\n                        db.plannedStartText.isNotEmpty() &&\n                        dd.shifts.isEmpty()\n                } ?: 0\n                shiftCnt * 100 + credCnt\n            }\n\n'
NEW_NSV_WHW = ''

OLD_NSV_MERGE = '                // 4. TOIVEET: pelkkä statusvärillinen ✦-merkki ilman tekstiä tai laatikkoa ruudukossa\n                val dateCachedReqs = cachedUserRequests.filter { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                }\n                val mergedReqBadges = mutableListOf<Pair<String, PersonRequestItem?>>()\n                dayData?.requests?.forEach { req ->\n                    val matched = dateCachedReqs.firstOrNull { item ->\n                        req.title.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(req.title, ignoreCase = true)\n                    }\n                    mergedReqBadges.add(req.title to matched)\n                }\n                for (item in dateCachedReqs) {\n                    val alreadyListed = mergedReqBadges.any { (existingTitle, existingItem) ->\n                        existingItem?.id == item.id ||\n                            existingTitle.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(existingTitle, ignoreCase = true)\n                    }\n                    if (!alreadyListed) {\n                        mergedReqBadges.add(item.type to item)\n                    }\n                }'
NEW_NSV_MERGE = '                // 4. TOIVEET: pelkkä statusvärillinen ✦-merkki ilman tekstiä tai laatikkoa ruudukossa\n                val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(\n                    date = date,\n                    displayRequests = dayData?.requests.orEmpty(),\n                    cachedRequests = cachedUserRequests\n                )'

OLD_NP_CAL_HTML = '    fun parseCalendarHtml(html: String): List<WorkShift>? = parseCalendarDoc(Jsoup.parse(html))\n\n    fun parseCalendarDoc(doc: Document): List<WorkShift>? {'
NEW_NP_CAL_HTML = '    fun parseCalendarDoc(doc: Document): List<WorkShift>? {'

OLD_NP_ENRICH = '    fun enrichShiftsWithListComments(\n        baseUrl: String,\n        cookieHeader: String?,\n        htmlPages: List<String>,\n        shifts: List<WorkShift>\n    ): List<WorkShift> {\n        if (baseUrl.isBlank() || shifts.isEmpty()) return shifts\n        val circleDates = htmlPages.flatMapTo(mutableSetOf()) { extractCircleDates(it) }\n        return enrichShiftsWithListCommentsFromCircleDates(baseUrl, cookieHeader, circleDates, shifts)\n    }\n\n    fun enrichShiftsWithListCommentsFromCircleDates('
NEW_NP_ENRICH = '    fun enrichShiftsWithListCommentsFromCircleDates('

OLD_NP_COMMENTS = '    fun fetchDayComments(baseUrl: String, cookieHeader: String?, date: LocalDate): String? {\n        val details = fetchDayDetails(baseUrl, cookieHeader, date) ?: return null\n        return if (details.comments.isEmpty()) null else details.comments.joinToString("\\n")\n    }\n\n    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {'
NEW_NP_COMMENTS = '    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {'

OLD_SRH_SHORT = '    fun resolveShortStatusLabel(item: PersonRequestItem?, en: Boolean): String {\n        if (item == null) return ""\n        return when (item.statusCode) {\n            50 -> if (en) "OK" else "Hyv."\n            40 -> if (en) "Part." else "Ositt."\n            80 -> if (en) "Rej." else "Hyl."\n            10 -> if (en) "Pend." else "Od."\n            else -> {\n                val raw = item.statusDescription.toString().trim()\n                if (raw.isNotEmpty() && raw != "null") raw.take(6).trim() else ""\n            }\n        }\n    }\n\n'
NEW_SRH_SHORT = ''

OLD_SAH_COMPACT = '\n    fun formatCompactHours(minutes: Int, en: Boolean): String {\n        val safeMin = minutes.coerceAtLeast(0)\n        val sep = if (en) "." else ","\n        return if (safeMin % 60 == 0) {\n            "${safeMin / 60} h"\n        } else {\n            String.format(Locale.US, "%.1f", safeMin / 60.0).replace(".", sep) + " h"\n        }\n    }'
NEW_SAH_COMPACT = ''

OLD_USH_BORDER = '    fun borderHex(context: Context): String = pickSurface(context, "#CBD5E1", "#182230", "#1E2C3E")\n    fun borderStrongHex(context: Context): String = pickSurface(context, "#94A3B8", "#243142", "#2B3C52")'
NEW_USH_BORDER = '    fun borderHex(context: Context): String = pickSurface(context, "#CBD5E1", "#182230", "#1E2C3E")'

OLD_USH_WEEKCOL = '    fun otherMonthCellHex(context: Context): String = pickSurface(context, "#E9EEF5", "#020305", "#090F17")\n    fun weekColHex(context: Context): String = pickSurface(context, "#F1F5F9", "#05070A", "#0D141F")'
NEW_USH_WEEKCOL = '    fun otherMonthCellHex(context: Context): String = pickSurface(context, "#E9EEF5", "#020305", "#090F17")'

OLD_USH_NEGSOFT = '    fun negativeColors(context: Context): Triple<String, String, String> =\n        if (isLight(context)) Triple("#FEE2E2", "#FCA5A5", "#B91C1C")\n        else Triple("#321820", "#44F87171", "#F87171")\n\n    fun negativeSoftTextHex(context: Context): String =\n        if (isLight(context)) "#B91C1C" else "#FCA5A5"'
NEW_USH_NEGSOFT = '    fun negativeColors(context: Context): Triple<String, String, String> =\n        if (isLight(context)) Triple("#FEE2E2", "#FCA5A5", "#B91C1C")\n        else Triple("#321820", "#44F87171", "#F87171")'

OLD_USH_RIPPLE_ROUND = '    fun rippleRoundedBg(\n        context: Context,\n        fillHex: String,\n        strokeHex: String,\n        radiusDp: Float,\n        rippleHex: String = rippleAccentHex(context),\n        strokeWidthDp: Int = 1\n    ): Drawable = wrapRipple(context, roundedBg(context, fillHex, strokeHex, radiusDp, strokeWidthDp), radiusDp, rippleHex)\n\n'
NEW_USH_RIPPLE_ROUND = ''

OLD_USH_RIPPLE_CELL = '    fun rippleCellBg(\n        context: Context,\n        fillHex: String,\n        strokeHex: String,\n        rippleHex: String = rippleAccentHex(context)\n    ): Drawable = wrapRipple(context, cellBg(context, fillHex, strokeHex), 0f, rippleHex)\n\n'
NEW_USH_RIPPLE_CELL = ''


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


def apply_step(text: str, old: str, new: str, label: str) -> str:
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1)
    if new == "" or new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = apply_step(text, OLD_NSV_REQ_TS, NEW_NSV_REQ_TS, "NativeShiftsView: ShiftRequestsHelper.getRequestsCacheTimestamp")
    text = apply_step(text, OLD_NSV_REQ_FG, NEW_NSV_REQ_FG, "NativeShiftsView: poistettu käyttämätön reqFgColor")
    text = apply_step(text, OLD_NSV_WHW, NEW_NSV_WHW, "NativeShiftsView: poistettu käyttämätön weekHeaderWeight")
    text = apply_step(text, OLD_NSV_MERGE, NEW_NSV_MERGE, "NativeShiftsView: keskitetty mergeRequestsForDate")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = apply_step(text, OLD_NP_CAL_HTML, NEW_NP_CAL_HTML, "NumeronParser: poistettu käyttämätön parseCalendarHtml")
    text = apply_step(text, OLD_NP_ENRICH, NEW_NP_ENRICH, "NumeronParser: poistettu käyttämätön enrichShiftsWithListComments")
    text = apply_step(text, OLD_NP_COMMENTS, NEW_NP_COMMENTS, "NumeronParser: poistettu käyttämätön fetchDayComments")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = apply_step(text, OLD_SRH_SHORT, NEW_SRH_SHORT, "ShiftRequestsHelper: poistettu käyttämätön resolveShortStatusLabel")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_shift_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = apply_step(text, OLD_SAH_COMPACT, NEW_SAH_COMPACT, "ShiftAllowanceHelper: poistettu käyttämätön formatCompactHours")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = apply_step(text, OLD_USH_BORDER, NEW_USH_BORDER, "UiStyleHelper: poistettu borderStrongHex")
    text = apply_step(text, OLD_USH_WEEKCOL, NEW_USH_WEEKCOL, "UiStyleHelper: poistettu weekColHex")
    text = apply_step(text, OLD_USH_NEGSOFT, NEW_USH_NEGSOFT, "UiStyleHelper: poistettu negativeSoftTextHex")
    text = apply_step(text, OLD_USH_RIPPLE_ROUND, NEW_USH_RIPPLE_ROUND, "UiStyleHelper: poistettu rippleRoundedBg")
    text = apply_step(text, OLD_USH_RIPPLE_CELL, NEW_USH_RIPPLE_CELL, "UiStyleHelper: poistettu rippleCellBg")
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
    for fn, handler in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NumeronParser.kt", patch_numeron_parser),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
        ("ShiftAllowanceHelper.kt", patch_shift_allowance_helper),
        ("UiStyleHelper.kt", patch_ui_style_helper),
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
