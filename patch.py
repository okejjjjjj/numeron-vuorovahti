#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Toiveet kuukausiruudukossa pelkkänä statusvärillisenä ✦-merkkinä ilman tekstiä tai laatikkoa
# - Lyhennetyt pyhäpäivänimet FinnishHolidays.kt-tiedostossa mahtumaan paremmin soluun
# - Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_REQ_BLOCK = '                // 4. TOIVEET + TILA (kuukausisivulta sekä Toiveet-välimuistista)\n                val dateCachedReqs = cachedUserRequests.filter { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                }\n                val mergedReqBadges = mutableListOf<Pair<String, PersonRequestItem?>>()\n                dayData?.requests?.forEach { req ->\n                    val matched = dateCachedReqs.firstOrNull { item ->\n                        req.title.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(req.title, ignoreCase = true)\n                    }\n                    mergedReqBadges.add(req.title to matched)\n                }\n                for (item in dateCachedReqs) {\n                    val alreadyListed = mergedReqBadges.any { (existingTitle, existingItem) ->\n                        existingItem?.id == item.id ||\n                            existingTitle.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(existingTitle, ignoreCase = true)\n                    }\n                    if (!alreadyListed) {\n                        mergedReqBadges.add(item.type to item)\n                    }\n                }\n                val posColors = UiStyleHelper.positiveColors(context)\n                val warnColors = UiStyleHelper.warningColors(context)\n                val negColors = UiStyleHelper.negativeColors(context)\n                val infoColors = UiStyleHelper.infoColors(context)\n                mergedReqBadges.forEach { (reqTitle, matchedReq) ->\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val (bBgHex, bBdHex, bFgHex) = when {\n                        matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)\n                        matchedReq.statusCode == 50 -> posColors\n                        matchedReq.statusCode == 40 -> warnColors\n                        matchedReq.statusCode == 80 -> negColors\n                        else -> infoColors\n                    }\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ $reqTitle ($statusShort)" else "✦ $reqTitle"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(Color.parseColor(bFgHex))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, bBgHex, 5f, bBdHex)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'
NEW_REQ_BLOCK = '                // 4. TOIVEET: pelkkä statusvärillinen ✦-merkki ilman tekstiä tai laatikkoa ruudukossa\n                val dateCachedReqs = cachedUserRequests.filter { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                }\n                val mergedReqBadges = mutableListOf<Pair<String, PersonRequestItem?>>()\n                dayData?.requests?.forEach { req ->\n                    val matched = dateCachedReqs.firstOrNull { item ->\n                        req.title.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(req.title, ignoreCase = true)\n                    }\n                    mergedReqBadges.add(req.title to matched)\n                }\n                for (item in dateCachedReqs) {\n                    val alreadyListed = mergedReqBadges.any { (existingTitle, existingItem) ->\n                        existingItem?.id == item.id ||\n                            existingTitle.contains(item.type, ignoreCase = true) ||\n                            item.type.contains(existingTitle, ignoreCase = true)\n                    }\n                    if (!alreadyListed) {\n                        mergedReqBadges.add(item.type to item)\n                    }\n                }\n                if (mergedReqBadges.isNotEmpty()) {\n                    val markerRow = LinearLayout(context).apply {\n                        orientation = HORIZONTAL\n                        gravity = Gravity.START or Gravity.CENTER_VERTICAL\n                        setPadding(dp(2), 0, dp(2), dp(2))\n                    }\n                    val posColors = UiStyleHelper.positiveColors(context)\n                    val warnColors = UiStyleHelper.warningColors(context)\n                    val negColors = UiStyleHelper.negativeColors(context)\n                    val infoColors = UiStyleHelper.infoColors(context)\n                    mergedReqBadges.forEach { (_, matchedReq) ->\n                        val (_, _, markerFgHex) = when {\n                            matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)\n                            matchedReq.statusCode == 50 -> posColors\n                            matchedReq.statusCode == 40 -> warnColors\n                            matchedReq.statusCode == 80 -> negColors\n                            else -> infoColors\n                        }\n                        val starTv = TextView(context).apply {\n                            text = "✦"\n                            setTextColor(Color.parseColor(markerFgHex))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            maxLines = 1\n                            includeFontPadding = false\n                            setPadding(0, 0, dp(2), 0)\n                            alpha = contentAlpha\n                        }\n                        markerRow.addView(\n                            starTv,\n                            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)\n                        )\n                    }\n                    cell.addView(\n                        markerRow,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)\n                    )\n                }'

