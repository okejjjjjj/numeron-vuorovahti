#!/usr/bin/env python3
# Numeron Vuorovahti - Kalenterihaun valintanapit tulosten alle, Toiveet-haku & tyhjän tilan tekstit (patch.py)
#
# 1. NativeShiftsSearchSheet.kt:
#    - Siirtää suodatinpillerit (Vapaat vkl, Aamut, Illat, Yöt, Lomat, Toiveet) tulosten alle
#      heti Sulje-napin yläpuolelle, jolloin napit pysyvät paikallaan peukalon alla
#    - Käärii tulokset enimmäiskorkeudella rajattuun ScrollView-säilöön (wrapInScrollView = false),
#      jotta napit ja Sulje-painike pysyvät aina näkyvissä
#    - Lisää "Toiveet"-suodattimen (tulevat toiveet välimuistista ja kalenterista)
#    - Näyttää suodatinkohtaisen tyhjän tilan tekstin (esim. "Ei tulevia yövuoroja")
# 2. values-fi/strings.xml & values/strings.xml:
#    - Tiivistää otsikon ui_5a61bd57 -> "KALENTERIHAKU" / "CALENDAR SEARCH"
#    - Lisää 6 suodatinkohtaista tyhjän tilan merkkijonoa (search_empty_*)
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


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if f"import {imp}" not in text]
    if not missing:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        ins = [f"import {imp}" for imp in missing]
        lines = lines[: last_imp_idx + 1] + ins + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def replace_string_value(text: str, key: str, new_value: str) -> str:
    return re.sub(
        rf'(<string name="{re.escape(key)}">)[^<]*(</string>)',
        lambda m: f"{m.group(1)}{new_value}{m.group(2)}",
        text,
        count=1,
    )


