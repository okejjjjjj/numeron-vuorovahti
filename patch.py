#!/usr/bin/env python3
# Numeron Vuorovahti - Päivälistan hillitty '+'-nappi: Muistiinpano tai Kertakorvaus (€) (patch.py)
#
# 1. DayNotesManager.kt:
#    - Lisää euromääräisten kertakorvausten (DayCompensation: amountEuros + label) atomisen
#      tallennuksen tiedostoon `vv_day_compensations.json` (vanha `vv_day_notes.json` säilyy
#      täysin ennallaan).
#    - Lisää ajanjakson korvausten summauksen sekä JSON-vienti/tuontimetodit.
# 2. NativeShiftsWeekListSheet.kt:
#    - Korvaa ison "+ Muistiinpano"-pillerin hillityllä pyöreällä "+"-napilla (28dp × 28dp).
#    - "+"-nappi avaa valintavalikon: Muistiinpano tai Kertakorvaus (€, esim. hälytysraha).
#    - Lisää korvauseditorin (summa €, selite + pikavalinnat Hälytysraha / Vuoronvaihto,
#      tallennus ja poisto) sekä vihreän korvauskortin päivän tietoihin.
# 3. NativeShiftsGridRenderer.kt:
#    - Lisää pienen vihreän merkkipisteen (#10B981) kalenteriruutuun päiville, joilla on korvaus.
# 4. ShiftSummaryCardsHelper.kt & NativeShiftsDialogs.kt:
#    - Näyttää jakson / kuukauden kertakorvaukset lisäkortissa ja laskee ne mukaan
#      euromääräiseen arvioon.
# 5. SettingsBackupManager.kt:
#    - Sisällyttää kertakorvaukset ("dayCompensations") JSON-varmuuskopioon ja palautukseen.
# 6. values/strings.xml & values-fi/strings.xml:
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


def write_new_file_if_changed(path: Path, content: str) -> bool:
    norm = content.replace("\r\n", "\n")
    if path.exists():
        cur = path.read_bytes().decode("utf-8").replace("\r\n", "\n")
        if cur == norm:
            print(f"  [OK - jo sovellettu] {path.name}")
            return False
    path.write_bytes(norm.encode("utf-8"))
    print(f"  [LUOTU/PÄIVITETTY] {path.name}")
    return True


DAY_NOTES_MANAGER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

data class DayCompensation(
    val amountEuros: Double,
    val label: String
)

/**
 * Paikalliset päivä- ja vuorokohtaiset muistiinpanot sekä euromääräiset kertakorvaukset
 * (esim. hälytysraha, vuoronvaihtokorvaus).
 * Tallennetaan atomisesti JSON-tiedostoihin sovelluksen sisäiseen tallennustilaan.
 */
object DayNotesManager {

    private const val FILE_NAME = "vv_day_notes.json"
    private const val COMP_FILE_NAME = "vv_day_compensations.json"
    private val lock = Any()
    private var loaded: Boolean = false
    private var compLoaded: Boolean = false
    private val notes = LinkedHashMap<LocalDate, String>()
    private val compensations = LinkedHashMap<LocalDate, DayCompensation>()

    @Volatile
    var version: Long = 0L
        private set

