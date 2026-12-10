
#!/usr/bin/env python3
# Numeron Vuorovahti - Vuosi- ja työmatkakooste: Työmatkalaskuri (km) + Osastojen yhdistäminen (patch.py)
#
# Yhdistää molemmat ominaisuudet yhteen idempotenttiin patchiin:
# 1. YearlyReportHelper.kt:
#    - Toimipistekohtainen yhdensuuntainen työmatka (km) + KULJETUT TYÖMATKAT -osio (myös CSV/PDF).
#    - Osastojen yhdistäminen (`unit_merge_map_json`) ja yhdistämisen purku samasta toimipistedialogista.
# 2. SettingsBackupManager.kt:
#    - Lisää `unit_commute_km_json` ja `unit_merge_map_json` JSON-varmuuskopioon.
# 3. values/strings.xml & values-fi/strings.xml:
#    - Lisää/varmistaa kaikki lokalisoidut merkkijonot suomeksi ja englanniksi.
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


COMBINED_HELPERS = r'''    private const val PREF_UNIT_MERGE_MAP = "unit_merge_map_json"
    private const val PREF_UNIT_COMMUTE_KM = "unit_commute_km_json"

    private fun mergePrefKey(context: Context): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$PREF_UNIT_MERGE_MAP" else PREF_UNIT_MERGE_MAP

    private fun commutePrefKey(context: Context): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$PREF_UNIT_COMMUTE_KM" else PREF_UNIT_COMMUTE_KM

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

    fun getUnitCommuteKmMap(context: Context): Map<String, Double> {
        val raw = context.numeronPrefs().getString(commutePrefKey(context), "").orEmpty().trim()
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Double>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optDouble(k, 0.0)
                if (v > 0.0 && v.isFinite()) {
                    result[k] = v
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun setUnitCommuteKm(context: Context, unitName: String, oneWayKm: Double?) {
        val key = unitName.trim()
        if (key.isEmpty()) return
        val map = LinkedHashMap(getUnitCommuteKmMap(context))
        if (oneWayKm == null || oneWayKm <= 0.0 || !oneWayKm.isFinite()) {
            map.remove(key)
        } else {
            map[key] = oneWayKm
        }
        val obj = JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        val editor = context.numeronPrefs().edit()
        if (obj.length() == 0) {
            editor.remove(commutePrefKey(context))
        } else {
            editor.putString(commutePrefKey(context), obj.toString())
        }
        editor.apply()
    }

    private fun formatKm(km: Double, en: Boolean): String {
        val safe = if (km.isFinite() && km >= 0.0) km else 0.0
        val sep = if (en) "." else ","
        val isWhole = kotlin.math.abs(safe - kotlin.math.round(safe)) < 0.05
        val raw = if (isWhole) {
            String.format(Locale.US, "%,.0f", safe)
        } else {
            String.format(Locale.US, "%,.1f", safe)
        }
        return raw.replace(",", " ").replace(".", sep) + " km"
    }

    private fun showUnitCommuteDialog(
        context: Context,
        unitName: String,
        currentOneWayKm: Double?,
        otherUnitNames: List<String>,
        onSaved: () -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = unitName
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_commute_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(10))
            }
        )

        val editKm = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.yearly_commute_dialog_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (currentOneWayKm != null && currentOneWayKm > 0.0) {
                val sep = if (en) "." else ","
                val str = if (kotlin.math.abs(currentOneWayKm - kotlin.math.round(currentOneWayKm)) < 0.05) {
                    String.format(Locale.US, "%.0f", currentOneWayKm)
                } else {
                    String.format(Locale.US, "%.1f", currentOneWayKm).replace(".", sep)
                }
                setText(str)
                setSelection(str.length)
            }
        }
        root.addView(
            editKm,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(12) }
        )

        val dlg = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (currentOneWayKm != null && currentOneWayKm > 0.0) {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            val btnClear = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.day_note_delete)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, strokeHex = negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    setUnitCommuteKm(context, unitName, null)
                    dlg.dismiss()
                    onSaved()
                }
            }
            btnRow.addView(btnClear, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.day_note_save)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val parsed = ShiftDomainUtils.parsePositiveDecimal(editKm.text?.toString())
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_commute_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                setUnitCommuteKm(context, unitName, parsed)
                dlg.dismiss()
                onSaved()
            }
        }
        btnRow.addView(btnSave, LayoutParams(0, context.dp(42), 1f))
        root.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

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
        dlg.show()
    }
'''

