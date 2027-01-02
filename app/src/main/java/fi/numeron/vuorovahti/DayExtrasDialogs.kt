package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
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
        numeronComments: List<String> = emptyList(),
        onAddRequest: (() -> Unit)? = null,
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
        if (numeronComments.isNotEmpty()) {
            val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
            chooserRoot.addView(
                TextView(context).apply {
                    text = numeronComments.joinToString("\n") { c -> DemoModeHelper.str(context, R.string.search_prefix_numeron_comment, c) }
                    setTextColor(UiStyleHelper.parseColorCached(cFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setLineSpacing(0f, 1.2f)
                    background = UiStyleHelper.hairlineBg(context, cBg, 10f, cBd)
                    setPadding(dp(11), dp(8), dp(11), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
            )
        }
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
                background = UiStyleHelper.ovalBg(badgeColorHex)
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
            badgeColorHex = UiStyleHelper.commentDotHex(context)
        ) { showNoteEditorDialog(context, date, onChanged) }

        addChoiceRow(
            title = DemoModeHelper.str(
                context,
                if (existingComp != null) R.string.day_add_opt_comp_edit else R.string.day_add_opt_comp
            ),
            sub = DemoModeHelper.str(context, R.string.day_add_opt_comp_sub),
            badgeColorHex = UiStyleHelper.compensationDotHex(context)
        ) { showCompensationEditorDialog(context, date, onChanged) }

        if (onAddRequest != null) {
            addChoiceRow(
                title = DemoModeHelper.str(context, R.string.day_add_opt_request),
                sub = DemoModeHelper.str(context, R.string.day_add_opt_request_sub),
                badgeColorHex = UiStyleHelper.accentHex(context)
            ) { onAddRequest.invoke() }
        }

        chooserRoot.addView(
            UiStyleHelper.createSheetCloseButton(context, chooserDialog),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)).apply { topMargin = context.dp(2) }
        )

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
        appendEditorActionBar(
            context = context,
            parent = noteRoot,
            dialog = noteDialog,
            showDelete = existingNote.isNotEmpty(),
            onDelete = {
                DayNotesManager.setNote(context, date, "")
                noteDialog.dismiss()
                onChanged()
            },
            onSave = {
                DayNotesManager.setNote(context, date, noteEdit.text?.toString().orEmpty())
                noteDialog.dismiss()
                onChanged()
            }
        )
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
                val sep = ShiftDomainUtils.decimalSeparator(en)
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
        appendEditorActionBar(
            context = context,
            parent = compRoot,
            dialog = compDialog,
            showDelete = existingComp != null,
            onDelete = {
                DayNotesManager.clearCompensation(context, date)
                compDialog.dismiss()
                onChanged()
            },
            onSave = {
                val parsed = ShiftDomainUtils.parsePositiveDecimal(amountEdit.text?.toString())
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.day_comp_invalid_amount), Toast.LENGTH_SHORT).show()
                } else {
                    DayNotesManager.setCompensation(context, date, parsed, labelEdit.text?.toString().orEmpty())
                    compDialog.dismiss()
                    onChanged()
                }
            }
        )
        compDialog.show()
    }

    private fun appendEditorActionBar(
        context: Context,
        parent: LinearLayout,
        dialog: android.app.Dialog,
        showDelete: Boolean,
        onDelete: () -> Unit,
        onSave: () -> Unit
    ) {
        val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (showDelete) {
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
                    onDelete()
                }
            }
            btnRow.addView(btnDel, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.day_note_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onSave()
            }
        }
        btnRow.addView(btnSave, LayoutParams(0, context.dp(42), 1f))
        parent.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        parent.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog, labelRes = R.string.ui_10cb154e),
            LayoutParams(LayoutParams.MATCH_PARENT, context.dp(40)).apply { topMargin = context.dp(4) }
        )
    }
}