OLD_HOLIDAYS = '            addHoliday(LocalDate.of(year, 1, 1), if (en) "New Year\'s Day" else "Uudenvuodenpäivä")\n            addHoliday(LocalDate.of(year, 1, 6), if (en) "Epiphany" else "Loppiainen")\n            addHoliday(easter.minusDays(2), if (en) "Good Friday" else "Pitkäperjantai")\n            addHoliday(easter, if (en) "Easter Sunday" else "Pääsiäispäivä")\n            addHoliday(easter.plusDays(1), if (en) "Easter Monday" else "2. pääsiäispäivä")\n            addHoliday(LocalDate.of(year, 5, 1), if (en) "May Day" else "Vappu")\n            addHoliday(easter.plusDays(39), if (en) "Ascension Day" else "Helatorstai")\n            addHoliday(easter.plusDays(49), if (en) "Pentecost" else "Helluntaipäivä")\n            addHoliday(midsummerEve, if (en) "Midsummer Eve" else "Juhannusaatto")\n            addHoliday(midsummerDay, if (en) "Midsummer Day" else "Juhannuspäivä")\n            addHoliday(allSaintsDay, if (en) "All Saints\' Day" else "Pyhäinpäivä")\n            addHoliday(LocalDate.of(year, 12, 6), if (en) "Independence Day" else "Itsenäisyyspäivä")\n            addHoliday(LocalDate.of(year, 12, 24), if (en) "Christmas Eve" else "Jouluaatto")\n            addHoliday(LocalDate.of(year, 12, 25), if (en) "Christmas Day" else "Joulupäivä")\n            addHoliday(LocalDate.of(year, 12, 26), if (en) "Boxing Day" else "Tapaninpäivä")'
NEW_HOLIDAYS = '            addHoliday(LocalDate.of(year, 1, 1), if (en) "New Year" else "Uusivuosi")\n            addHoliday(LocalDate.of(year, 1, 6), if (en) "Epiphany" else "Loppiainen")\n            addHoliday(easter.minusDays(2), if (en) "Good Fri" else "Pitkäpe")\n            addHoliday(easter, if (en) "Easter Sun" else "Pääsiäisp.")\n            addHoliday(easter.plusDays(1), if (en) "Easter Mon" else "2. pääsiäisp.")\n            addHoliday(LocalDate.of(year, 5, 1), if (en) "May Day" else "Vappu")\n            addHoliday(easter.plusDays(39), if (en) "Ascension" else "Helato")\n            addHoliday(easter.plusDays(49), if (en) "Pentecost" else "Helluntai")\n            addHoliday(midsummerEve, if (en) "Midsum. Eve" else "Juhannusaatto")\n            addHoliday(midsummerDay, if (en) "Midsummer" else "Juhannusp.")\n            addHoliday(allSaintsDay, if (en) "All Saints" else "Pyhäinpäivä")\n            addHoliday(LocalDate.of(year, 12, 6), if (en) "Indep. Day" else "Itsenäisyysp.")\n            addHoliday(LocalDate.of(year, 12, 24), if (en) "Xmas Eve" else "Jouluaatto")\n            addHoliday(LocalDate.of(year, 12, 25), if (en) "Xmas Day" else "Joulupäivä")\n            addHoliday(LocalDate.of(year, 12, 26), if (en) "Boxing Day" else "Tapaninp.")'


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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_REQ_BLOCK, NEW_REQ_BLOCK, "NativeShiftsView: toiveet statusvärillisenä ✦-merkkinä ilman tekstiä/laatikkoa")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
        return True
    return False


def patch_finnish_holidays(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_HOLIDAYS, NEW_HOLIDAYS, "FinnishHolidays: lyhennetyt pyhäpäivänimet kalenterisoluun")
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
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("FinnishHolidays.kt", patch_finnish_holidays),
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