UNITS_AND_COMMUTE_UI = r'''                val commuteMap = getUnitCommuteKmMap(context)
                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(8))
                }
                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                val unitSegments = report.units.mapIndexed { idx, u ->
                    UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size] to u.totalMinutes.toFloat()
                }
                unitsBox.addView(
                    StackedBarView(context, unitSegments),
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply { bottomMargin = dp(9) }
                )
                for ((idx, u) in report.units.withIndex()) {
                    val uColor = UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size]
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val uPct = Math.round((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f)
                    val oneWayKm = commuteMap[u.unitName]
                    val mergedCount = getMergedSourcesForTarget(context, u.unitName).size
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, altBg, 8f)
                        setPadding(dp(6), dp(5), dp(6), dp(5))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            val otherUnits = report.units.map { it.unitName }.filter { it != u.unitName }
                            showUnitCommuteDialog(context, u.unitName, oneWayKm, otherUnits) {
                                renderYear()
                            }
                        }
                    }
                    row.addView(
                        View(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(uColor)
                            }
                        },
                        LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
                    )
                    val nameCol = LinearLayout(context).apply { orientation = VERTICAL }
                    nameCol.addView(
                        TextView(context).apply {
                            text = u.unitName
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        }
                    )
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
                    )
                    row.addView(nameCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(
                        TextView(context).apply {
                            text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(
                        row,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                    )
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                val commuteEntries = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    val totalKm = u.workedDays * 2.0 * oneWay
                    Triple(u, oneWay, totalKm)
                }
                if (commuteEntries.isNotEmpty()) {
                    val grandTotalKm = commuteEntries.sumOf { it.third }
                    contentHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_commute_section_header)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                            setPadding(0, dp(2), 0, dp(6))
                        }
                    )
                    val commuteBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
                    for ((u, oneWay, totalKm) in commuteEntries) {
                        val cRow = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(2), 0, dp(2))
                        }
                        cRow.addView(
                            TextView(context).apply {
                                text = u.unitName
                                setTextColor(secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                        )
                        cRow.addView(
                            TextView(context).apply {
                                text = DemoModeHelper.str(
                                    context,
                                    R.string.yearly_commute_row_val,
                                    u.workedDays,
                                    formatKm(oneWay, en),
                                    formatKm(totalKm, en)
                                )
                                setTextColor(primaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setTypeface(typeface, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        commuteBox.addView(cRow)
                    }
                    val totalRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    totalRow.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_commute_total_label)
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    totalRow.addView(
                        TextView(context).apply {
                            text = formatKm(grandTotalKm, en)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    commuteBox.addView(totalRow)
                    contentHost.addView(commuteBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                }'''

EN_STRINGS = [
    ("yearly_commute_dialog_title", "ONE-WAY COMMUTE DISTANCE"),
    ("yearly_commute_dialog_sub", "Enter the one-way commute distance (km) to this unit. Total distance is calculated as worked days × 2 × one-way distance."),
    ("yearly_commute_dialog_hint", "E.g. 12.5"),
    ("yearly_commute_invalid", "Enter a valid positive distance (km)."),
    ("yearly_commute_unit_sub_add", "Tap to set one-way commute (km)…"),
    ("yearly_commute_unit_sub_set", "%1$s / way • tap to edit"),
    ("yearly_commute_section_header", "TRAVELED COMMUTES"),
    ("yearly_commute_row_val", "%1$d d × 2 × %2$s = %3$s"),
    ("yearly_commute_total_label", "Total commute distance"),
    ("yearly_csv_commute_header", "Unit;Worked days;One-way (km);Total (km)"),
    ("yearly_merge_included_label", "MERGED INTO THIS UNIT"),
    ("yearly_merge_unmerge_btn", "Unmerge ✕"),
    ("yearly_merge_into_label", "MERGE INTO ANOTHER UNIT"),
    ("yearly_merge_into_sub", "Combine shifts and commute days if this unit is at the same location:"),
    ("yearly_merge_target_row", "Merge into: %1$s"),
    ("yearly_merge_badge_count", "+%1$d merged"),
]

