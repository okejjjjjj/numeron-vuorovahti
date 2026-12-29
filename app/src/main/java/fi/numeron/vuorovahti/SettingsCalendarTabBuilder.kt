package fi.numeron.vuorovahti

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.widget.doAfterTextChanged

internal data class SettingsCalendarTabResult(
    val switchSyncCalendar: Switch,
    val getSelectedCalendarOption: () -> CalendarOption?,
    val getInitialSelectedCalId: () -> Long?,
    val applyCalendarOptions: (List<CalendarOption>) -> Unit,
    val initialConflictCheckEnabled: Boolean,
    val switchConflictCheck: Switch,
    val getSelectedConflictCalendarIds: () -> Set<Long>,
    val getInitialConflictCalendarIds: () -> Set<Long>,
    val applyReadableCalendarOptions: (List<CalendarOption>) -> Unit,
    val editUserTag: EditText,
    val btnSync: Button,
    val btnChanges: Button,
    val initialMorningRgb: Int,
    val initialEveningRgb: Int,
    val initialNightRgb: Int,
    val getSelectedMorningRgb: () -> Int,
    val getSelectedEveningRgb: () -> Int,
    val getSelectedNightRgb: () -> Int,
    val initialTintedShifts: Boolean,
    val shiftStylePicker: ShiftStylePickerHandle,
    val initialShowShiftPeriods: Boolean,
    val switchShowShiftPeriods: Switch,
    val initialPeriodBalance: Boolean,
    val switchPeriodBalance: Switch,
    val initialShowHolidays: Boolean,
    val switchShowHolidays: Switch,
    val initialShortRest: Boolean,
    val switchShortRest: Switch,
    val initialHighlightOther: Boolean,
    val switchHighlightOther: Switch,
    val editHomeUnit: EditText,
    val populateHomeUnitChips: (List<String>) -> Unit
)

