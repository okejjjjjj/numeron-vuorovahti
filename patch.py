#!/usr/bin/env python3
# Numeron Vuorovahti - Vuosi- ja työmatkakoosteen osastojen yhdistäminen (patch.py)
#
# 1. YearlyReportHelper.kt:
#    - Lisää osastojen yhdistämiskartan (`unit_merge_map_json` / demossa `demo_unit_merge_map_json`).
#    - `computeReport()` yhdistää määritellyt osastot samaan toimipisteriviin (uniikit työpäivät,
#      vuorot, tunnit ja työmatkat summautuvat yhteen).
#    - Osastoriviä näpäyttämällä avautuvassa dialogissa voi nyt:
#        * asettaa/muokata yhdensuuntaisen työmatkan (km)
#        * yhdistää osaston toiseen koosteessa näkyvään osastoon
#        * purkaa aiemmin tehtyjä osastojen yhdistämisiä
#    - Osastorivin alatekstissä näkyy myös tieto yhdistettyjen osastojen määrästä.
# 2. SettingsBackupManager.kt:
#    - Lisää `unit_merge_map_json`-avaimen JSON-varmuuskopioon ja palautukseen.
# 3. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidut merkkijonot suomeksi ja englanniksi.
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


MERGE_HELPERS = r'''    private const val PREF_UNIT_MERGE_MAP = "unit_merge_map_json"

    private fun mergePrefKey(context: Context): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$PREF_UNIT_MERGE_MAP" else PREF_UNIT_MERGE_MAP

    fun getUnitMergeMap(context: Context): Map<String, String> {
        val raw = context.numeronPrefs().getString(mergePrefKey(context), "").orEmpty().trim()
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (k.isNotEmpty() && v.isNotEmpty() && k != v) {
                    result[k] = v
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun resolveMergedUnit(rawUnit: String, mergeMap: Map<String, String>): String {
        var cur = rawUnit.trim()
        val visited = HashSet<String>()
        var steps = 0
        while (steps < 8 && cur.isNotEmpty()) {
            val next = mergeMap[cur] ?: break
            if (next == cur || !visited.add(cur)) break
            cur = next
            steps++
        }
        return cur
    }

    private fun saveUnitMergeMap(context: Context, map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) {
            if (k.isNotBlank() && v.isNotBlank() && k != v) {
                obj.put(k.trim(), v.trim())
            }
        }
        val editor = context.numeronPrefs().edit()
        if (obj.length() == 0) {
            editor.remove(mergePrefKey(context))
        } else {
            editor.putString(mergePrefKey(context), obj.toString())
        }
        editor.apply()
    }

    fun setUnitMergeTarget(context: Context, sourceUnit: String, targetUnit: String) {
        val src = sourceUnit.trim()
        val dst = targetUnit.trim()
        if (src.isEmpty() || dst.isEmpty() || src == dst) return
        val map = LinkedHashMap(getUnitMergeMap(context))
        // Ohjaa myös mahdolliset aiemmin sourceUnit-osastoon yhdistetyt suoraan uuteen kohteeseen
        for ((k, v) in map.toList()) {
            if (v == src) {
                if (k == dst) map.remove(k) else map[k] = dst
            }
        }
        map[src] = dst
        saveUnitMergeMap(context, map)
    }

    fun removeUnitMergeSource(context: Context, sourceUnit: String) {
        val src = sourceUnit.trim()
        if (src.isEmpty()) return
        val map = LinkedHashMap(getUnitMergeMap(context))
        if (map.remove(src) != null) {
            saveUnitMergeMap(context, map)
        }
    }

    fun getMergedSourcesForTarget(context: Context, targetUnit: String): List<String> {
        val dst = targetUnit.trim()
        if (dst.isEmpty()) return emptyList()
        return getUnitMergeMap(context)
            .filterValues { it == dst }
            .keys
            .sorted()
    }
'''

DIALOG_MERGE_SECTION = r'''        val btnBg = UiStyleHelper.headerCellHex(context)
        val mergedSources = getMergedSourcesForTarget(context, unitName)
        if (mergedSources.isNotEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_included_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, dp(12), 0, dp(6))
                }
            )
            for (src in mergedSources) {
                val chipRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        removeUnitMergeSource(context, src)
                        dlg.dismiss()
                        onSaved()
                    }
                }
                chipRow.addView(
                    TextView(context).apply {
                        text = src
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                chipRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_merge_unmerge_btn)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                    }
                )
                root.addView(
                    chipRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) }
                )
            }
        }

        if (otherUnitNames.isNotEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_into_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, dp(12), 0, dp(2))
                }
            )
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_into_sub)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, 0, 0, dp(6))
                }
            )
            for (target in otherUnitNames) {
                val targetBtn = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_merge_target_row, target)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        setUnitMergeTarget(context, unitName, target)
                        dlg.dismiss()
                        onSaved()
                    }
                }
                root.addView(
                    targetBtn,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) }
                )
            }
        }
'''

EN_STRINGS = [
    ("yearly_merge_included_label", "MERGED INTO THIS UNIT"),
    ("yearly_merge_unmerge_btn", "Unmerge ✕"),
    ("yearly_merge_into_label", "MERGE INTO ANOTHER UNIT"),
    ("yearly_merge_into_sub", "Combine shifts and commute days if this unit is at the same location:"),
    ("yearly_merge_target_row", "Merge into: %1$s"),
    ("yearly_merge_badge_count", "+%1$d merged"),
]

