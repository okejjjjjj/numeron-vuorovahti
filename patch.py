#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Lisää kuukauden kooste- / lisäkortin ("showAllowanceBottomSheet") toiveriveihin ">"-merkin,
#   tilavärikoodauksen ja klikkauksella siirtymisen päivä- tai viikkokorttiin
# - Palauttaa kuukausikorttiin takaisin-näppäimellä tai korttia suljettaessa
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path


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


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = (
        "    fun buildRequestsSummaryCardView(\n"
        "        context: Context,\n"
        "        rangeStart: LocalDate,\n"
        "        rangeEnd: LocalDate,\n"
        "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
        "        en: Boolean\n"
        "    ): LinearLayout? {"
    )
    new_sig = (
        "    fun buildRequestsSummaryCardView(\n"
        "        context: Context,\n"
        "        rangeStart: LocalDate,\n"
        "        rangeEnd: LocalDate,\n"
        "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
        "        en: Boolean,\n"
        "        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null\n"
        "    ): LinearLayout? {"
    )
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper: buildRequestsSummaryCardView onRequestClick")

    marker_start = "    fun showAllowanceBottomSheet("
    start_idx = text.find(marker_start)
    if start_idx != -1:
        end_idx = text.find("\n}", start_idx)
        if end_idx != -1:
            block_end = end_idx + 2
            cur_block = text[start_idx:block_end]
            replacement_block = (
                "    fun showAllowanceBottomSheet(\n"
                "        context: Context,\n"
                "        periodTitle: String,\n"
                "        summary: ShiftAllowanceSummary,\n"
                "        rangeStart: LocalDate,\n"
                "        rangeEnd: LocalDate,\n"
                "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
                "        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,\n"
                "        onDismissReturn: (() -> Unit)? = null\n"
                "    ) {\n"
                "        val en = DemoModeHelper.isEnglish(context)\n"
                "        val root = LinearLayout(context).apply {\n"
                "            orientation = LinearLayout.VERTICAL\n"
                "            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))\n"
                "        }\n\n"
                "        root.addView(\n"
                "            TextView(context).apply {\n"
                '                text = if (en) "MONTHLY HOURS & ALLOWANCES" else "KUUKAUDEN TUNNIT JA LISÄT"\n'
                "                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n"
                "                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n"
                "                setTypeface(null, Typeface.BOLD)\n"
                "                letterSpacing = 0.06f\n"
                "            }\n"
                "        )\n"
                "        val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)\n"
                '        val word = if (en) (if (summary.shiftCount == 1) "shift" else "shifts") else (if (summary.shiftCount == 1) "vuoro" else "vuoroa")\n'
                "        root.addView(\n"
                "            TextView(context).apply {\n"
                '                text = "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"\n'
                "                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n"
                "                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)\n"
                "                setTypeface(null, Typeface.BOLD)\n"
                "                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))\n"
                "                UiStyleHelper.applyTabularNums(this)\n"
                "            }\n"
                "        )\n\n"
                "        root.addView(\n"
                "            buildAllowanceCardView(context, summary, en),\n"
                "            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {\n"
                "                bottomMargin = UiStyleHelper.dp(context, 10)\n"
                "            }\n"
                "        )\n\n"
                "        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)\n"
                "        var navigatingToChild = false\n"
                "        var returnedToParent = false\n"
                "        fun returnOnce() {\n"
                "            if (!returnedToParent && onDismissReturn != null) {\n"
                "                returnedToParent = true\n"
                "                onDismissReturn.invoke()\n"
                "            }\n"
                "        }\n"
                "        dialog.setOnDismissListener {\n"
                "            if (!navigatingToChild) {\n"
                "                returnOnce()\n"
                "            }\n"
                "        }\n\n"
                "        val boundClick: ((LocalDate, LocalDate?) -> Unit)? = if (onRequestClick != null) {\n"
                "            { reqStart, reqEnd ->\n"
                "                navigatingToChild = true\n"
                "                dialog.dismiss()\n"
                "                onRequestClick(reqStart, reqEnd)\n"
                "            }\n"
                "        } else {\n"
                "            null\n"
                "        }\n\n"
                "        val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, boundClick)\n"
                "        if (monthReqBox != null) {\n"
                "            root.addView(\n"
                "                monthReqBox,\n"
                "                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {\n"
                "                    bottomMargin = UiStyleHelper.dp(context, 10)\n"
                "                }\n"
                "            )\n"
                "        }\n\n"
                "        val closeBtn = Button(context).apply {\n"
                '            text = if (en) "Close" else "Sulje"\n'
                "            isAllCaps = false\n"
                "            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))\n"
                "            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n"
                "            background = UiStyleHelper.rippleTransparentBg(context, 12f)\n"
                "            setOnClickListener {\n"
                "                navigatingToChild = false\n"
                "                dialog.dismiss()\n"
                "            }\n"
                "        }\n"
                "        root.addView(\n"
                "            closeBtn,\n"
                "            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))\n"
                "        )\n"
                "        dialog.show()\n"
                "    }"
            )
            if cur_block != replacement_block:
                text = text[:start_idx] + replacement_block + text[block_end:]
                print("  [PÄIVITETTY] ShiftSummaryCardsHelper: kuukausikortin linkitys ja paluulogiikka")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = (
        "    private fun showAllowanceBottomSheet(periodTitle: String, summary: ShiftAllowanceSummary) {\n"
        "        val monthStart = displayedMonth.atDay(1)\n"
        "        val monthEnd = displayedMonth.atEndOfMonth()\n"
        "        ShiftSummaryCardsHelper.showAllowanceBottomSheet(\n"
        "            context = context,\n"
        "            periodTitle = periodTitle,\n"
        "            summary = summary,\n"
        "            rangeStart = monthStart,\n"
        "            rangeEnd = monthEnd,\n"
        "            combinedMap = buildCombinedDayMap()\n"
        "        )\n"
        "    }"
    )
    new_fn = (
        "    private fun showAllowanceBottomSheet(\n"
        "        periodTitle: String,\n"
        "        summary: ShiftAllowanceSummary,\n"
        "        onDismissReturn: (() -> Unit)? = null\n"
        "    ) {\n"
        "        val monthStart = displayedMonth.atDay(1)\n"
        "        val monthEnd = displayedMonth.atEndOfMonth()\n"
        "        val combinedMap = buildCombinedDayMap()\n"
        "        ShiftSummaryCardsHelper.showAllowanceBottomSheet(\n"
        "            context = context,\n"
        "            periodTitle = periodTitle,\n"
        "            summary = summary,\n"
        "            rangeStart = monthStart,\n"
        "            rangeEnd = monthEnd,\n"
        "            combinedMap = combinedMap,\n"
        "            onRequestClick = { reqStart, reqEnd ->\n"
        "                openTargetFromRequest(reqStart, reqEnd, combinedMap) {\n"
        "                    showAllowanceBottomSheet(periodTitle, summary, onDismissReturn)\n"
        "                }\n"
        "            },\n"
        "            onDismissReturn = onDismissReturn\n"
        "        )\n"
        "    }"
    )
    if old_fn in text:
        text = text.replace(old_fn, new_fn, 1)
        print("  [PÄIVITETTY] NativeShiftsView: kuukausikortin toivelinkitys ja paluukutsu")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    print("  [OK - jo sovellettu] NativeShiftsView")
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
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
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
