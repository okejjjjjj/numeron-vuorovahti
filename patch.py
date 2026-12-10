#!/usr/bin/env python3
# Numeron Vuorovahti - Optimointi Osa 3/3: Koodin kevennys, core-ktx, extensionit, importit & DayExtrasDialogs (patch.py)
#
# 1. DayExtrasDialogs.kt (uusi tiedosto) & NativeShiftsWeekListSheet.kt:
#    - Erottaa päiväkohtaiset muistiinpano- ja kertakorvausdialogit omaan `DayExtrasDialogs.kt`-tiedostoon
#      (~300 riviä pois viikkolistatiedostosta ja poistaa 21 per-päivä-sulkeuman luonnin silmukassa).
#    - Poistaa tarpeettomaksi jäävän `EditText`-importin viikkolistasta.
# 2. UiStyleHelper.kt & ShiftDomainUtils.kt:
#    - Lisää sisäiset extensionit: `Context.dp(Int)`, `View.dp(Int)` ja `Context.numeronPrefs()`.
# 3. core-ktx `TextWatcher` & `AnimatorListenerAdapter` -siivous:
#    - Korvaa kaikki 6 `object : TextWatcher` -lohkoa `doAfterTextChanged` / `doOnTextChanged` -kutsuilla
#      (NativeRequestsView, NativeStampView, SettingsCalendarTabBuilder, SettingsConnectionTabBuilder, UiStyleHelper).
#    - Korvaa kaikki 5 `AnimatorListenerAdapter`-lohkoa `androidx.core.animation.addListener(onCancel = ..., onEnd = ...)`-
#      kutsuilla (NativeShiftsSearchSheet, NativeStampFormSheet, NativeStampView, SettingsDialogComponents).
#    - Poistaa turhiksi jääneet `Editable`, `TextWatcher`, `Animator` ja `AnimatorListenerAdapter` -importit.
# 4. Paikallisten `dp()`-kääreiden ja `PREFS_NAME`-aliasten siivous:
#    - Poistaa turhat `dp()`-metodit/paikallisfunktiot (MainActivity, QuickStampActivity, NativeRequestsView,
#      NativeShiftsView, NativeStampView) ja korvaa `YearlyReportHelper.kt`:n käsinlasketun `density`-kaavan
#      `context.dp(v)`-kutsulla.
#    - Poistaa kaikki 25 paikallista `private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME` -aliasta,
#      korvaa `getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)`-kutsut `numeronPrefs()`-kutsulla
#      ja poistaa tarpeettomaksi jäävät `android.content.Context`-importit.
# 5. Täysien pakettipolkujen (FQN) siirto importteihin:
#    - Siivoaa sisäiset FQN-viittaukset (DemoModeHelper, FinnishMunicipalities, NativeShiftsDialogs,
#      NativeShiftsGridRenderer, NativeShiftsSearchSheet, QuickStampGreetingHelper, ShiftDomainUtils,
#      ShiftReminderReceiver, ShiftSummaryCardsHelper).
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    pkg_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
        elif pkg_idx < 0 and line.startswith("package "):
            pkg_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    if pkg_idx >= 0:
        lines = lines[: pkg_idx + 1] + ["", f"import {imp}"] + lines[pkg_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def remove_import(text: str, imp: str) -> str:
    return text.replace(f"import {imp}\n", "")


def remove_import_if_unused(text: str, imp: str) -> str:
    line = f"import {imp}\n"
    if line not in text:
        return text
    sym = imp.split(".")[-1]
    body = "\n".join(l for l in text.splitlines() if not l.startswith("import "))
    if not re.search(rf"\b{re.escape(sym)}\b", body):
        return text.replace(line, "")
    return text


DAY_EXTRAS_DIALOGS_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.util.Locale

/**
 * Päiväkohtaisten muistiinpanojen ja euromääräisten kertakorvausten (esim. hälytysraha)
 * valinta- ja muokkausdialogit (erotettu NativeShiftsWeekListSheet.kt-tiedostosta).
 */
internal object DayExtrasDialogs {

    fun showAddChooserDialog(
        context: Context,
        date: LocalDate,
        onChanged: () -> Unit
    ) {
        val existingNote = DayNotesManager.getNote(context, date)
        val existingComp = DayNotesManager.getCompensation(context, date)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val altBg = UiStyleHelper.cardAltHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val chooserRoot = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        chooserRoot.addView(
            TextView(context).apply {
                text = "${DemoModeHelper.str(context, R.string.day_add_menu_title)} • ${date.format(ShiftDomainUtils.FMT_DATE_PADDED)}"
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
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(UiStyleHelper.parseColorCached(badgeColorHex))
                }
            }
            row.addView(dot, LayoutParams(context.dp(9), context.dp(9)).apply { marginEnd = context.dp(12) })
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
            chooserRoot.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
        }

        addChoiceRow(
            title = DemoModeHelper.str(
                context,
                if (existingNote.isNotEmpty()) R.string.day_add_opt_note_edit else R.string.day_add_opt_note
            ),
            sub = DemoModeHelper.str(context, R.string.day_add_opt_note_sub),
            badgeColorHex = "#F59E0B"
        ) { showNoteEditorDialog(context, date, onChanged) }

        addChoiceRow(
            title = DemoModeHelper.str(
                context,
                if (existingComp != null) R.string.day_add_opt_comp_edit else R.string.day_add_opt_comp
            ),
            sub = DemoModeHelper.str(context, R.string.day_add_opt_comp_sub),
            badgeColorHex = "#10B981"
        ) { showCompensationEditorDialog(context, date, onChanged) }

        chooserDialog.show()
    }

    fun showNoteEditorDialog(
        context: Context,
        date: LocalDate,
        onChanged: () -> Unit
    ) {
        val existingNote = DayNotesManager.getNote(context, date)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val altBg = UiStyleHelper.cardAltHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val noteRoot = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        noteRoot.addView(
            TextView(context).apply {
                text = "${DemoModeHelper.str(context, R.string.day_note_dialog_title)} • ${date.format(ShiftDomainUtils.FMT_DATE_PADDED)}"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(10))
            }
        )
        val noteEdit = EditText(context).apply {
            setText(existingNote)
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
        noteRoot.addView(noteEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(12) })
        val noteDialog = UiStyleHelper.createBottomSheetDialog(context, noteRoot)
        val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (existingNote.isNotEmpty()) {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            val btnDel = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.day_note_delete)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, strokeHex = negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DayNotesManager.setNote(context, date, "")
                    noteDialog.dismiss()
                    onChanged()
                }
            }
            btnRow.addView(btnDel, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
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
                DayNotesManager.setNote(context, date, noteEdit.text?.toString().orEmpty())
                noteDialog.dismiss()
                onChanged()
            }
        }
        btnRow.addView(btnSave, LayoutParams(0, context.dp(42), 1f))
        noteRoot.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        noteDialog.show()
    }

    fun showCompensationEditorDialog(
        context: Context,
        date: LocalDate,
        onChanged: () -> Unit
    ) {
        val existingComp = DayNotesManager.getCompensation(context, date)
        val en = DemoModeHelper.isEnglish(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val softColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val compRoot = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        compRoot.addView(
            TextView(context).apply {
                text = "${DemoModeHelper.str(context, R.string.day_comp_dialog_title)} • ${date.format(ShiftDomainUtils.FMT_DATE_PADDED)}"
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
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "130"
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (existingComp != null) {
                val sep = if (en) "." else ","
                setText(String.format(Locale.US, "%.2f", existingComp.amountEuros).replace(".", sep))
            }
        }
        compRoot.addView(amountEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })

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
            setText(existingComp?.label.orEmpty())
            hint = DemoModeHelper.str(context, R.string.day_comp_label_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        compRoot.addView(labelEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })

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
            presetsRow.addView(pChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(6) })
        }
        compRoot.addView(presetsRow)

        val compDialog = UiStyleHelper.createBottomSheetDialog(context, compRoot)
        val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (existingComp != null) {
            val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
            val btnDel = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.day_note_delete)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, strokeHex = negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DayNotesManager.clearCompensation(context, date)
                    compDialog.dismiss()
                    onChanged()
                }
            }
            btnRow.addView(btnDel, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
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
                val parsed = ShiftDomainUtils.parsePositiveDecimal(amountEdit.text?.toString())
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.day_comp_invalid_amount), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                DayNotesManager.setCompensation(context, date, parsed, labelEdit.text?.toString().orEmpty())
                compDialog.dismiss()
                onChanged()
            }
        }
        btnRow.addView(btnSave, LayoutParams(0, context.dp(42), 1f))
        compRoot.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        compDialog.show()
    }
}
'''


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_tw = """        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                update(s?.length ?: 0)
            }
        })"""
    new_tw = """        editText.doAfterTextChanged { s ->
            update(s?.length ?: 0)
        }"""
    if old_tw in text:
        text = text.replace(old_tw, new_tw, 1)
        text = ensure_import(text, "androidx.core.widget.doAfterTextChanged")
        text = remove_import(text, "android.text.Editable")
        text = remove_import(text, "android.text.TextWatcher")

    if "internal fun Context.dp(value: Int): Int" not in text:
        text = text.rstrip() + (
            "\n\ninternal fun Context.dp(value: Int): Int = UiStyleHelper.dp(this, value)\n\n"
            "internal fun View.dp(value: Int): Int = UiStyleHelper.dp(context, value)\n"
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "java.time.YearMonth.now()" in text:
        text = ensure_import(text, "java.time.YearMonth")
        text = text.replace("java.time.YearMonth.now()", "YearMonth.now()")

    if "internal fun Context.numeronPrefs(): SharedPreferences" not in text:
        text = ensure_import(text, "android.content.SharedPreferences")
        text = text.rstrip() + (
            "\n\ninternal fun Context.numeronPrefs(): SharedPreferences =\n"
            "    getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)\n"
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "DayExtrasDialogs.showAddChooserDialog(" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    s_idx = text.find("            fun openNoteEditorDialog() {")
    e_idx = text.find("            val hasDayExtra = existingPersonalNote.isNotEmpty() || existingCompensation != null")
    if s_idx >= 0 and e_idx > s_idx:
        text = text[:s_idx] + text[e_idx:]

    text = text.replace(
        "                    openDayAddChooserDialog()",
        """                    DayExtrasDialogs.showAddChooserDialog(context, entry.date) {
                        renderCalendarGridIfChanged()
                        renderEntries(entries, entry.date, cachedUserRequests)
                    }""",
        1,
    )
    text = text.replace(
        "                            openNoteEditorDialog()",
        """                            DayExtrasDialogs.showNoteEditorDialog(context, entry.date) {
                                renderCalendarGridIfChanged()
                                renderEntries(entries, entry.date, cachedUserRequests)
                            }""",
        1,
    )
    text = text.replace(
        "                            openCompensationEditorDialog()",
        """                            DayExtrasDialogs.showCompensationEditorDialog(context, entry.date) {
                                renderCalendarGridIfChanged()
                                renderEntries(entries, entry.date, cachedUserRequests)
                            }""",
        1,
    )
    text = remove_import(text, "android.widget.EditText")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_ktx_and_fqns(pkg: Path) -> int:
    changed = 0

    def edit_file(fname: str, transform) -> None:
        nonlocal changed
        p = pkg / fname
        if not p.exists():
            return
        text, nl = read_text_keep_nl(p)
        new_text = transform(text)
        if new_text != text:
            write_text_keep_nl(p, new_text, nl)
            print(f"  [PÄIVITETTY] {fname}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")

    def tf_requests_view(t: str) -> str:
        old = """        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                notifyFiltersChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })"""
        new = """        editSearch.doOnTextChanged { s, _, _, _ ->
            searchQuery = s?.toString().orEmpty()
            notifyFiltersChanged()
        }"""
        if old in t:
            t = t.replace(old, new, 1)
            t = ensure_import(t, "androidx.core.widget.doOnTextChanged")
            t = remove_import(t, "android.text.Editable")
            t = remove_import(t, "android.text.TextWatcher")
        t = t.replace("\n    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)\n}", "\n}")
        return t

    edit_file("NativeRequestsView.kt", tf_requests_view)

    def tf_stamp_view(t: str) -> str:
        old_tw = """            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateOptionsToggleText()
                }
            })"""
        new_tw = """            doAfterTextChanged {
                updateOptionsToggleText()
            }"""
        if old_tw in t:
            t = t.replace(old_tw, new_tw, 1)
            t = ensure_import(t, "androidx.core.widget.doAfterTextChanged")
            t = remove_import(t, "android.text.Editable")
            t = remove_import(t, "android.text.TextWatcher")

        old_an = """                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.setTextColor(textColor)
                            btnPunch.background = finalDrawable
                        }
                    }
                })"""
        new_an = """                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.setTextColor(textColor)
                            btnPunch.background = finalDrawable
                        }
                    }
                )"""
        if old_an in t:
            t = t.replace(old_an, new_an, 1)
            t = ensure_import(t, "androidx.core.animation.addListener")
            t = remove_import(t, "android.animation.Animator")
            t = remove_import(t, "android.animation.AnimatorListenerAdapter")

        t = t.replace("\n    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)\n}", "\n}")
        return t

    edit_file("NativeStampView.kt", tf_stamp_view)

    def tf_cal_tab(t: str) -> str:
        old1 = """        editUserTag.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUserTagPreview()
            }
        })"""
        new1 = """        editUserTag.doAfterTextChanged {
            updateUserTagPreview()
        }"""
        old2 = """        editHomeUnit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateHomeUnitWarn()
                refreshHomeUnitChipsState()
            }
        })"""
        new2 = """        editHomeUnit.doAfterTextChanged {
            updateHomeUnitWarn()
            refreshHomeUnitChipsState()
        }"""
        if old1 in t or old2 in t:
            t = t.replace(old1, new1, 1).replace(old2, new2, 1)
            t = ensure_import(t, "androidx.core.widget.doAfterTextChanged")
            t = remove_import(t, "android.text.Editable")
            t = remove_import(t, "android.text.TextWatcher")
        return t

    edit_file("SettingsCalendarTabBuilder.kt", tf_cal_tab)

    def tf_conn_tab(t: str) -> str:
        old = """        editOrg.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateOrgPreview()
            }
        })"""
        new = """        editOrg.doAfterTextChanged {
            updateOrgPreview()
        }"""
        if old in t:
            t = t.replace(old, new, 1)
            t = ensure_import(t, "androidx.core.widget.doAfterTextChanged")
            t = remove_import(t, "android.text.Editable")
            t = remove_import(t, "android.text.TextWatcher")
        return t

    edit_file("SettingsConnectionTabBuilder.kt", tf_conn_tab)

    def tf_search_sheet(t: str) -> str:
        old = """                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationCancel(animation: android.animation.Animator) {
                                animCancelled = true
                            }
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                if (!animCancelled) {
                                    resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                        height = LayoutParams.WRAP_CONTENT
                                    }
                                    resultsScroll.requestLayout()
                                }
                            }
                        })"""
        new = """                        addListener(
                            onCancel = { animCancelled = true },
                            onEnd = {
                                if (!animCancelled) {
                                    resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                        height = LayoutParams.WRAP_CONTENT
                                    }
                                    resultsScroll.requestLayout()
                                }
                            }
                        )"""
        if old in t:
            t = t.replace(old, new, 1)
            t = ensure_import(t, "androidx.core.animation.addListener")
        if "java.util.Locale.US" in t:
            t = ensure_import(t, "java.util.Locale")
            t = t.replace("java.util.Locale.US", "Locale.US")
        return t

    edit_file("NativeShiftsSearchSheet.kt", tf_search_sheet)

    def tf_stamp_form(t: str) -> str:
        old = """                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            dirAccentAnimator = null
                            if (!cancelled) {
                                stampTitleTv.setTextColor(targetTitleCol)
                                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                                btnSaveSheet.background = finalSaveBg
                            }
                        }
                    })"""
        new = """                    addListener(
                        onCancel = { cancelled = true },
                        onEnd = {
                            dirAccentAnimator = null
                            if (!cancelled) {
                                stampTitleTv.setTextColor(targetTitleCol)
                                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                                btnSaveSheet.background = finalSaveBg
                            }
                        }
                    )"""
        if old in t:
            t = t.replace(old, new, 1)
            t = ensure_import(t, "androidx.core.animation.addListener")
            t = remove_import(t, "android.animation.Animator")
            t = remove_import(t, "android.animation.AnimatorListenerAdapter")
        return t

    edit_file("NativeStampFormSheet.kt", tf_stamp_form)

    def tf_settings_comp(t: str) -> str:
        old1 = """                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })"""
        new1 = """                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                )"""
        old2 = """                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            container.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })"""
        new2 = """                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            container.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                )"""
        if old1 in t or old2 in t:
            t = t.replace(old1, new1, 1).replace(old2, new2, 1)
            t = ensure_import(t, "androidx.core.animation.addListener")
            t = remove_import(t, "android.animation.Animator")
            t = remove_import(t, "android.animation.AnimatorListenerAdapter")
        return t

    edit_file("SettingsDialogComponents.kt", tf_settings_comp)

    edit_file(
        "MainActivity.kt",
        lambda t: t.replace("        fun dp(v: Int): Int = UiStyleHelper.dp(this, v)\n", "", 1),
    )
    edit_file(
        "QuickStampActivity.kt",
        lambda t: t.replace("    private fun dp(value: Int): Int = UiStyleHelper.dp(this, value)\n\n", "", 1),
    )
    edit_file(
        "NativeShiftsView.kt",
        lambda t: t.replace("\n    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)\n}", "\n}"),
    )
    edit_file(
        "YearlyReportHelper.kt",
        lambda t: t.replace(
            "        val density = context.resources.displayMetrics.density\n        fun dp(v: Int): Int = (v * density).toInt()",
            "        fun dp(v: Int): Int = context.dp(v)",
            1,
        ),
    )

    def tf_demo(t: str) -> str:
        t = t.replace("import ChronoUnit\n", "import java.time.temporal.ChronoUnit\n")
        if "java.time.temporal.ChronoUnit" in t and "import java.time.temporal.ChronoUnit" not in t:
            t = t.replace("java.time.temporal.ChronoUnit", "ChronoUnit")
            t = ensure_import(t, "java.time.temporal.ChronoUnit")
        elif "ChronoUnit." in t and "import java.time.temporal.ChronoUnit" not in t:
            t = ensure_import(t, "java.time.temporal.ChronoUnit")
        if "kotlin.math.abs(" in t:
            t = t.replace("kotlin.math.abs(", "abs(")
            t = ensure_import(t, "kotlin.math.abs")
        return t

    edit_file("DemoModeHelper.kt", tf_demo)

    def tf_muni(t: str) -> str:
        t = t.replace("import ConcurrentHashMap\n", "import java.util.concurrent.ConcurrentHashMap\n")
        if "java.util.concurrent.ConcurrentHashMap" in t and "import java.util.concurrent.ConcurrentHashMap" not in t:
            t = t.replace("java.util.concurrent.ConcurrentHashMap", "ConcurrentHashMap")
            t = ensure_import(t, "java.util.concurrent.ConcurrentHashMap")
        elif "ConcurrentHashMap<" in t and "import java.util.concurrent.ConcurrentHashMap" not in t:
            t = ensure_import(t, "java.util.concurrent.ConcurrentHashMap")
        return t

    edit_file("FinnishMunicipalities.kt", tf_muni)

    def tf_dialogs(t: str) -> str:
        if "context: android.content.Context" in t:
            t = t.replace("context: android.content.Context", "context: Context")
            t = ensure_import(t, "android.content.Context")
        return t

    edit_file("NativeShiftsDialogs.kt", tf_dialogs)

    def tf_grid(t: str) -> str:
        t = t.replace("import Drawable\n", "import android.graphics.drawable.Drawable\n")
        t = t.replace("import ColorUtils\n", "import androidx.core.graphics.ColorUtils\n")
        if "android.graphics.drawable.Drawable" in t and "import android.graphics.drawable.Drawable" not in t:
            t = t.replace("android.graphics.drawable.Drawable", "Drawable")
            t = ensure_import(t, "android.graphics.drawable.Drawable")
        elif "): Drawable {" in t and "import android.graphics.drawable.Drawable" not in t:
            t = ensure_import(t, "android.graphics.drawable.Drawable")
        if "androidx.core.graphics.ColorUtils" in t and "import androidx.core.graphics.ColorUtils" not in t:
            t = t.replace("androidx.core.graphics.ColorUtils", "ColorUtils")
            t = ensure_import(t, "androidx.core.graphics.ColorUtils")
        elif "ColorUtils." in t and "import androidx.core.graphics.ColorUtils" not in t:
            t = ensure_import(t, "androidx.core.graphics.ColorUtils")
        return t

    edit_file("NativeShiftsGridRenderer.kt", tf_grid)

    def tf_greeting(t: str) -> str:
        if "@androidx.annotation.ArrayRes" in t:
            t = ensure_import(t, "androidx.annotation.ArrayRes")
            t = t.replace("@androidx.annotation.ArrayRes", "@ArrayRes")
        return t

    edit_file("QuickStampGreetingHelper.kt", tf_greeting)

    edit_file(
        "ShiftReminderReceiver.kt",
        lambda t: t.replace("java.time.LocalDate.now()", "LocalDate.now()"),
    )

    def tf_summary_cards(t: str) -> str:
        if "android.graphics.Color.WHITE" in t:
            t = ensure_import(t, "android.graphics.Color")
            t = t.replace("android.graphics.Color.WHITE", "Color.WHITE")
        if "java.util.Locale.US" in t:
            t = ensure_import(t, "java.util.Locale")
            t = t.replace("java.util.Locale.US", "Locale.US")
        if "kotlin.math.abs(" in t:
            t = ensure_import(t, "kotlin.math.abs")
            t = t.replace("kotlin.math.abs(", "abs(")
        return t

    edit_file("ShiftSummaryCardsHelper.kt", tf_summary_cards)

    return changed


def patch_prefs_aliases(pkg: Path) -> int:
    changed = 0
    alias_re = re.compile(r"^[ \t]*private const val PREFS_NAME = ShiftDomainUtils\.PREFS_NAME[ \t]*\n", re.MULTILINE)
    call_re = re.compile(r"getSharedPreferences\(\s*(?:ShiftDomainUtils\.)?PREFS_NAME\s*,\s*Context\.MODE_PRIVATE\s*\)")

    for p in sorted(pkg.glob("*.kt")):
        if p.name == "ShiftDomainUtils.kt":
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        if "PREFS_NAME" not in text:
            continue
        text = alias_re.sub("", text)
        text = call_re.sub("numeronPrefs()", text)
        text = remove_import_if_unused(text, "android.content.Context")
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PREFS -> numeronPrefs()] {p.name}")
            changed += 1
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if write_new_file_if_changed(pkg / "DayExtrasDialogs.kt", DAY_EXTRAS_DIALOGS_KT):
        changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += patch_ktx_and_fqns(pkg)
    changed += patch_prefs_aliases(pkg)

    print(f"\nValmis! Muokattuja / luotuja kohteita: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
