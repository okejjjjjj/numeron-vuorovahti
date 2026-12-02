#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Värikoodaa omat toiveet kalenterissa ja päivänäkymässä tilan mukaan Toiveet-sivun tapaan
# - Nimeää "Näytä päivä" / "Show day" -napin muotoon "Näytä viikko" / "Show week"
# - Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_GRID_REQ = '                mergedReqBadges.forEach { (reqTitle, matchedReq) ->\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ $reqTitle ($statusShort)" else "✦ $reqTitle"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(reqFgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }\n'
NEW_GRID_REQ = '                val posColors = UiStyleHelper.positiveColors(context)\n                val warnColors = UiStyleHelper.warningColors(context)\n                val negColors = UiStyleHelper.negativeColors(context)\n                val infoColors = UiStyleHelper.infoColors(context)\n                mergedReqBadges.forEach { (reqTitle, matchedReq) ->\n                    val statusShort = matchedReq?.let { item ->\n                        when (item.statusCode) {\n                            50 -> if (en) "OK" else "Hyv."\n                            40 -> if (en) "Part." else "Ositt."\n                            80 -> if (en) "Rej." else "Hyl."\n                            10 -> if (en) "Pend." else "Od."\n                            else -> item.statusDescription.take(6).trim()\n                        }\n                    }.orEmpty()\n                    val (bBgHex, bBdHex, bFgHex) = when {\n                        matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)\n                        matchedReq.statusCode == 50 -> posColors\n                        matchedReq.statusCode == 40 -> warnColors\n                        matchedReq.statusCode == 80 -> negColors\n                        else -> infoColors\n                    }\n                    val badgeText = if (statusShort.isNotEmpty()) "✦ $reqTitle ($statusShort)" else "✦ $reqTitle"\n                    val badge = TextView(context).apply {\n                        text = badgeText\n                        setTextColor(Color.parseColor(bFgHex))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)\n                        setTypeface(null, Typeface.BOLD)\n                        maxLines = 1\n                        ellipsize = TextUtils.TruncateAt.END\n                        includeFontPadding = false\n                        background = UiStyleHelper.hairlineBg(context, bBgHex, 5f, bBdHex)\n                        setPadding(dp(3), dp(2), dp(3), dp(2))\n                        alpha = contentAlpha\n                    }\n                    cell.addView(\n                        badge,\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                            bottomMargin = dp(2)\n                        }\n                    )\n                }'

OLD_DAY_REQ = '        mergedDayRequests.forEach { (reqTitle, matchedReq) ->\n            hasAny = true\n            val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)\n            val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)\n            val prefix = if (en) "My request: " else "Oma toive: "\n            val displayText = if (statusText.isNotEmpty()) {\n                "$prefix$reqTitle$timeRangeText • $statusText"\n            } else {\n                "$prefix$reqTitle$timeRangeText"\n            }\n            val tv = TextView(context).apply {\n                val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                text = displayText\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n                UiStyleHelper.applyTabularNums(this)\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n'
NEW_DAY_REQ = '        mergedDayRequests.forEach { (reqTitle, matchedReq) ->\n            hasAny = true\n            val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)\n            val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)\n            val prefix = if (en) "My request: " else "Oma toive: "\n            val displayText = if (statusText.isNotEmpty()) {\n                "$prefix$reqTitle$timeRangeText • $statusText"\n            } else {\n                "$prefix$reqTitle$timeRangeText"\n            }\n            val (rBg, rBd, rFg) = when {\n                matchedReq == null -> UiStyleHelper.requestColors(context)\n                matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)\n                matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)\n                matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)\n                else -> UiStyleHelper.infoColors(context)\n            }\n            val tv = TextView(context).apply {\n                text = displayText\n                setTextColor(Color.parseColor(rFg))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n                UiStyleHelper.applyTabularNums(this)\n            }\n            contentBox.addView(\n                tv,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }'

OLD_BTN_LABEL = '            text = if (en) "Show day" else "Näytä päivä"'
NEW_BTN_LABEL = '            text = if (en) "Show week" else "Näytä viikko"'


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
    orig = text
    text = replace_once(text, OLD_GRID_REQ, NEW_GRID_REQ, "NativeShiftsView: kuukausiruudukon toiveiden tilavärikoodaus")
    text = replace_once(text, OLD_DAY_REQ, NEW_DAY_REQ, "NativeShiftsView: päivänäkymän toiveiden tilavärikoodaus")
    text = replace_once(text, OLD_BTN_LABEL, NEW_BTN_LABEL, "NativeShiftsView: Näytä viikko / Show week -painikkeen teksti")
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
    nsv_p = find_file("NativeShiftsView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_shifts_view(nsv_p):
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
