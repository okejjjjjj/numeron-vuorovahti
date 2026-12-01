#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Kotiosasto ja muualla olevien työvuorojen korostus:
- SettingsDialogHelper.kt:
  * Lisää "Korosta vuorot muualla" -kytkimen ja "Kotiosasto"-kentän
- NativeShiftsView.kt:
  * Korostaa kotiosaston ulkopuoliset työvuorot kuukausikalenterissa ja viikkoluettelossa
    (ma-su) normalisoidulla vertailulla
- CalendarSyncHelper.kt:
  * Lisää " ↗"-merkin muualla kuin kotiosastolla olevan työvuoron otsikkoon
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

SDH_PREFS_KT = '        val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", true)\n        val otherDetailsContainer = createCollapsibleContainer(initialHighlightOther)\n        val switchHighlightOther = createToggleRow(\n            parent = displayCard,\n            title = if (en) "Highlight shifts at other locations" else "Korosta vuorot muualla",\n            subtitle = if (en) {\n                "Highlights shifts outside your main unit in the calendar and list"\n            } else {\n                "Korostaa muut kuin kotiosaston työvuorot kalenterissa ja listassa"\n            },\n            initialChecked = initialHighlightOther\n        ) { enabled ->\n            animateCollapsibleSection(otherDetailsContainer, enabled)\n        }\n        otherDetailsContainer.addView(\n            createLabel(if (en) "Home unit / ward (separate multiple with ,)" else "Kotiosasto (useampi pilkulla erotettuna)")\n        )\n        val editHomeUnit = EditText(context).apply {\n            hint = if (en) "e.g. Onni, 2536" else "esim. Onni, 2536"\n            setText(prefs.getString("home_unit_name", ""))\n            inputType = InputType.TYPE_CLASS_TEXT\n            isSingleLine = true\n            styleEditText(this)\n        }\n        otherDetailsContainer.addView(editHomeUnit)\n        displayCard.addView(otherDetailsContainer)'

NSV_HELPERS_KT = '    private fun normalizeLocationToken(raw: String): String {\n        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")\n        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")\n    }\n\n    private fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {\n        val homeTokens = homeUnitRaw\n            .split(",", ";", "|")\n            .map { normalizeLocationToken(it) }\n            .filter { it.length >= 2 }\n        if (homeTokens.isEmpty()) return false\n\n        val candidates = listOf(shift.location, shift.rawTitle)\n            .map { normalizeLocationToken(it) }\n            .filter { it.isNotEmpty() }\n        if (candidates.isEmpty()) return false\n\n        val matchesHome = candidates.any { cand ->\n            homeTokens.any { h ->\n                cand.contains(h) || (cand.length >= 3 && h.contains(cand))\n            }\n        }\n        return !matchesHome\n    }\n\n    private fun wrapOtherLocationDrawable(\n        context: Context,\n        baseDrawable: android.graphics.drawable.Drawable,\n        radiusDp: Float\n    ): android.graphics.drawable.Drawable {\n        val r = UiStyleHelper.dpF(context, radiusDp)\n        val stroke = android.graphics.drawable.GradientDrawable().apply {\n            shape = android.graphics.drawable.GradientDrawable.RECTANGLE\n            cornerRadius = r\n            setColor(android.graphics.Color.TRANSPARENT)\n            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))\n        }\n        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))\n    }'