/**
 * Asetusten Osio 2: Kalenterisynkronointi, vuorovärit & tyyli, jaksot, saldoseuranta
 * sekä korostukset.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal object SettingsCalendarTabBuilder {

    private val SHIFT_COLOR_RGBS = listOf(
        Color.rgb(22, 101, 74),
        Color.rgb(62, 138, 110),
        Color.rgb(32, 98, 148),
        Color.rgb(58, 92, 138),
        Color.rgb(106, 58, 128),
        Color.rgb(138, 78, 124),
        Color.rgb(166, 86, 46),
        Color.rgb(168, 124, 38),
        Color.rgb(156, 58, 58),
        Color.rgb(82, 92, 108)
    )

    fun build(
        context: Context,
        secCal: LinearLayout,
        ui: SettingsUiKit,
        prefs: SharedPreferences,
        initialSyncCalendar: Boolean,
        defaultMorningRgb: Int,
        defaultEveningRgb: Int,
        defaultNightRgb: Int,
        onSalaryChanged: () -> Unit = {}
    ): SettingsCalendarTabResult {
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors

        val calCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_63a55a53))
        val calDetailsContainer = ui.createCollapsibleContainer(initialSyncCalendar)

        val switchSyncCalendar = ui.createToggleRow(
            parent = calCard,
            title = DemoModeHelper.str(context, R.string.ui_1d9f2dec),
            subtitle = DemoModeHelper.str(context, R.string.ui_790e5d4c),
            initialChecked = initialSyncCalendar
        ) { enabled ->
            ui.animateCollapsibleSection(calDetailsContainer, enabled)
        }

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_d00a352c)))
        var availableCalendars: List<CalendarOption> = emptyList()
        var selectedCalendarOption: CalendarOption? = null
        var initialSelectedCalId: Long? = null
        val calChevronDrawable = UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18)
        lateinit var btnCalendarPicker: Button
        fun setCalendarPickerDisplay(opt: CalendarOption?) {
            if (opt != null) {
                btnCalendarPicker.text = opt.toString()
                btnCalendarPicker.setTextColor(ui.primaryTextColor)
                btnCalendarPicker.setCompoundDrawables(
                    ui.createCalendarColorDotDrawable(opt.color, 10),
                    null,
                    calChevronDrawable,
                    null
                )
            } else {
                btnCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
            }
        }
        btnCalendarPicker = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = ui.themeBorderHex)
            setPadding(context.dp(12), context.dp(10), context.dp(10), context.dp(10))
            compoundDrawablePadding = context.dp(8)
            setCompoundDrawables(null, null, calChevronDrawable, null)
            isEnabled = false
            setOnClickListener {
                if (availableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(6))
                }
                sheetRoot.addView(TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)
                    setTextColor(ui.accentColor)
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, context.dp(10))
                })
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = ui.themeAccent)
                for (opt in availableCalendars) {
                    val active = opt.id == selectedCalendarOption?.id
                    val optBtn = Button(context).apply {
                        text = opt.toString()
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setTextColor(if (active) ui.primaryTextColor else ui.secondaryTextColor)
                        textSize = 14f
                        setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = null)
                        }
                        setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
                        compoundDrawablePadding = context.dp(10)
                        setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 11), null, null, null)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            selectedCalendarOption = opt
                            setCalendarPickerDisplay(opt)
                            calSheet.dismiss()
                        }
                    }
                    sheetRoot.addView(
                        optBtn,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = context.dp(8) }
                    )
                }
                calSheet.show()
            }
        }
        calDetailsContainer.addView(
            btnCalendarPicker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val btnGrantCalPerm = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_grant_cal_perm)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            visibility = View.GONE
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val hostAct = context as? Activity
                if (hostAct != null) {
                    ActivityCompat.requestPermissions(
                        hostAct,
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                        109
                    )
                } else {
                    SettingsSystemHelper.openBatteryOptimizationSettings(context)
                }
            }
        }
        calDetailsContainer.addView(btnGrantCalPerm)

        val applyCalendarOptions: (List<CalendarOption>) -> Unit = { cals ->
            availableCalendars = cals
            val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            btnGrantCalPerm.visibility = if (hasCalPerm) View.GONE else View.VISIBLE
            if (cals.isNotEmpty()) {
                val targetId = selectedCalendarOption?.id ?: prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                val idx = cals.indexOfFirst { it.id == targetId }
                val targetIdx = if (idx >= 0) idx else 0
                val chosen = cals[targetIdx]
                if (initialSelectedCalId == null) {
                    initialSelectedCalId = chosen.id
                }
                selectedCalendarOption = chosen
                setCalendarPickerDisplay(chosen)
                btnCalendarPicker.isEnabled = true
            } else {
                selectedCalendarOption = null
                val emptyLabel = if (hasCalPerm) {
                    DemoModeHelper.str(context, R.string.ui_b8387ecb)
                } else {
                    DemoModeHelper.str(context, R.string.ui_11e1e7e6)
                }
                setCalendarPickerDisplay(null)
                btnCalendarPicker.text = emptyLabel
                btnCalendarPicker.setTextColor(ui.mutedTextColor)
                btnCalendarPicker.isEnabled = false
            }
        }

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))
        val editUserTag = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f834a166)
            setText(prefs.getString(PrefKeys.CALENDAR_USER_TAG, ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            ui.styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)
        val tvUserTagPreview = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(2))
            visibility = View.GONE
        }
        fun updateUserTagPreview() {
            val tag = editUserTag.text.toString().trim()
            if (tag.isNotEmpty()) {
                tvUserTagPreview.text = DemoModeHelper.str(
                    context,
                    R.string.settings_tag_preview,
                    DemoModeHelper.str(context, R.string.notif_default_subtitle),
                    tag
                )
                tvUserTagPreview.visibility = View.VISIBLE
            } else {
                tvUserTagPreview.visibility = View.GONE
            }
        }
        updateUserTagPreview()
        editUserTag.doAfterTextChanged {
            updateUserTagPreview()
        }
        calDetailsContainer.addView(tvUserTagPreview)
        calCard.addView(calDetailsContainer)

        val conflictCard = ui.createSectionCard(
            secCal,
            DemoModeHelper.str(context, R.string.settings_conflict_section_title)
        )
        val initialConflictCheckEnabled = prefs.getBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, false)
        val conflictDetailsContainer = ui.createCollapsibleContainer(initialConflictCheckEnabled)

        var readableCalendars: List<CalendarOption> = emptyList()
        val selectedConflictCalIds = LinkedHashSet<Long>()
        var initialConflictCalIds: Set<Long> = CalendarSyncHelper.getConflictCalendarIds(context)
        selectedConflictCalIds.addAll(initialConflictCalIds)

        lateinit var btnConflictCalendarPicker: Button
        fun refreshConflictCalendarPickerDisplay() {
            val hasReadPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasReadPerm) {
                btnConflictCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
                btnConflictCalendarPicker.text = DemoModeHelper.str(context, R.string.ui_11e1e7e6)
                btnConflictCalendarPicker.setTextColor(ui.mutedTextColor)
                btnConflictCalendarPicker.isEnabled = false
                return
            }
            if (readableCalendars.isEmpty()) {
                btnConflictCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
                btnConflictCalendarPicker.text = DemoModeHelper.str(context, R.string.ui_b8387ecb)
                btnConflictCalendarPicker.setTextColor(ui.mutedTextColor)
                btnConflictCalendarPicker.isEnabled = false
                return
            }
            btnConflictCalendarPicker.isEnabled = true
            val chosen = readableCalendars.filter { it.id in selectedConflictCalIds }
            when (chosen.size) {
                0 -> {
                    btnConflictCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
                    btnConflictCalendarPicker.text = DemoModeHelper.str(context, R.string.settings_conflict_cals_none)
                    btnConflictCalendarPicker.setTextColor(ui.mutedTextColor)
                }
                1 -> {
                    val single = chosen.first()
                    btnConflictCalendarPicker.text = single.toString()
                    btnConflictCalendarPicker.setTextColor(ui.primaryTextColor)
                    btnConflictCalendarPicker.setCompoundDrawables(
                        ui.createCalendarColorDotDrawable(single.color, 10),
                        null,
                        calChevronDrawable,
                        null
                    )
                }
                else -> {
                    btnConflictCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
                    btnConflictCalendarPicker.text = DemoModeHelper.str(
                        context,
                        R.string.settings_conflict_cals_count,
                        chosen.size
                    )
                    btnConflictCalendarPicker.setTextColor(ui.primaryTextColor)
                }
            }
        }

        val switchConflictCheck = ui.createToggleRow(
            parent = conflictCard,
            title = DemoModeHelper.str(context, R.string.settings_conflict_toggle_title),
            subtitle = DemoModeHelper.str(context, R.string.settings_conflict_toggle_sub),
            initialChecked = initialConflictCheckEnabled
        ) { enabled ->
            if (enabled && selectedConflictCalIds.isEmpty() && readableCalendars.isNotEmpty()) {
                val syncTargetId = prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                val fallback = readableCalendars.firstOrNull { it.id == syncTargetId } ?: readableCalendars.first()
                selectedConflictCalIds.add(fallback.id)
                refreshConflictCalendarPickerDisplay()
            }
            ui.animateCollapsibleSection(conflictDetailsContainer, enabled)
        }

        conflictDetailsContainer.addView(
            ui.createLabel(DemoModeHelper.str(context, R.string.settings_conflict_cals_label))
        )
        btnConflictCalendarPicker = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = ui.themeBorderHex)
            setPadding(context.dp(12), context.dp(10), context.dp(10), context.dp(10))
            compoundDrawablePadding = context.dp(8)
            setCompoundDrawables(null, null, calChevronDrawable, null)
            isEnabled = false
            setOnClickListener {
                if (readableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(6))
                }
                sheetRoot.addView(TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_conflict_picker_title)
                    setTextColor(ui.accentColor)
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, context.dp(10))
                })
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = ui.themeAccent)
                for (opt in readableCalendars) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
                    }
                    val tvName = TextView(context).apply {
                        text = opt.toString()
                        textSize = 14f
                        compoundDrawablePadding = context.dp(10)
                        setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 11), null, null, null)
                    }
                    val tvCheck = TextView(context).apply {
                        textSize = 15f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(ui.accentColor)
                        gravity = Gravity.CENTER
                    }
                    fun applyRowStyle() {
                        val active = opt.id in selectedConflictCalIds
                        tvName.setTextColor(if (active) ui.primaryTextColor else ui.secondaryTextColor)
                        tvName.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        tvCheck.text = if (active) "✓" else ""
                        row.background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = null)
                        }
                    }
                    applyRowStyle()
                    row.setOnClickListener { view ->
                        UiStyleHelper.performTickHaptic(view)
                        if (opt.id in selectedConflictCalIds) {
                            selectedConflictCalIds.remove(opt.id)
                        } else {
                            selectedConflictCalIds.add(opt.id)
                        }
                        applyRowStyle()
                        refreshConflictCalendarPickerDisplay()
                    }
                    row.addView(
                        tvName,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = context.dp(8)
                        }
                    )
                    row.addView(tvCheck, LinearLayout.LayoutParams(context.dp(22), LinearLayout.LayoutParams.WRAP_CONTENT))
                    sheetRoot.addView(
                        row,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = context.dp(8) }
                    )
                }
                val btnDone = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_conflict_picker_done)
                    isAllCaps = false
                    setTextColor(UiStyleHelper.onAccentColor())
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.primaryButtonBg(context, 12f)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        calSheet.dismiss()
                    }
                }
                sheetRoot.addView(
                    btnDone,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        context.dp(44)
                    ).apply { topMargin = context.dp(4) }
                )
                calSheet.show()
            }
        }
        conflictDetailsContainer.addView(
            btnConflictCalendarPicker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val btnGrantReadCalPerm = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_grant_cal_read_perm)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            visibility = View.GONE
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val hostAct = UiStyleHelper.findHostActivity(context)
                if (hostAct != null) {
                    ActivityCompat.requestPermissions(
                        hostAct,
                        arrayOf(Manifest.permission.READ_CALENDAR),
                        110
                    )
                } else {
                    SettingsSystemHelper.openBatteryOptimizationSettings(context)
                }
            }
        }
        conflictDetailsContainer.addView(btnGrantReadCalPerm)
        conflictCard.addView(conflictDetailsContainer)

        var readableInitialized = false
        val applyReadableCalendarOptions: (List<CalendarOption>) -> Unit = { cals ->
            readableCalendars = cals
            val hasReadPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            btnGrantReadCalPerm.visibility = if (hasReadPerm) View.GONE else View.VISIBLE
            val validIds = cals.mapTo(HashSet()) { it.id }
            if (!readableInitialized) {
                readableInitialized = true
                val kept = selectedConflictCalIds.filterTo(LinkedHashSet()) { it in validIds }
                selectedConflictCalIds.clear()
                selectedConflictCalIds.addAll(kept)
                initialConflictCalIds = LinkedHashSet(selectedConflictCalIds)
                if (switchConflictCheck.isChecked && selectedConflictCalIds.isEmpty() && cals.isNotEmpty()) {
                    val syncTargetId = prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                    val fallback = cals.firstOrNull { it.id == syncTargetId } ?: cals.first()
                    selectedConflictCalIds.add(fallback.id)
                }
            } else {
                selectedConflictCalIds.retainAll(validIds)
                if (switchConflictCheck.isChecked && selectedConflictCalIds.isEmpty() && cals.isNotEmpty()) {
                    val syncTargetId = prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                    val fallback = cals.firstOrNull { it.id == syncTargetId } ?: cals.first()
                    selectedConflictCalIds.add(fallback.id)
                }
            }
            refreshConflictCalendarPickerDisplay()
        }

        val calActionsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_d3ff0e17))
        val btnSync = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d56c95b7)
            val (sBg, sBd, sFg) = UiStyleHelper.syncActionButtonColors(context)
            ui.styleButton(this, sBg, sBd, sFg)
        }
        calActionsCard.addView(btnSync)

        val btnChanges = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_91c04807)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)
        }
        calActionsCard.addView(btnChanges)

        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)
        val colorsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_1db049a2))
        val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)
        val localizedColors = SHIFT_COLOR_RGBS.mapIndexed { idx, rgb ->
            ShiftColorChoice(colorNames.getOrElse(idx) { "" }, rgb)
        }

        val initialMorningRgb = prefs.getInt(PrefKeys.COLOR_MORNING_RGB, defaultMorningRgb)
        val initialEveningRgb = prefs.getInt(PrefKeys.COLOR_EVENING_RGB, defaultEveningRgb)
        val initialNightRgb = prefs.getInt(PrefKeys.COLOR_NIGHT_RGB, defaultNightRgb)
        var selectedMorningRgb = initialMorningRgb
        var selectedEveningRgb = initialEveningRgb
        var selectedNightRgb = initialNightRgb

        lateinit var shiftStylePicker: ShiftStylePickerHandle
        val setMorningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.notif_default_subtitle), localizedColors, selectedMorningRgb) {
            selectedMorningRgb = it
            shiftStylePicker.updatePreviewColor(it)
        }
        val setEveningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_1ccb808d), localizedColors, selectedEveningRgb) { selectedEveningRgb = it }
        val setNightDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_452c6e5d), localizedColors, selectedNightRgb) { selectedNightRgb = it }

        val initialTintedShifts = UiStyleHelper.isTintedShifts(context)
        shiftStylePicker = ui.createShiftStylePicker(
            parent = colorsCard,
            initialTinted = initialTintedShifts,
            initialPreviewRgb = selectedMorningRgb
        )

        val origColorsHeader = colorsCard.getChildAt(0)
        if (origColorsHeader is TextView) {
            colorsCard.removeViewAt(0)
            origColorsHeader.setPadding(0, 0, 0, 0)
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, context.dp(8))
            }
            headerRow.addView(origColorsHeader, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val btnResetColors = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_colors_reset)
                setTextColor(ui.accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                setPadding(context.dp(8), context.dp(4), context.dp(6), context.dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedMorningRgb = defaultMorningRgb
                    selectedEveningRgb = defaultEveningRgb
                    selectedNightRgb = defaultNightRgb
                    setMorningDot(defaultMorningRgb)
                    setEveningDot(defaultEveningRgb)
                    setNightDot(defaultNightRgb)
                    shiftStylePicker.updatePreviewColor(defaultMorningRgb)
                }
            }
            headerRow.addView(btnResetColors)
            colorsCard.addView(headerRow, 0)
        }

        val displayCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_5715babd))

        val initialShowShiftPeriods = prefs.getBoolean(PrefKeys.SHOW_SHIFT_PERIODS, true)
        val periodBalanceContainer = ui.createCollapsibleContainer(initialShowShiftPeriods)
        val switchShowShiftPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            ui.animateCollapsibleSection(periodBalanceContainer, enabled)
        }

        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val balanceResetContainer = ui.createCollapsibleContainer(initialPeriodBalance)
        val switchPeriodBalance = ui.createToggleRow(
            parent = periodBalanceContainer,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        ) { enabled ->
            ui.animateCollapsibleSection(balanceResetContainer, enabled)
        }
        val btnResetBalance = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_reset_balance_btn)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextSecondary)
            (layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = context.dp(4)
                bottomMargin = context.dp(4)
            }
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ui.showConfirmSheet(
                    header = DemoModeHelper.str(context, R.string.settings_reset_balance_title),
                    message = DemoModeHelper.str(context, R.string.settings_reset_balance_msg),
                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),
                    positiveDanger = true,
                    onPositive = {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            PeriodBalanceManager.clearAllBaselines(appCtx)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appCtx,
                                    DemoModeHelper.str(appCtx, R.string.settings_reset_balance_done),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onNegative = {}
                )
            }
        }
        balanceResetContainer.addView(btnResetBalance)
        periodBalanceContainer.addView(balanceResetContainer)
        displayCard.addView(periodBalanceContainer)

        val initialShowHolidays = prefs.getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)
        val switchShowHolidays = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_d0b8aa4d),
            subtitle = DemoModeHelper.str(context, R.string.ui_3dfb1972),
            initialChecked = initialShowHolidays
        )

        val initialShortRest = prefs.getBoolean(PrefKeys.SHOW_SHORT_REST_WARNING, true)
        val switchShortRest = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_66c21b42),
            subtitle = DemoModeHelper.str(context, R.string.ui_ca795625),
            initialChecked = initialShortRest
        )

        val initialHighlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
        val otherDetailsContainer = ui.createCollapsibleContainer(initialHighlightOther)
        val switchHighlightOther = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_8339744f),
            subtitle = DemoModeHelper.str(context, R.string.ui_617d1ac6),
            initialChecked = initialHighlightOther
        ) { enabled ->
            ui.animateCollapsibleSection(otherDetailsContainer, enabled)
        }
        otherDetailsContainer.addView(
            ui.createLabel(DemoModeHelper.str(context, R.string.ui_c31d1f3f))
        )
        val editHomeUnit = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_3bf6949d)
            setText(DemoModeHelper.resolveHomeUnitName(context))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            ui.styleEditText(this)
        }
        otherDetailsContainer.addView(editHomeUnit)
        val tvHomeUnitWarn = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_home_unit_missing_warn)
            setTextColor(ui.warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(context.dp(2), context.dp(6), context.dp(2), context.dp(2))
        }
        fun updateHomeUnitWarn() {
            val needWarn = editHomeUnit.text.toString().trim().length < 2
            tvHomeUnitWarn.visibility = if (needWarn) View.VISIBLE else View.GONE
        }
        updateHomeUnitWarn()
        otherDetailsContainer.addView(tvHomeUnitWarn)

        val homeUnitChipsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, context.dp(6), 0, context.dp(2))
        }
        homeUnitChipsBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(context.dp(2), 0, 0, context.dp(5))
            }
        )
        val homeUnitChipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val homeUnitChipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(context.dp(20))
            addView(homeUnitChipsRow)
        }
        homeUnitChipsBox.addView(homeUnitChipsScroll)
        val homeUnitChipButtons = mutableListOf<Pair<String, Button>>()
        val homeUnitInfoFgColor = UiStyleHelper.parseColorCached(themeInfoFg)

        fun refreshHomeUnitChipsState() {
            val selectedNorms = editHomeUnit.text.toString()
                .split(",", ";", "|")
                .map { ShiftDomainUtils.normalizeUnitToken(it) }
                .filter { it.length >= 2 }
                .toSet()
            for ((unitName, btn) in homeUnitChipButtons) {
                val norm = ShiftDomainUtils.normalizeUnitToken(unitName)
                val active = norm.isNotEmpty() && selectedNorms.contains(norm)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 99f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 99f, strokeHex = ui.themeBorderHex)
                }
                btn.setTextColor(if (active) homeUnitInfoFgColor else ui.secondaryTextColor)
                btn.setTypeface(btn.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        val populateHomeUnitChips: (List<String>) -> Unit = { units ->
            homeUnitChipsRow.removeAllViews()
            homeUnitChipButtons.clear()
            if (units.isEmpty()) {
                homeUnitChipsBox.visibility = View.GONE
            } else {
                for (uName in units) {
                    val chipBtn = Button(context).apply {
                        text = uName
                        isAllCaps = false
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = context.dp(30)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            val normTarget = ShiftDomainUtils.normalizeUnitToken(uName)
                            val existingParts = editHomeUnit.text.toString()
                                .split(",")
                                .map { p -> p.trim() }
                                .filter { p -> p.isNotEmpty() }
                                .toMutableList()
                            val matchIdx = existingParts.indexOfFirst { p ->
                                ShiftDomainUtils.normalizeUnitToken(p) == normTarget
                            }
                            if (matchIdx >= 0) {
                                existingParts.removeAt(matchIdx)
                            } else {
                                existingParts.add(uName)
                            }
                            val nextText = existingParts.joinToString(", ")
                            editHomeUnit.setText(nextText)
                            editHomeUnit.setSelection(nextText.length)
                            refreshHomeUnitChipsState()
                        }
                    }
                    homeUnitChipButtons.add(uName to chipBtn)
                    homeUnitChipsRow.addView(
                        chipBtn,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = context.dp(6) }
                    )
                }
                refreshHomeUnitChipsState()
                homeUnitChipsBox.visibility = View.VISIBLE
            }
        }

        editHomeUnit.doAfterTextChanged {
            updateHomeUnitWarn()
            refreshHomeUnitChipsState()
        }
        otherDetailsContainer.addView(homeUnitChipsBox)
        displayCard.addView(otherDetailsContainer)

        val salaryCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.settings_salary_section_title))
        val tvSalarySummary = TextView(context).apply {
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        val tvSalaryHint = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_salary_section_sub)
            setTextColor(ui.mutedTextColor)
            textSize = 12f
            setPadding(0, context.dp(3), 0, 0)
        }
        fun refreshSalaryCardStatus() {
            val active = ShiftAllowanceHelper.isSalaryEstimatesActive(context)
            tvSalarySummary.text = ShiftAllowanceHelper.formatSettingsSummary(context)
            tvSalarySummary.setTextColor(if (active) ui.posTextColor else ui.mutedTextColor)
        }
        refreshSalaryCardStatus()
        salaryCard.addView(tvSalarySummary)
        salaryCard.addView(tvSalaryHint)
        val btnOpenSalary = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_salary_open_btn)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                SalarySettingsSheet.show(context) {
                    refreshSalaryCardStatus()
                    onSalaryChanged()
                }
            }
        }
        salaryCard.addView(btnOpenSalary)

        secCal.removeAllViews()
        secCal.addView(calActionsCard)
        secCal.addView(calCard)
        secCal.addView(conflictCard)
        secCal.addView(displayCard)
        secCal.addView(salaryCard)
        secCal.addView(colorsCard)

        return SettingsCalendarTabResult(
            switchSyncCalendar = switchSyncCalendar,
            getSelectedCalendarOption = { selectedCalendarOption },
            getInitialSelectedCalId = { initialSelectedCalId },
            applyCalendarOptions = applyCalendarOptions,
            initialConflictCheckEnabled = initialConflictCheckEnabled,
            switchConflictCheck = switchConflictCheck,
            getSelectedConflictCalendarIds = { LinkedHashSet(selectedConflictCalIds) },
            getInitialConflictCalendarIds = { initialConflictCalIds },
            applyReadableCalendarOptions = applyReadableCalendarOptions,
            editUserTag = editUserTag,
            btnSync = btnSync,
            btnChanges = btnChanges,
            initialMorningRgb = initialMorningRgb,
            initialEveningRgb = initialEveningRgb,
            initialNightRgb = initialNightRgb,
            getSelectedMorningRgb = { selectedMorningRgb },
            getSelectedEveningRgb = { selectedEveningRgb },
            getSelectedNightRgb = { selectedNightRgb },
            initialTintedShifts = initialTintedShifts,
            shiftStylePicker = shiftStylePicker,
            initialShowShiftPeriods = initialShowShiftPeriods,
            switchShowShiftPeriods = switchShowShiftPeriods,
            initialPeriodBalance = initialPeriodBalance,
            switchPeriodBalance = switchPeriodBalance,
            initialShowHolidays = initialShowHolidays,
            switchShowHolidays = switchShowHolidays,
            initialShortRest = initialShortRest,
            switchShortRest = switchShortRest,
            initialHighlightOther = initialHighlightOther,
            switchHighlightOther = switchHighlightOther,
            editHomeUnit = editHomeUnit,
            populateHomeUnitChips = populateHomeUnitChips
        )
    }
}