# 1. NativeShiftsSearchSheet.kt
def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.widget.FrameLayout",
            "android.widget.ScrollView",
        ],
    )

    old_layout = """    val filterRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    val filterScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(filterRow)
    }
    root.addView(
        filterScroll,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
    )

    val resultsHost = LinearLayout(context).apply { orientation = VERTICAL }
    resultsHost.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_4b96051f)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
    )
    root.addView(resultsHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
    var searchLoadJob: Job? = null
    dialog.setOnDismissListener {
        searchLoadJob?.cancel()
        searchLoadJob = null
    }

    root.addView(
        createDialogCloseButton { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    var selectedFilter = "FREE_WEEKENDS"
    val filterDefs = listOf(
        "FREE_WEEKENDS" to (DemoModeHelper.str(context, R.string.ui_fba74a9e)),
        "MORNING" to (DemoModeHelper.str(context, R.string.ui_7aa8f1bd)),
        "EVENING" to (DemoModeHelper.str(context, R.string.ui_cd7d34c7)),
        "NIGHT" to (DemoModeHelper.str(context, R.string.ui_98f9b672)),
        "LEAVES" to (DemoModeHelper.str(context, R.string.ui_e4be8b72))
    )"""

    new_layout = """    val resultsMaxH = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(220))
    val resultsHost = LinearLayout(context).apply { orientation = VERTICAL }
    resultsHost.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_4b96051f)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
    )
    val resultsScroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = View.MeasureSpec.makeMeasureSpec(resultsMaxH, View.MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }.apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val filterRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    val filterScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(filterRow)
    }
    root.addView(
        filterScroll,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(4)
        }
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(
        context = context,
        contentView = root,
        wrapInScrollView = false,
        canChildScrollUp = { resultsScroll.scrollY > 0 }
    )
    var searchLoadJob: Job? = null
    dialog.setOnDismissListener {
        searchLoadJob?.cancel()
        searchLoadJob = null
    }

    root.addView(
        createDialogCloseButton { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    var selectedFilter = "FREE_WEEKENDS"
    val filterDefs = listOf(
        "FREE_WEEKENDS" to (DemoModeHelper.str(context, R.string.ui_fba74a9e)),
        "MORNING" to (DemoModeHelper.str(context, R.string.ui_7aa8f1bd)),
        "EVENING" to (DemoModeHelper.str(context, R.string.ui_cd7d34c7)),
        "NIGHT" to (DemoModeHelper.str(context, R.string.ui_98f9b672)),
        "LEAVES" to (DemoModeHelper.str(context, R.string.ui_e4be8b72)),
        "REQUESTS" to (DemoModeHelper.str(context, R.string.nav_requests))
    )"""

    if old_layout in text:
        text = text.replace(old_layout, new_layout, 1)

    old_render_start = """        resultsHost.removeAllViews()
        val today = LocalDate.now()"""
    new_render_start = """        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)
        val today = LocalDate.now()"""
    if "resultsScroll.scrollTo(0, 0)" not in text and old_render_start in text:
        text = text.replace(old_render_start, new_render_start, 1)

    old_leaves_end = """                rows.add(
                    SearchRow(
                        targetJump,
                        rangeTitle,
                        displayTitle,
                        if (kind == "sick") "#EF4444" else "#22C55E"
                    )
                )
            }
        } else {"""

    new_leaves_end = """                rows.add(
                    SearchRow(
                        targetJump,
                        rangeTitle,
                        displayTitle,
                        if (kind == "sick") "#EF4444" else "#22C55E"
                    )
                )
            }
        } else if (selectedFilter == "REQUESTS") {
            if (!DemoModeHelper.isDemoEnabled(context)) {
                val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
                    .filter { item ->
                        val fromD = item.dateFrom ?: return@filter false
                        val toD = item.dateTo ?: fromD
                        !toD.isBefore(today)
                    }
                    .sortedBy { it.dateFrom ?: LocalDate.MAX }
                val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
                for (item in cachedReqs.take(14)) {
                    val sDate = item.dateFrom ?: continue
                    val eDate = item.dateTo ?: sDate
                    val dowStart = weekdaysShort[sDate.dayOfWeek.value - 1]
                    val dowEnd = weekdaysShort[eDate.dayOfWeek.value - 1]
                    val rangeTitle = if (sDate == eDate) {
                        "$dowStart ${sDate.format(FMT_DATE_SINGLE)}"
                    } else {
                        "$dowStart ${sDate.format(FMT_SHORT_DATE)} – $dowEnd ${eDate.format(FMT_SHORT_DATE)}"
                    }
                    val typeLabel = item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }
                    val timeStr = ShiftRequestsHelper.formatTimeRange(item)
                    val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
                    val sub = if (statusStr.isNotEmpty()) {
                        "$typeLabel$timeStr • $statusStr"
                    } else {
                        "$typeLabel$timeStr"
                    }
                    val badgeHex = when (ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)) {
                        50 -> "#22C55E"
                        40 -> "#F59E0B"
                        80 -> "#EF4444"
                        else -> UiStyleHelper.accentHex(context)
                    }
                    val targetJump = if (sDate.isBefore(today)) today else sDate
                    rows.add(SearchRow(targetJump, rangeTitle, sub, badgeHex))
                }
            }
        } else {"""

    if 'else if (selectedFilter == "REQUESTS")' not in text and old_leaves_end in text:
        text = text.replace(old_leaves_end, new_leaves_end, 1)

    old_empty = """        if (rows.isEmpty()) {
            resultsHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_f9a1c7c7)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
            )
            return
        }"""

    new_empty = """        if (rows.isEmpty()) {
            val emptyRes = when (selectedFilter) {
                "FREE_WEEKENDS" -> R.string.search_empty_free_weekends
                "MORNING" -> R.string.search_empty_morning
                "EVENING" -> R.string.search_empty_evening
                "NIGHT" -> R.string.search_empty_night
                "LEAVES" -> R.string.search_empty_leaves
                "REQUESTS" -> R.string.search_empty_requests
                else -> R.string.ui_f9a1c7c7
            }
            resultsHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, emptyRes)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
            )
            return
        }"""

    if old_empty in text:
        text = text.replace(old_empty, new_empty, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt: napit tulosten alle, Toiveet-haku & tyhjän tilan tekstit")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


# 2. strings.xml (FI & EN)
STRINGS_FI = [
    ("search_empty_free_weekends", "Ei tulevia vapaita viikonloppuja"),
    ("search_empty_morning", "Ei tulevia aamuvuoroja"),
    ("search_empty_evening", "Ei tulevia iltavuoroja"),
    ("search_empty_night", "Ei tulevia yövuoroja"),
    ("search_empty_leaves", "Ei tulevia lomia"),
    ("search_empty_requests", "Ei tulevia toiveita"),
]

STRINGS_EN = [
    ("search_empty_free_weekends", "No upcoming free weekends"),
    ("search_empty_morning", "No upcoming morning shifts"),
    ("search_empty_evening", "No upcoming evening shifts"),
    ("search_empty_night", "No upcoming night shifts"),
    ("search_empty_leaves", "No upcoming leaves"),
    ("search_empty_requests", "No upcoming requests"),
]


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_string_value(text, "ui_5a61bd57", "KALENTERIHAKU" if is_fi else "CALENDAR SEARCH")

    pairs = STRINGS_FI if is_fi else STRINGS_EN
    to_add = []
    for key, val in pairs:
        if f'name="{key}"' not in text:
            to_add.append(f'    <string name="{key}">{val}</string>')
    if to_add and "</resources>" in text:
        text = text.replace("</resources>", "\n".join(to_add) + "\n</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: otsikko & tyhjän tilan tekstit")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/NativeShiftsSearchSheet.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return 1

    changed = 0
    if patch_search_sheet(p):
        changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