FI_STRINGS = [
    ("yearly_commute_dialog_title", "YHDENSUUNTAINEN TYÖMATKA"),
    ("yearly_commute_dialog_sub", "Syötä yhdensuuntainen työmatka (km) tähän toimipisteeseen. Kokonaismatka lasketaan kaavalla työpäivät × 2 × yhdensuuntainen matka."),
    ("yearly_commute_dialog_hint", "Esim. 12,5"),
    ("yearly_commute_invalid", "Syötä kelvollinen positiivinen matka (km)."),
    ("yearly_commute_unit_sub_add", "Lisää yhdensuuntainen työmatka (km)…"),
    ("yearly_commute_unit_sub_set", "%1$s / suunta • muokkaa"),
    ("yearly_commute_section_header", "KULJETUT TYÖMATKAT"),
    ("yearly_commute_row_val", "%1$d pv × 2 × %2$s = %3$s"),
    ("yearly_commute_total_label", "Työmatkat yhteensä"),
    ("yearly_csv_commute_header", "Toimipiste;Työpäivät;Yhdensuuntainen (km);Yhteensä (km)"),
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

    if "private const val PREF_UNIT_MERGE_MAP" in text and "private const val PREF_UNIT_COMMUTE_KM" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    for imp in [
        "android.text.InputType",
        "android.widget.EditText",
        "org.json.JSONObject",
        "java.util.Locale",
    ]:
        text = ensure_import(text, imp)

    # 1. Insert combined helpers before `private class DonutChartView(`
    anchor_helpers = "    private class DonutChartView("
    if anchor_helpers not in text:
        print("  [VIRHE] DonutChartView-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(anchor_helpers, COMBINED_HELPERS + "\n" + anchor_helpers, 1)

    # 2. Apply mergeMap in computeReport()
    old_compute_fallback = """        val homeUnitFallback = DemoModeHelper.resolveHomeUnitName(context).ifBlank {
            DemoModeHelper.str(context, R.string.yearly_unknown_unit)
        }"""
    if old_compute_fallback in text and "val unitMergeMap =" not in text:
        text = text.replace(
            old_compute_fallback,
            old_compute_fallback + "\n        val unitMergeMap = getUnitMergeMap(context)",
            1,
        )
    old_unit_raw = "                    val unitRaw = sh.location.trim().ifBlank { homeUnitFallback }"
    if old_unit_raw in text:
        text = text.replace(
            old_unit_raw,
            "                    val unitRaw = resolveMergedUnit(sh.location.trim().ifBlank { homeUnitFallback }, unitMergeMap)",
            1,
        )

    # 3. Replace unitsBox block with interactive clickable rows + Commute summary section
    old_units_ui = """                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(8))
                }
                val totalUnitMins = report.units.sumOf { it.totalMinutes }.coerceAtLeast(1)
                val unitSegments = report.units.mapIndexed { idx, u ->
                    UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size] to u.totalMinutes.toFloat()
                }
                unitsBox.addView(
                    StackedBarView(context, unitSegments),
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply { bottomMargin = dp(9) }
                )
                for ((idx, u) in report.units.withIndex()) {
                    val uColor = UNIT_CHART_PALETTE[idx % UNIT_CHART_PALETTE.size]
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val uPct = Math.round((u.totalMinutes.toFloat() / totalUnitMins.toFloat()) * 100f)
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(
                        View(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(uColor)
                            }
                        },
                        LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
                    )
                    row.addView(
                        TextView(context).apply {
                            text = u.unitName
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = "${DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)} ($uPct %)"
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(row)
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })"""

    if old_units_ui not in text:
        print("  [VIRHE] unitsBox-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(old_units_ui, UNITS_AND_COMMUTE_UI, 1)

    # 4. Include commute summary in CSV export
    old_csv_units_end = """                for (u in report.units) {
                    val hStr = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${u.shiftCount};$hStr")
                }"""
    if old_csv_units_end in text and "yearly_csv_commute_header" not in text:
        new_csv_units_end = old_csv_units_end + """
                val commuteMap = getUnitCommuteKmMap(appCtx)
                val commuteRows = report.units.mapNotNull { u ->
                    val oneWay = commuteMap[u.unitName] ?: return@mapNotNull null
                    Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                }
                if (commuteRows.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine(DemoModeHelper.str(appCtx, R.string.yearly_csv_commute_header))
                    for ((u, oneWay, totalKm) in commuteRows) {
                        sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${formatKm(oneWay, en)};${formatKm(totalKm, en)}")
                    }
                    val grandKm = commuteRows.sumOf { it.third }
                    sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label)};;;${formatKm(grandKm, en)}")
                }"""
        text = text.replace(old_csv_units_end, new_csv_units_end, 1)

    # 5. Include commute summary in PDF export
    old_pdf_units_end = """                    for (u in report.units) {
                        ensureSpace(18f)
                        val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                        canvas.drawText(u.unitName.take(42), margin, y, boldPaint)
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_unit_row_val, u.workedDays, uHours), 340f, y, bodyPaint)
                        y += 16f
                    }"""
    if old_pdf_units_end in text and "commuteMapPdf" not in text:
        new_pdf_units_end = old_pdf_units_end + """

                    val commuteMapPdf = getUnitCommuteKmMap(appCtx)
                    val commutePdfRows = report.units.mapNotNull { u ->
                        val oneWay = commuteMapPdf[u.unitName] ?: return@mapNotNull null
                        Triple(u, oneWay, u.workedDays * 2.0 * oneWay)
                    }
                    if (commutePdfRows.isNotEmpty()) {
                        y += 12f
                        ensureSpace(40f)
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_commute_section_header), margin, y, secPaint)
                        y += 16f
                        canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
                        for ((u, oneWay, totalKm) in commutePdfRows) {
                            ensureSpace(18f)
                            canvas.drawText(u.unitName.take(36), margin, y, bodyPaint)
                            canvas.drawText(
                                DemoModeHelper.str(appCtx, R.string.yearly_commute_row_val, u.workedDays, formatKm(oneWay, en), formatKm(totalKm, en)),
                                280f,
                                y,
                                boldPaint
                            )
                            y += 16f
                        }
                        ensureSpace(20f)
                        val grandKmPdf = commutePdfRows.sumOf { it.third }
                        canvas.drawText(DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label), margin, y, boldPaint)
                        canvas.drawText(formatKm(grandKmPdf, en), 280f, y, secPaint)
                        y += 16f
                    }"""
        text = text.replace(old_pdf_units_end, new_pdf_units_end, 1)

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

    if '"unit_commute_km_json"' in text and '"unit_merge_map_json"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    old_tail_1 = '        "allowance_salary_history_json"\n    )'
    old_tail_2 = '        "unit_commute_km_json"\n    )'
    if old_tail_1 in text:
        text = text.replace(
            old_tail_1,
            '        "allowance_salary_history_json",\n'
            '        "unit_commute_km_json",\n'
            '        "unit_merge_map_json"\n'
            '    )',
            1,
        )
    elif old_tail_2 in text:
        text = text.replace(
            old_tail_2,
            '        "unit_commute_km_json",\n'
            '        "unit_merge_map_json"\n'
            '    )',
            1,
        )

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