    private fun storageFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun compStorageFile(context: Context): File =
        File(context.applicationContext.filesDir, COMP_FILE_NAME)

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val file = storageFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val value = root.optString(key, "").trim()
                if (value.isNotEmpty()) {
                    notes[date] = value
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun ensureCompLoadedLocked(context: Context) {
        if (compLoaded) return
        compLoaded = true
        try {
            val file = compStorageFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val obj = root.optJSONObject(key) ?: continue
                val amount = obj.optDouble("amount", 0.0)
                val label = obj.optString("label", "").trim()
                if (amount > 0.0 && amount.isFinite()) {
                    compensations[date] = DayCompensation(amount, label)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLocked(context: Context) {
        try {
            val root = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    root.put(date.toString(), text.trim())
                }
            }
            ShiftDomainUtils.writeFileAtomically(storageFile(context), root.toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context) {
        try {
            val root = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    root.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label.trim())
                        }
                    )
                }
            }
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context), root.toString())
        } catch (_: Exception) {
        }
    }

    fun getNote(context: Context, date: LocalDate): String {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            notes[date].orEmpty()
        }
    }

    fun hasNote(context: Context, date: LocalDate): Boolean {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            !notes[date].isNullOrBlank()
        }
    }

    fun setNote(context: Context, date: LocalDate, rawText: String) {
        val cleaned = rawText.trim()
        synchronized(lock) {
            ensureLoadedLocked(context)
            val prev = notes[date].orEmpty()
            if (cleaned == prev) return
            if (cleaned.isEmpty()) {
                notes.remove(date)
            } else {
                notes[date] = cleaned
            }
            version++
            persistLocked(context)
        }
    }

    fun getNotesForYear(context: Context, year: Int): Map<LocalDate, String> {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            notes.filterKeys { it.year == year }.toSortedMap()
        }
    }

    fun exportNotesJson(context: Context): JSONObject {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            val obj = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    obj.put(date.toString(), text)
                }
            }
            obj
        }
    }

    fun importNotesJson(context: Context, obj: JSONObject?): Int {
        if (obj == null) return 0
        var imported = 0
        synchronized(lock) {
            ensureLoadedLocked(context)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val text = obj.optString(key, "").trim()
                if (text.isNotEmpty()) {
                    notes[date] = text
                    imported++
                }
            }
            if (imported > 0) {
                version++
                persistLocked(context)
            }
        }
        return imported
    }

    fun getCompensation(context: Context, date: LocalDate): DayCompensation? {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations[date]
        }
    }

    fun hasCompensation(context: Context, date: LocalDate): Boolean {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations[date] != null
        }
    }

    fun setCompensation(context: Context, date: LocalDate, amountEuros: Double, rawLabel: String) {
        val cleanedLabel = rawLabel.trim()
        synchronized(lock) {
            ensureCompLoadedLocked(context)
            val prev = compensations[date]
            if (amountEuros <= 0.0 || !amountEuros.isFinite()) {
                if (prev == null) return
                compensations.remove(date)
            } else {
                val next = DayCompensation(amountEuros, cleanedLabel)
                if (prev == next) return
                compensations[date] = next
            }
            version++
            persistCompLocked(context)
        }
    }

    fun clearCompensation(context: Context, date: LocalDate) {
        setCompensation(context, date, 0.0, "")
    }

    fun getCompensationsInRange(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate
    ): Map<LocalDate, DayCompensation> {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations.filterKeys { !it.isBefore(startDate) && !it.isAfter(endDate) }.toSortedMap()
        }
    }

    fun sumCompensationsInRange(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate
    ): Double {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            var total = 0.0
            for ((d, c) in compensations) {
                if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                    total += c.amountEuros
                }
            }
            total
        }
    }

    fun exportCompensationsJson(context: Context): JSONObject {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            val obj = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    obj.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label)
                        }
                    )
                }
            }
            obj
        }
    }

    fun importCompensationsJson(context: Context, obj: JSONObject?): Int {
        if (obj == null) return 0
        var imported = 0
        synchronized(lock) {
            ensureCompLoadedLocked(context)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val cObj = obj.optJSONObject(key) ?: continue
                val amount = cObj.optDouble("amount", 0.0)
                val label = cObj.optString("label", "").trim()
                if (amount > 0.0 && amount.isFinite()) {
                    compensations[date] = DayCompensation(amount, label)
                    imported++
                }
            }
            if (imported > 0) {
                version++
                persistCompLocked(context)
            }
        }
        return imported
    }
}
'''

WEEK_LIST_HEADER_BLOCK = r'''            val existingPersonalNote = DayNotesManager.getNote(context, entry.date)
            val existingCompensation = DayNotesManager.getCompensation(context, entry.date)

            fun openNoteEditorDialog() {
                val noteRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(6), dp(20), dp(10))
                }
                noteRoot.addView(
                    TextView(context).apply {
                        text = "${DemoModeHelper.str(context, R.string.day_note_dialog_title)} • ${entry.date.format(FMT_DATE_PADDED)}"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                val noteEdit = EditText(context).apply {
                    setText(existingPersonalNote)
                    hint = DemoModeHelper.str(context, R.string.day_note_hint)
                    setTextColor(primaryColor)
                    setHintTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    minLines = 3
                    maxLines = 6
                    gravity = Gravity.TOP or Gravity.START
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                noteRoot.addView(noteEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
                val noteDialog = UiStyleHelper.createBottomSheetDialog(context, noteRoot)
                val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                if (existingPersonalNote.isNotEmpty()) {
                    val btnDel = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_delete)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeColors(context).third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.negativeColors(context).first, 10f, strokeHex = UiStyleHelper.negativeColors(context).second)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            DayNotesManager.setNote(context, entry.date, "")
                            noteDialog.dismiss()
                            renderCalendarGridIfChanged()
                            renderEntries(entries, entry.date, cachedUserRequests)
                        }
                    }
                    btnRow.addView(btnDel, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                }
                val btnSave = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.day_note_save)
                    isAllCaps = false
                    setTextColor(android.graphics.Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        DayNotesManager.setNote(context, entry.date, noteEdit.text?.toString().orEmpty())
                        noteDialog.dismiss()
                        renderCalendarGridIfChanged()
                        renderEntries(entries, entry.date, cachedUserRequests)
                    }
                }
                btnRow.addView(btnSave, LayoutParams(0, dp(42), 1f))
                noteRoot.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                noteDialog.show()
            }

            fun openCompensationEditorDialog() {
                val enComp = DemoModeHelper.isEnglish(context)
                val compRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(6), dp(20), dp(10))
                }
                compRoot.addView(
                    TextView(context).apply {
                        text = "${DemoModeHelper.str(context, R.string.day_comp_dialog_title)} • ${entry.date.format(FMT_DATE_PADDED)}"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(4))
                    }
                )
                compRoot.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_comp_dialog_sub)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                compRoot.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_comp_amount_label)
                        setTextColor(softColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, 0, 0, dp(4))
                    }
                )
                val amountEdit = EditText(context).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    hint = "130"
                    setTextColor(primaryColor)
                    setHintTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    if (existingCompensation != null) {
                        val sep = if (enComp) "." else ","
                        setText(String.format(java.util.Locale.US, "%.2f", existingCompensation.amountEuros).replace(".", sep))
                    }
                }
                compRoot.addView(amountEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

                compRoot.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_comp_label_field)
                        setTextColor(softColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, 0, 0, dp(4))
                    }
                )
                val labelEdit = EditText(context).apply {
                    setText(existingCompensation?.label.orEmpty())
                    hint = DemoModeHelper.str(context, R.string.day_comp_label_hint)
                    setTextColor(primaryColor)
                    setHintTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                compRoot.addView(labelEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })

                val presetsRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    setPadding(0, 0, 0, dp(12))
                }
                val presetLabels = listOf(
                    DemoModeHelper.str(context, R.string.day_comp_preset_callout),
                    DemoModeHelper.str(context, R.string.day_comp_preset_swap)
                )
                for (preset in presetLabels) {
                    val pChip = TextView(context).apply {
                        text = preset
                        setTextColor(softColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            labelEdit.setText(preset)
                            labelEdit.setSelection(preset.length)
                        }
                    }
                    presetsRow.addView(pChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
                }
                compRoot.addView(presetsRow)

                val compDialog = UiStyleHelper.createBottomSheetDialog(context, compRoot)
                val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                if (existingCompensation != null) {
                    val btnDel = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_delete)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeColors(context).third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.negativeColors(context).first, 10f, strokeHex = UiStyleHelper.negativeColors(context).second)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            DayNotesManager.clearCompensation(context, entry.date)
                            compDialog.dismiss()
                            renderCalendarGridIfChanged()
                            renderEntries(entries, entry.date, cachedUserRequests)
                        }
                    }
                    btnRow.addView(btnDel, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                }
                val btnSave = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.day_note_save)
                    isAllCaps = false
                    setTextColor(android.graphics.Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val parsed = amountEdit.text?.toString().orEmpty().trim().replace(" ", "").replace(",", ".").toDoubleOrNull()
                        if (parsed == null || parsed <= 0.0) {
                            Toast.makeText(context, DemoModeHelper.str(context, R.string.day_comp_invalid_amount), Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        DayNotesManager.setCompensation(context, entry.date, parsed, labelEdit.text?.toString().orEmpty())
                        compDialog.dismiss()
                        renderCalendarGridIfChanged()
                        renderEntries(entries, entry.date, cachedUserRequests)
                    }
                }
                btnRow.addView(btnSave, LayoutParams(0, dp(42), 1f))
                compRoot.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                compDialog.show()
            }

            fun openDayAddChooserDialog() {
                val chooserRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(6), dp(20), dp(10))
                }
                chooserRoot.addView(
                    TextView(context).apply {
                        text = "${DemoModeHelper.str(context, R.string.day_add_menu_title)} • ${entry.date.format(FMT_DATE_PADDED)}"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                val chooserDialog = UiStyleHelper.createBottomSheetDialog(context, chooserRoot)

                fun addChoiceRow(title: String, sub: String, badgeColorHex: String, onPick: () -> Unit) {
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            chooserDialog.dismiss()
                            onPick()
                        }
                    }
                    val dot = View(context).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(UiStyleHelper.parseColorCached(badgeColorHex))
                        }
                    }
                    row.addView(dot, LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(12) })
                    val textCol = LinearLayout(context).apply { orientation = VERTICAL }
                    textCol.addView(
                        TextView(context).apply {
                            text = title
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                        }
                    )
                    textCol.addView(
                        TextView(context).apply {
                            text = sub
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dp(2), 0, 0)
                        }
                    )
                    row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    chooserRoot.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                }

                addChoiceRow(
                    title = DemoModeHelper.str(
                        context,
                        if (existingPersonalNote.isNotEmpty()) R.string.day_add_opt_note_edit else R.string.day_add_opt_note
                    ),
                    sub = DemoModeHelper.str(context, R.string.day_add_opt_note_sub),
                    badgeColorHex = "#F59E0B"
                ) { openNoteEditorDialog() }

                addChoiceRow(
                    title = DemoModeHelper.str(
                        context,
                        if (existingCompensation != null) R.string.day_add_opt_comp_edit else R.string.day_add_opt_comp
                    ),
                    sub = DemoModeHelper.str(context, R.string.day_add_opt_comp_sub),
                    badgeColorHex = "#10B981"
                ) { openCompensationEditorDialog() }

                chooserDialog.show()
            }

            val hasDayExtra = existingPersonalNote.isNotEmpty() || existingCompensation != null
            val addExtraBtn = TextView(context).apply {
                text = "+"
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(if (hasDayExtra) accentColor else mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                alpha = if (hasDayExtra) 0.95f else 0.72f
                contentDescription = DemoModeHelper.str(context, R.string.day_add_menu_title)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    openDayAddChooserDialog()
                }
            }
            dayHeaderRow.addView(
                addExtraBtn,
                LayoutParams(dp(28), dp(28)).apply {
                    marginStart = dp(6)
                }
            )