CAL_SYNC_ADD_KT = '    private fun normalizeCalendarUnitToken(raw: String): String {\n        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")\n        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")\n    }\n\n    private fun isOtherLocationWorkShift(\n        context: Context,\n        title: String,\n        description: String = ""\n    ): Boolean {\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false\n        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()\n        val homeTokens = homeUnitRaw\n            .split(",", ";", "|")\n            .map { normalizeCalendarUnitToken(it) }\n            .filter { it.length >= 2 }\n        if (homeTokens.isEmpty()) return false\n\n        val candidates = listOf(title, description)\n            .map { normalizeCalendarUnitToken(it) }\n            .filter { it.isNotEmpty() }\n        if (candidates.isEmpty()) return false\n\n        val matchesHome = candidates.any { cand ->\n            homeTokens.any { h ->\n                cand.contains(h) || (cand.length >= 3 && h.contains(cand))\n            }\n        }\n        return !matchesHome\n    }'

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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sr_block = """        val initialShortRest = prefs.getBoolean("show_short_rest_warning", true)
        val switchShortRest = createToggleRow(
            parent = displayCard,
            title = if (en) "Short rest warning (< 11 h)" else "Varoita lyhyestä lepoajasta (< 11 h)",
            subtitle = if (en) "Marks days where rest between consecutive shifts is under 11 hours" else "Näyttää varoitusmerkin, jos peräkkäisten vuorojen väli on alle 11 tuntia",
            initialChecked = initialShortRest
        )"""
    text = replace_once(
        text,
        old_sr_block,
        old_sr_block + "\n\n" + SDH_PREFS_KT,
        "SettingsDialogHelper: Kotiosasto-kenttä ja korostuskytkin",
    )

    old_save_sr = '                .putBoolean("show_short_rest_warning", newShortRest)'
    new_save_sr = (
        '                .putBoolean("show_short_rest_warning", newShortRest)\n'
        '                .putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)\n'
        '                .putString("home_unit_name", editHomeUnit.text.toString().trim())'
    )
    text = replace_once(text, old_save_sr, new_save_sr, "SettingsDialogHelper: tallennetaan kotiosasto ja korostusasetus")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_rk = '        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)'
    new_rk = (
        '        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)\n'
        '        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)\n'
        '        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()'
    )
    text = replace_once(text, old_rk, new_rk, "NativeShiftsView.buildRenderKey: kotiosasto-avain")

    old_rcg = (
        '        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)\n'
        '        val anchorMonday = resolvePeriodAnchorMonday()'
    )
    new_rcg = (
        '        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)\n'
        '        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)\n'
        '        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()\n'
        '        val anchorMonday = resolvePeriodAnchorMonday()'
    )
    text = replace_once(text, old_rcg, new_rcg, "NativeShiftsView.renderCalendarGrid: kotiosasto-asetukset")

    old_list_loop = '            for (entry in entries) {'
    new_list_loop = (
        '            val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)\n'
        '            val homeUnit = prefs.getString("home_unit_name", "").orEmpty()\n'
        '            for (entry in entries) {'
    )
    text = replace_once(text, old_list_loop, new_list_loop, "NativeShiftsView.showSurroundingDaysListSheet: kotiosasto-asetukset")

    if "val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)" in text:
        print("  [OK - jo sovellettu] NativeShiftsView: kuukausiruudukon muu kohde -korostus")
    else:
        start_anchor = "                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)"
        end_anchor = "                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)"
        s_i = text.find(start_anchor)
        e_i = text.find(end_anchor, s_i) if s_i != -1 else -1
        if s_i != -1 and e_i != -1:
            repl = (
                "                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)\n"
                "                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)\n"
                "                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)\n"
                '                    val label = if (isOtherLoc) "↗ ${shift.startText}\\n${shift.endText}" else "${shift.startText}\\n${shift.endText}"\n'
                "                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)\n"
                "                    val badge = TextView(context).apply {\n"
                "                        text = label\n"
                "                        setTextColor(fgColor)\n"
                "                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)\n"
                "                        setTypeface(null, Typeface.BOLD)\n"
                "                        gravity = Gravity.CENTER\n"
                "                        maxLines = 2\n"
                "                        includeFontPadding = false\n"
                "                        setLineSpacing(dp(1).toFloat(), 1f)\n"
                "                        UiStyleHelper.applyTabularNums(this)\n"
                "                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg"
            )
            text = text[:s_i] + repl + text[e_i + len(end_anchor):]
            print("  [PÄIVITETTY] NativeShiftsView: kuukausiruudukon muu kohde -korostus")
        else:
            print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView: kuukausiruudukon muu kohde -korostus")

    if "val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)" in text:
        print("  [OK - jo sovellettu] NativeShiftsView: viikkoluettelon muu kohde -korostus")
    else:
        l_start = "                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)"
        l_end = "                            background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)"
        ls_i = text.find(l_start)
        le_i = text.find(l_end, ls_i) if ls_i != -1 else -1
        if ls_i != -1 and le_i != -1:
            l_repl = (
                "                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)\n"
                "                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)\n"
                "                    val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)\n"
                '                    val locClean = sh.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()\n'
                "                    val locWithTag = if (isOtherLocList) {\n"
                '                        val tag = if (en) "Other location" else "Muu kohde"\n'
                '                        if (locClean.isNotEmpty()) "$locClean ($tag)" else tag\n'
                "                    } else {\n"
                "                        locClean\n"
                "                    }\n"
                "                    val detailLine = listOf(\n"
                '                        (if (isOtherLocList) "↗ " else "") + "${sh.startText}–${sh.endText}",\n'
                "                        locWithTag,\n"
                '                        listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")\n'
                '                    ).filter { it.isNotBlank() }.joinToString(" • ")\n'
                "                    val baseListBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)\n\n"
                "                    dayCard.addView(\n"
                "                        TextView(context).apply {\n"
                "                            text = detailLine\n"
                "                            setTextColor(fgCol)\n"
                "                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n"
                "                            setTypeface(null, Typeface.BOLD)\n"
                "                            background = if (isOtherLocList) wrapOtherLocationDrawable(context, baseListBg, 8f) else baseListBg"
            )
            text = text[:ls_i] + l_repl + text[le_i + len(l_end):]
            print("  [PÄIVITETTY] NativeShiftsView: viikkoluettelon muu kohde -korostus")
        else:
            print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView: viikkoluettelon muu kohde -korostus")

    old_pick = """    private fun pickShiftRgb("""
    text = replace_once(text, old_pick, NSV_HELPERS_KT + "\n\n" + old_pick, "NativeShiftsView: apufunktiot kotiosaston vertailuun")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun isOtherLocationWorkShift(" not in text:
        last_brace = text.rfind("}")
        if last_brace != -1:
            text = text[:last_brace] + "\n\n" + CAL_SYNC_ADD_KT + "\n}\n"
            print("  [PÄIVITETTY] CalendarSyncHelper: kotiosastovertailun apufunktiot")
        else:
            print("  [VAROITUS - luokan loppua ei löytynyt] CalendarSyncHelper: apufunktiot")
    else:
        print("  [OK - jo sovellettu] CalendarSyncHelper: kotiosastovertailun apufunktiot")

    if "isOtherLocationWorkShift(context," not in text:
        m_title = re.search(
            r'(val\s+(?:eventTitle|title)\s*=\s*)([^\n]+)',
            text
        )
        if m_title:
            expr = m_title.group(2).strip()
            repl_line = (
                f'{m_title.group(1)}{expr}.let {{ baseTitle ->\n'
                f'                if (!baseTitle.endsWith("↗") && isOtherLocationWorkShift(context, baseTitle))\n'
                f'                    "$baseTitle ↗"\n'
                f'                else\n'
                f'                    baseTitle\n'
                f'            }}'
            )
            text = text[:m_title.start()] + repl_line + text[m_title.end():]
            print("  [PÄIVITETTY] CalendarSyncHelper: lisätty ↗-merkki muualla olevan vuoron otsikkoon")
        else:
            print("  [VAROITUS - otsikkoriviä ei löytynyt] CalendarSyncHelper: ↗-merkki")
    else:
        print("  [OK - jo sovellettu] CalendarSyncHelper: ↗-merkki")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    for filename, fn in [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
