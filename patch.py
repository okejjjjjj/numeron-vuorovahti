#!/usr/bin/env python3
# Numeron Vuorovahti - Toivesivun korttien ja FAB-painikkeen visuaaliset parannukset (patch.py)
#
# 1. NativeRequestsView.kt:
#    - Otsikko (typeTv): selkeämpi painoarvo (16.5 sp, strongColor, riviväli ja tilaa)
#    - Päivämäärä omalle rivilleen kalenteri-ikonin (ic_nav_shifts) kera
#    - Mahdollinen kellonaika omalle rivilleen kello-ikonin (ic_nav_stamp) kera
#    - Toissijainen tieto (aikaleima + käsittelijän sähköposti) pienempänä (11 sp) ja
#      matalakontrastisena (alpha 0.72) siististi kortin alalaidassa
#    - Alaoikean +-toimintopainikkeelle (btnAdd) syvempi varjo ja korkeusvaikutelma
#      (elevation, translationZ ja värillinen spot/ambient-varjo Android 9+:ssa)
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


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.os.Build",
            "android.text.TextUtils",
        ],
    )

    # 1. FAB: subtle depth & shadow
    old_fab = """        btnAdd = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = DemoModeHelper.str(context, R.string.ui_fb0e4405)
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 22))
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#259CE8", "#1368A3", 99f)
            elevation = dp(8).toFloat()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        listHost.addView(
            btnAdd,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16)
                bottomMargin = dp(16)
            }
        )"""

    new_fab = """        btnAdd = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = DemoModeHelper.str(context, R.string.ui_fb0e4405)
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 22))
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#259CE8", "#1368A3", 99f)
            elevation = dp(12).toFloat()
            translationZ = dp(4).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineSpotShadowColor = UiStyleHelper.parseColorCached("#990284C7")
                outlineAmbientShadowColor = UiStyleHelper.parseColorCached("#550284C7")
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        listHost.addView(
            btnAdd,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(18)
                bottomMargin = dp(20)
            }
        )"""

    if "translationZ = dp(4).toFloat()" not in text and old_fab in text:
        text = text.replace(old_fab, new_fab, 1)

    # 2. Request card layout (title weight, calendar icon date row, clock icon time row, subtle bottom meta)
    card_pattern = re.compile(
        r"""            val typeTv = TextView\(context\)\.apply \{
                text = item\.type
                setTextColor\(primaryColor\)
                setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 15\.5f\)
                setTypeface\((?:null|typeface), Typeface\.BOLD\)
            \}
            topRow\.addView\(typeTv, LayoutParams\(0, LayoutParams\.WRAP_CONTENT, 1f\)\)

            val statusTv = TextView\(context\)\.apply \{
                text = ShiftRequestsHelper\.resolveStatusLabel\(context, item\)
                setTextColor\(badgeFgColor\)
                setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 11\.5f\)
                setTypeface\((?:null|typeface), Typeface\.BOLD\)
                background = UiStyleHelper\.hairlineBg\(context, badgeBg, 99f, badgeBorder\)
                setPadding\(dp\(10\), dp\(4\), dp\(10\), dp\(4\)\)
            \}
            topRow\.addView\(
                statusTv,
                LayoutParams\(LayoutParams\.WRAP_CONTENT, LayoutParams\.WRAP_CONTENT\)\.apply \{
                    marginStart = dp\(8\)
                \}
            \)
            cardBody\.addView\(topRow, LayoutParams\(LayoutParams\.MATCH_PARENT, LayoutParams\.WRAP_CONTENT\)\)

            val dateLine = buildString \{
                if \(item\.dateFrom != null\) \{
                    if \(item\.dateTo != null && item\.dateTo != item\.dateFrom\) \{
                        val sameYear = item\.dateFrom\.year == item\.dateTo\.year
                        append\(formatDateWithDow\(item\.dateFrom, includeYear = !sameYear\)\)
                        append\(" – "\)
                        append\(formatDateWithDow\(item\.dateTo, includeYear = true\)\)
                    \} else \{
                        append\(formatDateWithDow\(item\.dateFrom, includeYear = true\)\)
                    \}
                \}
                if \(item\.timeFromText\.isNotEmpty\(\) \|\| item\.timeToText\.isNotEmpty\(\)\) \{
                    if \(isNotEmpty\(\)\) append\("  •  "\)
                    append\(item\.timeFromText\)
                    if \(item\.timeToText\.isNotEmpty\(\)\) \{
                        append\("–"\)
                        append\(item\.timeToText\)
                    \}
                \}
                if \(item\.belongsToSeries\) \{
                    if \(isNotEmpty\(\)\) append\("  •  "\)
                    append\(DemoModeHelper\.str\(context, R\.string\.ui_de11ad1c\)\)
                \}
            \}

            if \(dateLine\.isNotEmpty\(\)\) \{
                cardBody\.addView\(
                    TextView\(context\)\.apply \{
                        text = dateLine
                        setTextColor\(accentColor\)
                        setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 13\.5f\)
                        setTypeface\((?:null|typeface), Typeface\.BOLD\)
                        setPadding\(0, dp\(6\), 0, 0\)
                        UiStyleHelper\.applyTabularNums\(this\)
                    \}
                \)
            \}

            if \(item\.info\.isNotEmpty\(\)\) \{
                cardBody\.addView\(
                    TextView\(context\)\.apply \{
                        text = item\.info
                        setTextColor\(secondaryColor\)
                        setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 13f\)
                        setPadding\(0, dp\(4\), 0, 0\)
                    \}
                \)
            \}

            val metaParts = mutableListOf<String>\(\)
            if \(item\.approvedDateMs != null && item\.approvedDateMs > 0L\) \{
                val dtStr = Instant\.ofEpochMilli\(item\.approvedDateMs\)
                    \.atZone\(systemZone\)
                    \.toLocalDateTime\(\)
                    \.format\(FMT_DATE_TIME\)
                metaParts\.add\(dtStr\)
            \}
            if \(item\.approvedBy\.isNotEmpty\(\)\) \{
                metaParts\.add\(item\.approvedBy\)
            \}
            if \(metaParts\.isNotEmpty\(\)\) \{
                cardBody\.addView\(
                    TextView\(context\)\.apply \{
                        text = metaParts\.joinToString\(" • "\)
                        setTextColor\(mutedColor\)
                        setTextSize\(TypedValue\.COMPLEX_UNIT_SP, 11\.5f\)
                        setPadding\(0, dp\(6\), 0, 0\)
                        UiStyleHelper\.applyTabularNums\(this\)
                    \}
                \)
            \}"""
    )

    new_card_body = """            val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
            val secondaryHex = UiStyleHelper.textSecondaryHex(context)

            val typeTv = TextView(context).apply {
                text = item.type
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(typeface, Typeface.BOLD)
                setLineSpacing(0f, 1.12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            topRow.addView(typeTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val statusTv = TextView(context).apply {
                text = ShiftRequestsHelper.resolveStatusLabel(context, item)
                setTextColor(badgeFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, badgeBg, 99f, badgeBorder)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            topRow.addView(
                statusTv,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(10)
                }
            )
            cardBody.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dateText = buildString {
                if (item.dateFrom != null) {
                    if (item.dateTo != null && item.dateTo != item.dateFrom) {
                        val sameYear = item.dateFrom.year == item.dateTo.year
                        append(formatDateWithDow(item.dateFrom, includeYear = !sameYear))
                        append(" – ")
                        append(formatDateWithDow(item.dateTo, includeYear = true))
                    } else {
                        append(formatDateWithDow(item.dateFrom, includeYear = true))
                    }
                }
                if (item.belongsToSeries) {
                    if (isNotEmpty()) append("  •  ")
                    append(DemoModeHelper.str(context, R.string.ui_de11ad1c))
                }
            }

            if (dateText.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = dateText
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL
                        compoundDrawablePadding = dp(7)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_shifts, accentHex, 14),
                            null,
                            null,
                            null
                        )
                        setPadding(0, dp(9), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            val timeText = buildString {
                if (item.timeFromText.isNotEmpty() || item.timeToText.isNotEmpty()) {
                    append(item.timeFromText)
                    if (item.timeToText.isNotEmpty()) {
                        append("–")
                        append(item.timeToText)
                    }
                }
            }

            if (timeText.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = timeText
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL
                        compoundDrawablePadding = dp(7)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_stamp, secondaryHex, 13),
                            null,
                            null,
                            null
                        )
                        setPadding(0, dp(5), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }

            if (item.info.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = item.info
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, dp(6), 0, 0)
                    }
                )
            }

            val metaParts = mutableListOf<String>()
            if (item.approvedDateMs != null && item.approvedDateMs > 0L) {
                val dtStr = Instant.ofEpochMilli(item.approvedDateMs)
                    .atZone(systemZone)
                    .toLocalDateTime()
                    .format(FMT_DATE_TIME)
                metaParts.add(dtStr)
            }
            if (item.approvedBy.isNotEmpty()) {
                metaParts.add(item.approvedBy)
            }
            if (metaParts.isNotEmpty()) {
                cardBody.addView(
                    TextView(context).apply {
                        text = metaParts.joinToString(" • ")
                        setTextColor(mutedColor)
                        alpha = 0.72f
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(8), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }"""

    if "R.drawable.ic_nav_shifts, accentHex, 14" not in text:
        new_text, count = card_pattern.subn(lambda _: new_card_body, text, count=1)
        if count == 1:
            text = new_text

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/NativeRequestsView.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeRequestsView.kt")
        return 1

    changed = 1 if patch_native_requests_view(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
