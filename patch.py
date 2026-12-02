
#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Näyttää omat toiveet (✦-merkki ja lyhyt tila) kalenteriruudukossa ja päivänäkymässä
  myös suoraan Toiveet-välimuistista (vv_requests_active.json / vv_requests_old.json),
  vaikka kuukausikalenterin HTML:ssä ei olisi .month-item.request-merkintää
- Sisällyttää toivevälimuistin aikaleiman renderöintiavaimeen, jotta kalenteri päivittyy
  automaattisesti uusien toiveiden hakemisen jälkeen
- Huomioi välimuistitoiveet myös hasAnyEntryInWeek-tarkistuksessa
- Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

OLD_RENDER_KEY_END = '        val openChangesKey = CalendarChangeTracker.getLastChanges(context)\n            .joinToString(";") { "${it.id}:${it.type.name}" }\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|${LocalDate.now()}"'
NEW_RENDER_KEY_END = '        val openChangesKey = CalendarChangeTracker.getLastChanges(context)\n            .joinToString(";") { "${it.id}:${it.type.name}" }\n        val reqCacheTs = if (!isDemo) {\n            NumeronApiClient.getRequestsCacheSavedAtMs(context, "active") +\n                NumeronApiClient.getRequestsCacheSavedAtMs(context, "old")\n        } else {\n            0L\n        }\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|${LocalDate.now()}"'

OLD_GRID_CACHE_SETUP = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()'
NEW_GRID_CACHE_SETUP = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()\n        val cachedUserRequests = if (!DemoModeHelper.isDemoEnabled(context)) {\n            try {\n                (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty())\n                    .distinctBy { it.id }\n            } catch (_: Exception) {\n                emptyList()\n            }\n        } else {\n            emptyList()\n        }'

OLD_GRID_REQ_BLOCK = '                // 4. TOIVEET + TILA (kalenterissa pieni merkki + lyhyt tila)\n                dayData?.requests?.forEach { req ->\n                    val matchedReq = try {\n                        val cachedReqs = NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                            NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n                        cachedReqs.firstOrNull { item ->\n                            val fromD = item.dateFrom\n                            val toD = item.dateTo ?: fromD\n                            val onDate = fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                            val titleMatch = req.title.contains(item.type, ignoreCase = true) ||\n                                item.type.contains(req.title, ignoreCase = true)\n                            onDate && titleMatch\n                        }\n                    } catch (_: Exception) {\n                        null\n                    }\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ ${req.title} ($statusShort)" else "✦ ${req.title}"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(reqFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'
NEW_GRID_REQ_BLOCK = '                // 4. TOIVEET + TILA (kuukausisivulta sekä Toiveet-välimuistista)\n                val dateCachedReqs = cachedUserRequests.filter { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                }\n                val mergedReqBadges = mutableListOf<Pair<String, PersonRequestItem?>>()\n                dayData?.requests?.forEach { req ->\n                    val matched = dateCachedReqs.firstOrNull { item ->\n                        req.title.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(req.title, ignoreCase = true)\n                    }\n                    mergedReqBadges.add(req.title to matched)\n                }\n                for (item in dateCachedReqs) {\n                    val alreadyListed = mergedReqBadges.any { (existingTitle, existingItem) ->\n                        existingItem?.id == item.id ||\n                            existingTitle.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(existingTitle, ignoreCase = true)\n                    }\n                    if (!alreadyListed) {\n                        mergedReqBadges.add(item.type to item)\n                    }\n                }\n                mergedReqBadges.forEach { (reqTitle, matchedReq) ->\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ $reqTitle ($statusShort)" else "✦ $reqTitle"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(reqFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'