'''

WEEK_LIST_CARD_DISPLAY_BLOCK = r'''            if (existingPersonalNote.isNotEmpty()) {
                dayHasContent = true
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_prefix, existingPersonalNote)
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, wBg, 8f, strokeHex = wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            openNoteEditorDialog()
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (existingCompensation != null) {
                dayHasContent = true
                val enComp = DemoModeHelper.isEnglish(context)
                val (pBg, pBd, pFg) = UiStyleHelper.positiveColors(context)
                val amountStr = "+${ShiftAllowanceHelper.formatEuros(existingCompensation.amountEuros, enComp)}"
                val compText = if (existingCompensation.label.isNotEmpty()) {
                    "$amountStr • ${existingCompensation.label}"
                } else {
                    DemoModeHelper.str(context, R.string.day_comp_card_prefix, amountStr)
                }
                dayCard.addView(
                    TextView(context).apply {
                        text = compText
                        setTextColor(UiStyleHelper.parseColorCached(pFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, pBg, 8f, strokeHex = pBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            openCompensationEditorDialog()
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (existingPersonalNote.isEmpty() && existingCompensation == null && entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {'''

EN_STRINGS = [
    ("day_add_menu_title", "ADD TO DAY"),
    ("day_add_opt_note", "Personal note"),
    ("day_add_opt_note_edit", "Edit personal note"),
    ("day_add_opt_note_sub", "Free text memo for this day or shift"),
    ("day_add_opt_comp", "One-time compensation (€)"),
    ("day_add_opt_comp_edit", "Edit compensation (€)"),
    ("day_add_opt_comp_sub", "E.g. call-out bonus, shift swap bonus"),
    ("day_comp_dialog_title", "ONE-TIME COMPENSATION"),
    ("day_comp_dialog_sub", "Add a euro-denominated one-time compensation for this day (e.g. call-out bonus)."),
    ("day_comp_amount_label", "Amount (€)"),
    ("day_comp_label_field", "Description (optional)"),
    ("day_comp_label_hint", "E.g. Call-out bonus, shift swap…"),
    ("day_comp_preset_callout", "Call-out bonus"),
    ("day_comp_preset_swap", "Shift swap"),
    ("day_comp_invalid_amount", "Enter a valid positive euro amount."),
    ("day_comp_card_prefix", "Compensation: %1$s"),
    ("allowance_extra_comp_row", "One-time compensations (%1$d)"),
]

FI_STRINGS = [
    ("day_add_menu_title", "LISÄÄ PÄIVÄLLE"),
    ("day_add_opt_note", "Muistiinpano"),
    ("day_add_opt_note_edit", "Muokkaa muistiinpanoa"),
    ("day_add_opt_note_sub", "Vapaamuotoinen teksti päivälle tai vuorolle"),
    ("day_add_opt_comp", "Kertakorvaus (€)"),
    ("day_add_opt_comp_edit", "Muokkaa kertakorvausta (€)"),
    ("day_add_opt_comp_sub", "Esim. hälytysraha, vuoronvaihtokorvaus"),
    ("day_comp_dialog_title", "KERTAKORVAUS"),
    ("day_comp_dialog_sub", "Lisää päivälle euromääräinen kertakorvaus (esim. hälytysraha)."),
    ("day_comp_amount_label", "Summa (€)"),
    ("day_comp_label_field", "Selite (valinnainen)"),
    ("day_comp_label_hint", "Esim. Hälytysraha, vuoronvaihto…"),
    ("day_comp_preset_callout", "Hälytysraha"),
    ("day_comp_preset_swap", "Vuoronvaihto"),
    ("day_comp_invalid_amount", "Syötä kelvollinen positiivinen euromäärä."),
    ("day_comp_card_prefix", "Korvaus: %1$s"),
    ("allowance_extra_comp_row", "Kertakorvaukset (%1$d kpl)"),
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


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun openDayAddChooserDialog()" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    start_m = "            val existingPersonalNote = DayNotesManager.getNote(context, entry.date)"
    end_m = """            if ((DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()) &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {"""

    s_idx = text.find(start_m)
    e_idx = text.find(end_m)
    if s_idx >= 0 and e_idx > s_idx:
        text = text[:s_idx] + WEEK_LIST_HEADER_BLOCK + "\n" + text[e_idx:]
    else:
        print("  [VIRHE] noteChip-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False

    disp_start = "\n            if (existingPersonalNote.isNotEmpty()) {\n                dayHasContent = true"
    disp_end = "            if (existingPersonalNote.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {"
    ds_idx = text.find(disp_start)
    de_idx = text.find(disp_end)
    if ds_idx >= 0 and de_idx > ds_idx:
        text = text[: ds_idx + 1] + WEEK_LIST_CARD_DISPLAY_BLOCK + text[de_idx + len(disp_end) :]
    else:
        print("  [VIRHE] noteDisplay-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "DayNotesManager.hasCompensation(" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    anchor = """            if (DayNotesManager.hasNote(context, date)) {
                val noteDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached("#F59E0B"))
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    noteDot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }"""

    addition = anchor + """

            if (DayNotesManager.hasCompensation(context, date)) {
                val compDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached("#10B981"))
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    compDot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }"""

    if anchor in text:
        text = text.replace(anchor, addition, 1)
    else:
        print("  [VIRHE] noteDot-ankkuria ei löytynyt: NativeShiftsGridRenderer.kt")
        return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "rangeStart: LocalDate? = null" in text and "DayNotesManager.getCompensationsInRange(" in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    old_sig = """    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now()
    ): LinearLayout {"""
    new_sig = """    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now(),
        rangeStart: LocalDate? = null,
        rangeEnd: LocalDate? = null
    ): LinearLayout {"""
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    old_euro_line = "            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(context, summary, referenceDate)"
    new_euro_line = """            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(context, summary, referenceDate)
            val rangeComps = if (rangeStart != null && rangeEnd != null) {
                DayNotesManager.getCompensationsInRange(context, rangeStart, rangeEnd)
            } else {
                emptyMap()
            }
            val extraCompTotal = rangeComps.values.sumOf { it.amountEuros }"""
    if old_euro_line in text and "val extraCompTotal =" not in text:
        text = text.replace(old_euro_line, new_euro_line, 1)

    old_sun_row = '            addRow(DemoModeHelper.str(context, R.string.ui_3faf5537), summary.sundayMinutes, "#F87171", euroEst?.sundayEuros)'
    new_sun_row = old_sun_row + """

            if (extraCompTotal > 0.0) {
                shownRows++
                val compRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
                }
                val compDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached("#10B981"))
                    }
                }
                compRow.addView(
                    compDot,
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                compRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_extra_comp_row, rangeComps.size)
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                compRow.addView(
                    TextView(context).apply {
                        text = "+${ShiftAllowanceHelper.formatEuros(extraCompTotal, en)}"
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(compRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }"""
    if old_sun_row in text and "allowance_extra_comp_row" not in text:
        text = text.replace(old_sun_row, new_sun_row, 1)

    old_total_allow = '                    "+${ShiftAllowanceHelper.formatEuros(euroEst.totalAllowanceEuros, en)}",'
    new_total_allow = '                    "+${ShiftAllowanceHelper.formatEuros(euroEst.totalAllowanceEuros + extraCompTotal, en)}",'
    if old_total_allow in text:
        text = text.replace(old_total_allow, new_total_allow, 1)

    old_gross = "                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros, en),"
    new_gross = "                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros + extraCompTotal, en),"
    if old_gross in text:
        text = text.replace(old_gross, new_gross, 1)

    old_month_call = "                buildAllowanceCardView(context, summary, referenceDate = rangeEnd),"
    new_month_call = "                buildAllowanceCardView(context, summary, referenceDate = rangeEnd, rangeStart = rangeStart, rangeEnd = rangeEnd),"
    if old_month_call in text:
        text = text.replace(old_month_call, new_month_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_call = "        val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, referenceDate = periodEnd)"
    new_call = "        val allowBox = ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, referenceDate = periodEnd, rangeStart = periodStart, rangeEnd = periodEnd)"
    if old_call in text:
        text = text.replace(old_call, new_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    if '"dayCompensations"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    old_exp = '            put("dayNotes", DayNotesManager.exportNotesJson(context))'
    new_exp = (
        '            put("dayNotes", DayNotesManager.exportNotesJson(context))\n'
        '            put("dayCompensations", DayNotesManager.exportCompensationsJson(context))'
    )
    if old_exp in text:
        text = text.replace(old_exp, new_exp, 1)

    old_imp = '            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes"))'
    new_imp = (
        '            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes")) +\n'
        '                DayNotesManager.importCompensationsJson(context, root.optJSONObject("dayCompensations"))'
    )
    if old_imp in text:
        text = text.replace(old_imp, new_imp, 1)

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

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if write_new_file_if_changed(pkg / "DayNotesManager.kt", DAY_NOTES_MANAGER_KT):
        changed += 1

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

    for fname, fn in [
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    if patch_settings_backup_manager(pkg / "SettingsBackupManager.kt"):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