FI_STRINGS = [
    ("yearly_merge_included_label", "TÄHÄN OSASTOON YHDISTETYT"),
    ("yearly_merge_unmerge_btn", "Pura ✕"),
    ("yearly_merge_into_label", "YHDISTÄ TOISEEN OSASTOON"),
    ("yearly_merge_into_sub", "Yhdistä vuorot ja työmatkapäivät, jos osasto on samassa paikassa:"),
    ("yearly_merge_target_row", "Yhdistä osastoon: %1$s"),
    ("yearly_merge_badge_count", "+%1$d yhdistetty"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private const val PREF_UNIT_MERGE_MAP" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Insert merge map helpers right before PREF_UNIT_COMMUTE_KM
    anchor_pref = '    private const val PREF_UNIT_COMMUTE_KM = "unit_commute_km_json"'
    if anchor_pref not in text:
        print("  [VIRHE] PREF_UNIT_COMMUTE_KM-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(anchor_pref, MERGE_HELPERS + "\n" + anchor_pref, 1)

    # 2. Apply mergeMap in computeReport()
    old_compute_fallback = """        val homeUnitFallback = DemoModeHelper.resolveHomeUnitName(context).ifBlank {
            DemoModeHelper.str(context, R.string.yearly_unknown_unit)
        }"""
    new_compute_fallback = old_compute_fallback + "\n        val unitMergeMap = getUnitMergeMap(context)"
    if old_compute_fallback in text:
        text = text.replace(old_compute_fallback, new_compute_fallback, 1)

    old_unit_raw = "                    val unitRaw = sh.location.trim().ifBlank { homeUnitFallback }"
    new_unit_raw = "                    val unitRaw = resolveMergedUnit(sh.location.trim().ifBlank { homeUnitFallback }, unitMergeMap)"
    if old_unit_raw in text:
        text = text.replace(old_unit_raw, new_unit_raw, 1)

    # 3. Extend showUnitCommuteDialog signature & add merge/unmerge UI section
    old_dlg_sig = """    private fun showUnitCommuteDialog(
        context: Context,
        unitName: String,
        currentOneWayKm: Double?,
        onSaved: () -> Unit
    ) {"""
    new_dlg_sig = """    private fun showUnitCommuteDialog(
        context: Context,
        unitName: String,
        currentOneWayKm: Double?,
        otherUnitNames: List<String>,
        onSaved: () -> Unit
    ) {"""
    if old_dlg_sig not in text:
        print("  [VIRHE] showUnitCommuteDialog-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_dlg_sig, new_dlg_sig, 1)

    old_dlg_end = """        root.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        dlg.show()"""
    new_dlg_end = (
        "        root.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))\n"
        + DIALOG_MERGE_SECTION
        + "        dlg.show()"
    )
    if old_dlg_end not in text:
        print("  [VIRHE] dlg.show()-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_dlg_end, new_dlg_end, 1)

    # 4. Update unit row click & subtitle in bindReport() to pass otherUnitNames and trigger renderYear() on merge/unmerge
    old_click = """                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showUnitCommuteDialog(context, u.unitName, oneWayKm) {
                                bindReport(report)
                            }
                        }"""
    new_click = """                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            val otherUnits = report.units.map { it.unitName }.filter { it != u.unitName }
                            showUnitCommuteDialog(context, u.unitName, oneWayKm, otherUnits) {
                                renderYear()
                            }
                        }"""
    if old_click not in text:
        print("  [VIRHE] showUnitCommuteDialog-kutsuankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_click, new_click, 1)

    old_sub = """                    nameCol.addView(
                        TextView(context).apply {
                            text = if (oneWayKm != null) {
                                DemoModeHelper.str(
                                    context,
                                    R.string.yearly_commute_unit_sub_set,
                                    formatKm(oneWayKm, en)
                                )
                            } else {
                                DemoModeHelper.str(context, R.string.yearly_commute_unit_sub_add)
                            }
                            setTextColor(if (oneWayKm != null) accentColor else mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )"""
    new_sub = """                    val mergedCount = getMergedSourcesForTarget(context, u.unitName).size
                    val baseSub = if (oneWayKm != null) {
                        DemoModeHelper.str(
                            context,
                            R.string.yearly_commute_unit_sub_set,
                            formatKm(oneWayKm, en)
                        )
                    } else {
                        DemoModeHelper.str(context, R.string.yearly_commute_unit_sub_add)
                    }
                    val fullSub = if (mergedCount > 0) {
                        "$baseSub • ${DemoModeHelper.str(context, R.string.yearly_merge_badge_count, mergedCount)}"
                    } else {
                        baseSub
                    }
                    nameCol.addView(
                        TextView(context).apply {
                            text = fullSub
                            setTextColor(if (oneWayKm != null || mergedCount > 0) accentColor else mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )"""
    if old_sub in text:
        text = text.replace(old_sub, new_sub, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    if '"unit_merge_map_json"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    old_tail = '        "unit_commute_km_json"\n    )'
    new_tail = (
        '        "unit_commute_km_json",\n'
        '        "unit_merge_map_json"\n'
        '    )'
    )
    if old_tail in text:
        text = text.replace(old_tail, new_tail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    print("  [OK - jo sovellettu] SettingsBackupManager.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