OLD_DAY_REQ_BLOCK = '        dayData?.requests?.forEach { req ->\n            hasAny = true\n            val matchedReq = try {\n                val cachedReqs = NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n                cachedReqs.firstOrNull { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    val onDate = fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                    val titleMatch = req.title.contains(item.type, ignoreCase = true) ||\n                        item.type.contains(req.title, ignoreCase = true)\n                    onDate && titleMatch\n                }\n            } catch (_: Exception) {\n                null\n            }\n            val statusText = matchedReq?.statusDescription.orEmpty().ifEmpty {\n                when (matchedReq?.statusCode) {\n                    50 -> if (en) "Approved" else "Hyväksytty"\n                    40 -> if (en) "Partially approved" else "Osittain hyväksytty"\n                    80 -> if (en) "Rejected" else "Hylätty"\n                    10 -> if (en) "Pending" else "Odottaa käsittelyä"\n                    else -> ""\n                }\n            }\n            val timeRangeText = if (matchedReq != null && matchedReq.timeFromText.isNotEmpty() && matchedReq.timeToText.isNotEmpty()) {\n                " (${matchedReq.timeFromText}–${matchedReq.timeToText})"\n            } else {\n                ""\n            }\n            val prefix = if (en) "My request: " else "Oma toive: "\n            val displayText = if (statusText.isNotEmpty()) {\n                "$prefix${req.title}$timeRangeText • $statusText"\n            } else {\n                "$prefix${req.title}$timeRangeText"\n            }\n            val tv = TextView(context).apply {\n                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                text = displayText\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n                UiStyleHelper.applyTabularNums(this)\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }'
NEW_DAY_REQ_BLOCK = '        val cachedReqsForDay = if (!DemoModeHelper.isDemoEnabled(context)) {\n            try {\n                (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty())\n                    .distinctBy { it.id }\n                    .filter { item ->\n                        val fromD = item.dateFrom\n                        val toD = item.dateTo ?: fromD\n                        fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                    }\n            } catch (_: Exception) {\n                emptyList()\n            }\n        } else {\n            emptyList()\n        }\n        val mergedDayRequests = mutableListOf<Pair<String, PersonRequestItem?>>()\n        dayData?.requests?.forEach { req ->\n            val matched = cachedReqsForDay.firstOrNull { item ->\n                req.title.contains(item.type, ignoreCase = true) ||\n                    item.type.contains(req.title, ignoreCase = true)\n            }\n            mergedDayRequests.add(req.title to matched)\n        }\n        for (item in cachedReqsForDay) {\n            val alreadyListed = mergedDayRequests.any { (existingTitle, existingItem) ->\n                existingItem?.id == item.id ||\n                    existingTitle.contains(item.type, ignoreCase = true) ||\n                    item.type.contains(existingTitle, ignoreCase = true)\n            }\n            if (!alreadyListed) {\n                mergedDayRequests.add(item.type to item)\n            }\n        }\n\n        mergedDayRequests.forEach { (reqTitle, matchedReq) ->\n            hasAny = true\n            val statusText = matchedReq?.statusDescription.orEmpty().ifEmpty {\n                when (matchedReq?.statusCode) {\n                    50 -> if (en) "Approved" else "Hyväksytty"\n                    40 -> if (en) "Partially approved" else "Osittain hyväksytty"\n                    80 -> if (en) "Rejected" else "Hylätty"\n                    10 -> if (en) "Pending" else "Odottaa käsittelyä"\n                    else -> ""\n                }\n            }\n            val timeRangeText = if (matchedReq != null && matchedReq.timeFromText.isNotEmpty() && matchedReq.timeToText.isNotEmpty()) {\n                " (${matchedReq.timeFromText}–${matchedReq.timeToText})"\n            } else {\n                ""\n            }\n            val prefix = if (en) "My request: " else "Oma toive: "\n            val displayText = if (statusText.isNotEmpty()) {\n                "$prefix$reqTitle$timeRangeText • $statusText"\n            } else {\n                "$prefix$reqTitle$timeRangeText"\n            }\n            val tv = TextView(context).apply {\n                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                text = displayText\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n                UiStyleHelper.applyTabularNums(this)\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }'

OLD_HAS_ENTRY_WEEK = '    private fun hasAnyEntryInWeek(date: LocalDate): Boolean {\n        val monday = date.with(DayOfWeek.MONDAY)\n        val combined = buildCombinedDayMap()\n        for (off in 0..6) {\n            val d = monday.plusDays(off.toLong())\n            val day = combined[d]\n            if (day != null && (day.shifts.isNotEmpty() || day.absences.isNotEmpty() || day.requests.isNotEmpty())) {\n                return true\n            }\n        }\n        return false\n    }'
NEW_HAS_ENTRY_WEEK = '    private fun hasAnyEntryInWeek(date: LocalDate): Boolean {\n        val monday = date.with(DayOfWeek.MONDAY)\n        val sunday = monday.plusDays(6)\n        val combined = buildCombinedDayMap()\n        for (off in 0..6) {\n            val d = monday.plusDays(off.toLong())\n            val day = combined[d]\n            if (day != null && (day.shifts.isNotEmpty() || day.absences.isNotEmpty() || day.requests.isNotEmpty())) {\n                return true\n            }\n        }\n        if (!DemoModeHelper.isDemoEnabled(context)) {\n            val cachedReqs = try {\n                NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n            } catch (_: Exception) {\n                emptyList()\n            }\n            if (cachedReqs.any { item ->\n                    val fromD = item.dateFrom ?: return@any false\n                    val toD = item.dateTo ?: fromD\n                    !toD.isBefore(monday) && !fromD.isAfter(sunday)\n                }\n            ) {\n                return true\n            }\n        }\n        return false\n    }'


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

    text = replace_once(text, OLD_RENDER_KEY_END, NEW_RENDER_KEY_END, "NativeShiftsView: toivevälimuistin aikaleima renderöintiavaimeen")
    text = replace_once(text, OLD_GRID_CACHE_SETUP, NEW_GRID_CACHE_SETUP, "NativeShiftsView: ladataan välimuistitoiveet kerran ruudukkoa varten")
    text = replace_once(text, OLD_GRID_REQ_BLOCK, NEW_GRID_REQ_BLOCK, "NativeShiftsView: yhdistetään välimuistitoiveet kalenteriruudukkoon")
    text = replace_once(text, OLD_DAY_REQ_BLOCK, NEW_DAY_REQ_BLOCK, "NativeShiftsView: yhdistetään välimuistitoiveet päivänäkymään")
    text = replace_once(text, OLD_HAS_ENTRY_WEEK, NEW_HAS_ENTRY_WEEK, "NativeShiftsView: välimuistitoiveet mukaan hasAnyEntryInWeek-tarkistukseen")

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
