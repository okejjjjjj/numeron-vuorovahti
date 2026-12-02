
#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
1) Näyttää muiden esittämät toiveet päivänäkymässä vain tuleville päiville,
   joilla ei ole vielä merkittyä työvuoroa tai poissaoloa
2) Pitää viikon/kuukauden rajan ylittävät poissaolopalkit yhtenäisinä
3) Lisää omiin toiveisiin pienen merkinnän (✦) ja tilan sekä kalenteriruudukossa että päivänäkymässä
4) Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

OLD_OTHER_REQ_CHECK = '                        if (details.otherRequests.isNotEmpty()) {'
NEW_OTHER_REQ_CHECK = '                        val showOtherRequests = !date.isBefore(LocalDate.now()) && (dayData?.shifts.isNullOrEmpty() && dayData?.absences.isNullOrEmpty())\n                        if (showOtherRequests && details.otherRequests.isNotEmpty()) {'

OLD_SPAN_WHILE = '                    while (endOff + 1 <= 6 &&\n                        weekRegularKeysByDay[endOff + 1].containsKey(key) &&\n                        weekHeaderWeight[endOff + 1] == weekHeaderWeight[startOff]\n                    ) {'
NEW_SPAN_WHILE = '                    while (endOff + 1 <= 6 &&\n                        weekRegularKeysByDay[endOff + 1].containsKey(key)\n                    ) {'

OLD_REQ_BADGE = '                // 4. TOIVEET\n                dayData?.requests?.forEach { req ->\n                    val badge = TextView(context).apply {\n                        text = req.title\n                        setTextColor(reqFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'
NEW_REQ_BADGE = '                // 4. TOIVEET + TILA (kalenterissa pieni merkki + lyhyt tila)\n                dayData?.requests?.forEach { req ->\n                    val matchedReq = try {\n                        val cachedReqs = NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                            NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n                        cachedReqs.firstOrNull { item ->\n                            val fromD = item.dateFrom\n                            val toD = item.dateTo ?: fromD\n                            val onDate = fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                            val titleMatch = req.title.contains(item.type, ignoreCase = true) ||\n                                item.type.contains(req.title, ignoreCase = true)\n                            onDate && titleMatch\n                        }\n                    } catch (_: Exception) {\n                        null\n                    }\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ ${req.title} ($statusShort)" else "✦ ${req.title}"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(reqFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'

OLD_DAY_REQ_CARD = '        dayData?.requests?.forEach { req ->\n            hasAny = true\n            val tv = TextView(context).apply {\n                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                text = (if (en) "Request: " else "Toive: ") + req.title\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }'
NEW_DAY_REQ_CARD = '        dayData?.requests?.forEach { req ->\n            hasAny = true\n            val matchedReq = try {\n                val cachedReqs = NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n                cachedReqs.firstOrNull { item ->\n                    val fromD = item.dateFrom\n                    val toD = item.dateTo ?: fromD\n                    val onDate = fromD != null && toD != null && !date.isBefore(fromD) && !date.isAfter(toD)\n                    val titleMatch = req.title.contains(item.type, ignoreCase = true) ||\n                        item.type.contains(req.title, ignoreCase = true)\n                    onDate && titleMatch\n                }\n            } catch (_: Exception) {\n                null\n            }\n            val statusText = matchedReq?.statusDescription.orEmpty().ifEmpty {\n                when (matchedReq?.statusCode) {\n                    50 -> if (en) "Approved" else "Hyväksytty"\n                    40 -> if (en) "Partially approved" else "Osittain hyväksytty"\n                    80 -> if (en) "Rejected" else "Hylätty"\n                    10 -> if (en) "Pending" else "Odottaa käsittelyä"\n                    else -> ""\n                }\n            }\n            val timeRangeText = if (matchedReq != null && matchedReq.timeFromText.isNotEmpty() && matchedReq.timeToText.isNotEmpty()) {\n                " (${matchedReq.timeFromText}–${matchedReq.timeToText})"\n            } else {\n                ""\n            }\n            val prefix = if (en) "My request: " else "Oma toive: "\n            val displayText = if (statusText.isNotEmpty()) {\n                "$prefix${req.title}$timeRangeText • $statusText"\n            } else {\n                "$prefix${req.title}$timeRangeText"\n            }\n            val tv = TextView(context).apply {\n                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                text = displayText\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n                UiStyleHelper.applyTabularNums(this)\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }'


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

    text = replace_once(text, OLD_OTHER_REQ_CHECK, NEW_OTHER_REQ_CHECK, "NativeShiftsView: rajaa muiden toiveet tuleviin vuorottamattomiin päiviin")
    text = replace_once(text, OLD_SPAN_WHILE, NEW_SPAN_WHILE, "NativeShiftsView: yhtenäinen poissaolopalkki viikon/kuukauden rajalla")
    text = replace_once(text, OLD_REQ_BADGE, NEW_REQ_BADGE, "NativeShiftsView: merkki ja lyhyt tila omiin toiveisiin kalenterissa")
    text = replace_once(text, OLD_DAY_REQ_CARD, NEW_DAY_REQ_CARD, "NativeShiftsView: oma toive ja tila päivänäkymässä")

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
