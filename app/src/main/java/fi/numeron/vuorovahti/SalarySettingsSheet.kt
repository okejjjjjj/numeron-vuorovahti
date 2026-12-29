package fi.numeron.vuorovahti

import android.app.DatePickerDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs

/**
 * Keskitetty palkan, työaikaprosentin, palkkahistorian, jaksopoikkeusten ja lomarahan
 * asetussheet. Pääkytkimellä koko palkan euroarvioinnin voi kytkeä kokonaan pois päältä
 * (säilyttäen tallennetut arvot tai tyhjentäen ne kokonaan).
 */
internal object SalarySettingsSheet {

    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)

    fun show(context: Context, onSaved: () -> Unit) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)
        val negFgColor = UiStyleHelper.parseColorCached(nFg)

        val activeEntry = ShiftAllowanceHelper.getCurrentEffectiveSalary(context)
        val initialMode = activeEntry?.mode ?: ShiftAllowanceHelper.getSalaryMode(context)
        var selectedMode = initialMode
        val initialVal = activeEntry?.value ?: ShiftAllowanceHelper.getSalaryValue(context)
        val initialDiv = activeEntry?.monthlyDivisor ?: ShiftAllowanceHelper.getMonthlyDivisor(context)
        var selectedWorkPct = ShiftAllowanceHelper.getDefaultWorkTimePercent(context)
        var selectedBonusMode = ShiftAllowanceHelper.getHolidayBonusMode(context)
        var selectedBonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        var selectedPaydayDay = ShiftAllowanceHelper.getPaydayDay(context)
        var selectedPayoutRule = ShiftAllowanceHelper.getPayoutRule(context)
        val initialTaxPct = ShiftAllowanceHelper.getTaxPercent(context)
        var includeStatutoryState = ShiftAllowanceHelper.isIncludeStatutoryDeductions(context)
        val initialStatutoryPct = ShiftAllowanceHelper.getStatutoryDeductionsPercent(context)
        var unionFeeModeState = ShiftAllowanceHelper.getUnionFeeMode(context)
        val initialUnionVal = ShiftAllowanceHelper.getUnionFeeRawValue(context)
        var enabledState = ShiftAllowanceHelper.isSalaryEstimatesEnabled(context)
        var mutatedLive = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            }
        )

        // 1. Pääkytkin: Palkan ja lisien euroarviointi (ON / OFF)
        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (enabledState) View.VISIBLE else View.GONE
        }
        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
        }
        val toggleTextCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        toggleTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_master_toggle_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        toggleTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_master_toggle_sub)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            }
        )
        val masterSwitch = Switch(context).apply {
            isChecked = enabledState
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    accentColor,
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchThumbOffHex(context))
                )
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOnHex(context)),
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOffHex(context))
                )
            )
            setOnCheckedChangeListener { swView, checked ->
                UiStyleHelper.performTickHaptic(swView)
                enabledState = checked
                contentContainer.visibility = if (checked) View.VISIBLE else View.GONE
            }
        }
        toggleRow.setOnClickListener { masterSwitch.isChecked = !masterSwitch.isChecked }
        toggleRow.addView(toggleTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 10) })
        toggleRow.addView(masterSwitch)
        root.addView(
            toggleRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 12)
            }
        )

        // 2. Palkkatapa ja summa
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
        }
        val btnMonthly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_monthly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnHourly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_hourly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        modeRow.addView(btnMonthly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        modeRow.addView(btnHourly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f))
        contentContainer.addView(modeRow)

        val lblAmount = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        contentContainer.addView(lblAmount)

        val editAmount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            if (initialVal > 0.0) {
                val sep = ShiftDomainUtils.decimalSeparator(en)
                setText(String.format(Locale.US, "%.2f", initialVal).replace(".", sep))
            }
        }
        contentContainer.addView(editAmount, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 8) })

        val divisorSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        val editDivisor = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
            setText(initialDiv.toString())
        }
        divisorSection.addView(editDivisor, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 4) })

        val tvDivisorHint = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
        }
        divisorSection.addView(tvDivisorHint)

        // 3. Oletustyöaika-%
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_work_pct_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val workPctPresets = listOf(100, 80, 75, 60, 50)
        val workPctButtons = ArrayList<Pair<Int?, Button>>()
        val tvWorkPctPreview = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
        }
        fun updateLivePreviews() {
            val parsedAmt = ShiftDomainUtils.parsePositiveDecimal(editAmount.text?.toString())
            val divVal = (editDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
            tvDivisorHint.text = if (parsedAmt != null && divVal > 0) {
                val hourlyPreview = parsedAmt / divVal.toDouble()
                DemoModeHelper.str(
                    context,
                    R.string.salary_divisor_hourly_preview,
                    ShiftAllowanceHelper.formatEuros(hourlyPreview, en)
                )
            } else {
                DemoModeHelper.str(context, R.string.allowance_salary_divisor_hint)
            }
            tvWorkPctPreview.text = if (selectedWorkPct < 100 && parsedAmt != null) {
                val payable = parsedAmt * (selectedWorkPct / 100.0)
                DemoModeHelper.str(
                    context,
                    R.string.allowance_work_pct_preview_part,
                    selectedWorkPct,
                    ShiftAllowanceHelper.formatEuros(payable, en)
                )
            } else {
                DemoModeHelper.str(context, R.string.allowance_work_pct_preview_full)
            }
        }
        fun updateWorkPctStyles() {
            val isPreset = selectedWorkPct in workPctPresets
            for ((pctVal, btn) in workPctButtons) {
                val active = if (pctVal != null) pctVal == selectedWorkPct else !isPreset
                if (pctVal == null) {
                    btn.text = if (!isPreset) "$selectedWorkPct %" else DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                }
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            updateLivePreviews()
        }
        val workRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val workRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        val workChipEntries: List<Int?> = workPctPresets + listOf<Int?>(null)
        workChipEntries.forEachIndexed { idx, pctVal ->
            val btn = Button(context).apply {
                text = if (pctVal != null) "$pctVal %" else DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2))
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 34)
                maxLines = 1
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    if (pctVal != null) {
                        selectedWorkPct = pctVal
                        updateWorkPctStyles()
                    } else {
                        showCustomWorkPercentDialog(context, selectedWorkPct) { picked ->
                            selectedWorkPct = picked
                            updateWorkPctStyles()
                        }
                    }
                }
            }
            workPctButtons.add(pctVal to btn)
            val targetRow = if (idx < 3) workRow1 else workRow2
            val isLastInRow = (idx == 2 || idx == workChipEntries.lastIndex)
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 34), 1f).apply {
                    if (!isLastInRow) marginEnd = UiStyleHelper.dp(context, 6)
                }
            )
        }
        editAmount.doAfterTextChanged { updateLivePreviews() }
        editDivisor.doAfterTextChanged { updateLivePreviews() }
        updateWorkPctStyles()
        divisorSection.addView(workRow1)
        divisorSection.addView(workRow2)
        divisorSection.addView(tvWorkPctPreview)

        // 4. Lomaraha & maksukuukausi
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val bonusChoices = listOf(
            ShiftAllowanceHelper.HOLIDAY_BONUS_NONE to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_none),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_4),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_5),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_6),
            ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_priv_50)
        )
        val bonusButtons = ArrayList<Pair<String, Button>>()
        val bonusMonthSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun updateBonusChipStyles() {
            for ((key, btn) in bonusButtons) {
                val active = key == selectedBonusMode
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            bonusMonthSection.visibility = if (selectedBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        val bonusRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val bonusRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        bonusChoices.forEachIndexed { idx, (key, label) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2))
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 34)
                maxLines = 1
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedBonusMode = key
                    updateBonusChipStyles()
                }
            }
            bonusButtons.add(key to btn)
            val targetRow = if (idx < 3) bonusRow1 else bonusRow2
            val isLastInRow = (idx == 2 || idx == bonusChoices.lastIndex)
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 34), 1f).apply {
                    if (!isLastInRow) marginEnd = UiStyleHelper.dp(context, 6)
                }
            )
        }
        val shortMonthNames = DemoModeHelper.strArray(context, R.array.months_short)
        val bonusMonthPresets = listOf(6, 7, 8)
        val bonusMonthButtons = ArrayList<Pair<Int?, Button>>()
        fun updateBonusMonthChipStyles() {
            val isPreset = selectedBonusMonth in bonusMonthPresets
            for ((mVal, btn) in bonusMonthButtons) {
                val active = if (mVal != null) mVal == selectedBonusMonth else !isPreset
                if (mVal == null) {
                    btn.text = if (!isPreset) {
                        shortMonthNames.getOrElse(selectedBonusMonth - 1) { selectedBonusMonth.toString() }
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                    }
                }
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        bonusMonthSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_month_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 6))
            }
        )
        val bonusMonthRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        val bonusMonthEntries: List<Int?> = bonusMonthPresets + listOf<Int?>(null)
        bonusMonthEntries.forEachIndexed { idx, mVal ->
            val btn = Button(context).apply {
                text = if (mVal != null) {
                    shortMonthNames.getOrElse(mVal - 1) { mVal.toString() }
                } else {
                    DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                }
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 2))
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 34)
                maxLines = 1
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    if (mVal != null) {
                        selectedBonusMonth = mVal
                        updateBonusMonthChipStyles()
                    } else {
                        showHolidayBonusMonthPickerDialog(context, selectedBonusMonth) { picked ->
                            selectedBonusMonth = picked
                            updateBonusMonthChipStyles()
                        }
                    }
                }
            }
            bonusMonthButtons.add(mVal to btn)
            bonusMonthRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 34), 1f).apply {
                    if (idx < bonusMonthEntries.lastIndex) marginEnd = UiStyleHelper.dp(context, 6)
                }
            )
        }
        bonusMonthSection.addView(bonusMonthRow)
        updateBonusMonthChipStyles()

        updateBonusChipStyles()
        divisorSection.addView(bonusRow1)
        divisorSection.addView(bonusRow2)
        divisorSection.addView(bonusMonthSection)
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            }
        )
        contentContainer.addView(divisorSection)

        // 4b. Veroprosentti ja nettoarvio (valinnainen, toimii sekä kuukausi- että tuntipalkalle)
        val taxSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
        }
        taxSection.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = UiStyleHelper.dp(context, 2)
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )
        taxSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_section_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        val decSep = ShiftDomainUtils.decimalSeparator(en)
        val editTaxPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.salary_tax_input_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
            UiStyleHelper.applyTabularNums(this)
            if (initialTaxPct != null) {
                setText(ShiftDomainUtils.formatDecimal(initialTaxPct, en, 1).replace(" ", ""))
            }
        }
        taxSection.addView(
            editTaxPct,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )

        val statutoryBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialTaxPct != null) View.VISIBLE else View.GONE
        }
        val statutoryToggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
        }
        val statTextCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        statTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_statutory_toggle_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        statTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_statutory_toggle_sub)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
            }
        )
        val editStatutoryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), 0, 0)
            visibility = if (includeStatutoryState) View.VISIBLE else View.GONE
        }
        val editStatutoryPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "8${decSep}0"
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, altBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            setText(ShiftDomainUtils.formatDecimal(initialStatutoryPct, en, 1).replace(" ", ""))
        }
        editStatutoryRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_statutory_pct_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        editStatutoryRow.addView(editStatutoryPct, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 78), LinearLayout.LayoutParams.WRAP_CONTENT))
        editStatutoryRow.addView(
            TextView(context).apply {
                text = "%"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(UiStyleHelper.dp(context, 6), 0, UiStyleHelper.dp(context, 2), 0)
            }
        )

        val editUnionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), 0, 0)
        }
        val editUnionPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = if (unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) "12${decSep}00" else "1${decSep}2"
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, altBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            if (initialUnionVal > 0.0) {
                val decs = if (unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) 2 else 1
                setText(ShiftDomainUtils.formatDecimal(initialUnionVal, en, decs).replace(" ", ""))
            }
        }
        lateinit var btnUnionModeToggle: Button
        editUnionRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_union_pct_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        editUnionRow.addView(editUnionPct, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 74), LinearLayout.LayoutParams.WRAP_CONTENT))
        btnUnionModeToggle = Button(context).apply {
            text = if (unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                DemoModeHelper.str(context, R.string.salary_union_mode_fixed)
            } else {
                "%"
            }
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
            minWidth = 0
            minimumWidth = UiStyleHelper.dp(context, 48)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 34)
            setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
            UiStyleHelper.applyTabularNums(this)
        }
        editUnionRow.addView(
            btnUnionModeToggle,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, UiStyleHelper.dp(context, 34)).apply {
                marginStart = UiStyleHelper.dp(context, 6)
            }
        )

        val tvTaxPreview = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, UiStyleHelper.dp(context, 5), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }

        fun updateTaxPreview() {
            val rawTax = editTaxPct.text?.toString().orEmpty().trim()
            val parsedTax = ShiftDomainUtils.parsePositiveDecimal(rawTax)
                ?.takeIf { it <= ShiftAllowanceHelper.MAX_TAX_PERCENT }
            if (parsedTax == null) {
                statutoryBox.visibility = View.GONE
                tvTaxPreview.text = DemoModeHelper.str(context, R.string.salary_tax_empty_hint)
                return
            }
            statutoryBox.visibility = View.VISIBLE
            editStatutoryRow.visibility = if (includeStatutoryState) View.VISIBLE else View.GONE
            val parsedStat = editStatutoryPct.text?.toString().orEmpty().trim()
                .replace(",", ".")
                .toDoubleOrNull()
                ?.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceIn(0.0, ShiftAllowanceHelper.MAX_STATUTORY_DEDUCTIONS_PERCENT)
                ?: ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
            val isFixedUnion = unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            val maxUnionVal = if (isFixedUnion) {
                ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS
            } else {
                ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
            }
            val parsedUnionRaw = editUnionPct.text?.toString().orEmpty().trim()
                .replace(",", ".")
                .toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 && it <= maxUnionVal }
                ?: 0.0
            val unionPctEff = if (!isFixedUnion) parsedUnionRaw else 0.0
            val unionFixedEff = if (isFixedUnion) parsedUnionRaw else 0.0
            val statEff = if (includeStatutoryState) parsedStat else 0.0
            val totalDed = (parsedTax + statEff + unionPctEff)
                .coerceIn(0.1, ShiftAllowanceHelper.MAX_TOTAL_DEDUCTION_PERCENT)
            val keepPct = (100.0 - totalDed).coerceAtLeast(0.0)
            val totalStr = ShiftDomainUtils.formatDecimal(totalDed, en, 1)
            val taxStr = ShiftDomainUtils.formatDecimal(parsedTax, en, 1)
            val keepStr = ShiftDomainUtils.formatDecimal(keepPct, en, 1)
            tvTaxPreview.text = when {
                unionFixedEff > 0.0 -> {
                    val bParts = ArrayList<String>(2)
                    bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_tax, taxStr))
                    if (statEff > 0.0) {
                        val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                        bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_statutory, statStr))
                    }
                    val fixedStr = "${ShiftAllowanceHelper.formatEuros(unionFixedEff, en)}/${if (en) "mo" else "kk"}"
                    DemoModeHelper.str(
                        context,
                        R.string.salary_tax_preview_fixed_union,
                        totalStr,
                        bParts.joinToString(" + "),
                        fixedStr,
                        keepStr
                    )
                }
                unionPctEff > 0.0 -> {
                    val bParts = ArrayList<String>(3)
                    bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_tax, taxStr))
                    if (statEff > 0.0) {
                        val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                        bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_statutory, statStr))
                    }
                    val unionStr = ShiftDomainUtils.formatDecimal(unionPctEff, en, 1)
                    bParts.add(DemoModeHelper.str(context, R.string.salary_ded_part_union, unionStr))
                    DemoModeHelper.str(
                        context,
                        R.string.salary_tax_preview_breakdown,
                        totalStr,
                        bParts.joinToString(" + "),
                        keepStr
                    )
                }
                statEff > 0.0 -> {
                    val statStr = ShiftDomainUtils.formatDecimal(statEff, en, 1)
                    DemoModeHelper.str(
                        context,
                        R.string.salary_tax_preview_with_statutory,
                        totalStr,
                        taxStr,
                        statStr,
                        keepStr
                    )
                }
                else -> DemoModeHelper.str(
                    context,
                    R.string.salary_tax_preview_tax_only,
                    totalStr,
                    keepStr
                )
            }
        }

        val statutorySwitch = Switch(context).apply {
            isChecked = includeStatutoryState
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    accentColor,
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchThumbOffHex(context))
                )
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOnHex(context)),
                    UiStyleHelper.parseColorCached(UiStyleHelper.switchTrackOffHex(context))
                )
            )
            setOnCheckedChangeListener { swView, checked ->
                UiStyleHelper.performTickHaptic(swView)
                includeStatutoryState = checked
                updateTaxPreview()
            }
        }
        statutoryToggleRow.setOnClickListener { statutorySwitch.isChecked = !statutorySwitch.isChecked }
        statutoryToggleRow.addView(statTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        statutoryToggleRow.addView(statutorySwitch)
        statutoryBox.addView(statutoryToggleRow)
        statutoryBox.addView(editStatutoryRow)
        statutoryBox.addView(editUnionRow)

        editTaxPct.doAfterTextChanged { updateTaxPreview() }
        editStatutoryPct.doAfterTextChanged { updateTaxPreview() }
        btnUnionModeToggle.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            unionFeeModeState = if (unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT
            } else {
                ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            }
            val nowFixed = unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            btnUnionModeToggle.text = if (nowFixed) {
                DemoModeHelper.str(context, R.string.salary_union_mode_fixed)
            } else {
                "%"
            }
            editUnionPct.hint = if (nowFixed) "12${decSep}00" else "1${decSep}2"
            updateTaxPreview()
        }
        editUnionPct.doAfterTextChanged { updateTaxPreview() }
        taxSection.addView(statutoryBox)
        taxSection.addView(tvTaxPreview)
        updateTaxPreview()
        contentContainer.addView(taxSection)

        // 4c. Palkanmaksupäivä ja lisien maksuaikataulu (valinnainen)
        val paydaySection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
        }
        paydaySection.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = UiStyleHelper.dp(context, 2)
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )
        paydaySection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.payday_section_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val paydayRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val paydayPresets = listOf(
            ShiftAllowanceHelper.PAYDAY_OFF,
            ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY,
            ShiftAllowanceHelper.PAYDAY_MONTH_END,
            -1 // Muu…
        )
        val paydayButtons = ArrayList<Pair<Int, Button>>()
        val payoutRuleBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (selectedPaydayDay > ShiftAllowanceHelper.PAYDAY_OFF) View.VISIBLE else View.GONE
        }
        val tvPaydayPreview = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        val payoutRuleRows = ArrayList<Triple<String, LinearLayout, Pair<TextView, TextView>>>()

        fun updatePaydayUi() {
            val isCustomDay = selectedPaydayDay in 1..31 && selectedPaydayDay != ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY
            for ((code, btn) in paydayButtons) {
                val active = when (code) {
                    -1 -> isCustomDay
                    else -> selectedPaydayDay == code
                }
                if (code == -1) {
                    btn.text = if (isCustomDay) {
                        DemoModeHelper.str(context, R.string.payday_opt_day_n, selectedPaydayDay)
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                    }
                }
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            val enabled = selectedPaydayDay > ShiftAllowanceHelper.PAYDAY_OFF
            payoutRuleBox.visibility = if (enabled) View.VISIBLE else View.GONE
            for ((ruleKey, rowView, texts) in payoutRuleRows) {
                val active = selectedPayoutRule == ruleKey
                rowView.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, altBg, 10f)
                }
                texts.first.setTextColor(if (active) infoFgColor else primaryColor)
                texts.second.setTextColor(if (active) infoFgColor else mutedColor)
            }
            if (!enabled) {
                tvPaydayPreview.text = DemoModeHelper.str(context, R.string.payday_empty_hint)
            } else {
                val nowYm = YearMonth.now()
                val exDate = ShiftAllowanceHelper.resolvePaydayForMonth(nowYm, selectedPaydayDay)
                val dateStr = exDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE).orEmpty()
                tvPaydayPreview.text = DemoModeHelper.str(context, R.string.payday_preview_example, dateStr)
            }
        }

        paydayPresets.forEachIndexed { idx, code ->
            val label = when (code) {
                ShiftAllowanceHelper.PAYDAY_OFF -> DemoModeHelper.str(context, R.string.payday_opt_off)
                ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY -> DemoModeHelper.str(context, R.string.payday_opt_day_n, 15)
                ShiftAllowanceHelper.PAYDAY_MONTH_END -> DemoModeHelper.str(context, R.string.payday_opt_month_end)
                else -> DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
            }
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 2))
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 34)
                maxLines = 1
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    if (code == -1) {
                        val curDay = if (selectedPaydayDay in 1..31) selectedPaydayDay else ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY
                        showCustomPaydayDayDialog(context, curDay) { picked ->
                            selectedPaydayDay = picked
                            updatePaydayUi()
                        }
                    } else {
                        selectedPaydayDay = code
                        updatePaydayUi()
                    }
                }
            }
            paydayButtons.add(code to btn)
            paydayRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 34), 1f).apply {
                    if (idx < paydayPresets.lastIndex) marginEnd = UiStyleHelper.dp(context, 5)
                }
            )
        }
        paydaySection.addView(paydayRow)

        payoutRuleBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.payout_rule_section_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 5))
            }
        )
        val ruleDefs = listOf(
            Triple(
                ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
                R.string.payout_rule_next_month_title,
                R.string.payout_rule_next_month_sub
            ),
            Triple(
                ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END,
                R.string.payout_rule_month_end_title,
                R.string.payout_rule_month_end_sub
            ),
            Triple(
                ShiftAllowanceHelper.PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG,
                R.string.payout_rule_min_lag_title,
                R.string.payout_rule_min_lag_sub
            )
        )
        for ((ruleKey, titleRes, subRes) in ruleDefs) {
            val rBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedPayoutRule = ruleKey
                    updatePaydayUi()
                }
            }
            val tvT = TextView(context).apply {
                text = DemoModeHelper.str(context, titleRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
            val tvS = TextView(context).apply {
                text = DemoModeHelper.str(context, subRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
            }
            rBox.addView(tvT)
            rBox.addView(tvS)
            payoutRuleRows.add(Triple(ruleKey, rBox, tvT to tvS))
            payoutRuleBox.addView(
                rBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 5)
                }
            )
        }
        paydaySection.addView(payoutRuleBox)
        paydaySection.addView(tvPaydayPreview)
        updatePaydayUi()
        contentContainer.addView(paydaySection)

        // 5. Palkkahistoria (näkee ja voi poistaa yksittäisiä merkintöjä tuhoamatta uudempia)
        val historySection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        fun populateHistorySection() {
            historySection.removeAllViews()
            val hist = ShiftAllowanceHelper.getSalaryHistory(context)
            if (hist.size <= 1 && (hist.isEmpty() || hist[0].effectiveFrom == EPOCH_DATE)) {
                historySection.visibility = View.GONE
                return
            }
            historySection.visibility = View.VISIBLE
            historySection.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = UiStyleHelper.dp(context, 2)
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
            historySection.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.salary_history_section_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
                }
            )
            for (entry in hist.sortedByDescending { it.effectiveFrom }) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 7))
                }
                val dateLbl = if (entry.effectiveFrom == EPOCH_DATE) {
                    DemoModeHelper.str(context, R.string.salary_history_initial_label)
                } else {
                    DemoModeHelper.str(
                        context,
                        R.string.salary_history_from_date,
                        entry.effectiveFrom.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                    )
                }
                val valStr = if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                    "${ShiftAllowanceHelper.formatEuros(entry.value, en)}/h"
                } else {
                    "${ShiftAllowanceHelper.formatEuros(entry.value, en)}/kk (÷ ${entry.monthlyDivisor})"
                }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(
                    TextView(context).apply {
                        text = valStr
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                col.addView(
                    TextView(context).apply {
                        text = dateLbl
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                if (hist.size > 1) {
                    r.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                            setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                ShiftAllowanceHelper.deleteSalaryHistoryEntry(context, entry.effectiveFrom)
                                mutatedLive = true
                                populateHistorySection()
                            }
                        }
                    )
                }
                historySection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }
        }
        populateHistorySection()
        contentContainer.addView(historySection)

        // 5b. Työaikaprosentin historia (toistaiseksi voimaan asetetut muutokset)
        val workHistSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        fun populateWorkHistorySection() {
            workHistSection.removeAllViews()
            val wh = ShiftAllowanceHelper.getWorkTimeHistory(context)
            if (selectedMode != ShiftAllowanceHelper.SALARY_MODE_MONTHLY ||
                (wh.size <= 1 && (wh.isEmpty() || wh[0].effectiveFrom == EPOCH_DATE))
            ) {
                workHistSection.visibility = View.GONE
                return
            }
            workHistSection.visibility = View.VISIBLE
            workHistSection.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = UiStyleHelper.dp(context, 2)
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
            workHistSection.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.work_pct_history_section_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
                }
            )
            for (entry in wh.sortedByDescending { it.effectiveFrom }) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 7))
                }
                val dateLbl = if (entry.effectiveFrom == EPOCH_DATE) {
                    DemoModeHelper.str(context, R.string.salary_history_initial_label)
                } else {
                    DemoModeHelper.str(
                        context,
                        R.string.salary_history_from_date,
                        entry.effectiveFrom.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                    )
                }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(
                    TextView(context).apply {
                        text = "${entry.percent} %"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                col.addView(
                    TextView(context).apply {
                        text = dateLbl
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                if (wh.size > 1) {
                    r.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                            setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                ShiftAllowanceHelper.deleteWorkTimeHistoryEntry(context, entry.effectiveFrom)
                                selectedWorkPct = ShiftAllowanceHelper.getDefaultWorkTimePercent(context)
                                updateWorkPctStyles()
                                mutatedLive = true
                                populateWorkHistorySection()
                            }
                        }
                    )
                }
                workHistSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }
        }
        contentContainer.addView(workHistSection)

        // 6. Jaksokohtaiset työaika-% -poikkeukset (hallinta yhdestä paikasta)
        val overridesSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        fun populateOverridesSection() {
            overridesSection.removeAllViews()
            val ovs = ShiftAllowanceHelper.getPeriodWorkPercentOverrides(context)
            if (ovs.isEmpty() || selectedMode != ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                overridesSection.visibility = View.GONE
                return
            }
            overridesSection.visibility = View.VISIBLE
            overridesSection.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = UiStyleHelper.dp(context, 2)
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
            hdr.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.salary_overrides_section_label, ovs.size)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (ovs.size >= 2) {
                hdr.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.salary_overrides_clear_all)
                        setTextColor(negFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            ShiftAllowanceHelper.clearPeriodWorkPercentOverrides(context)
                            mutatedLive = true
                            populateOverridesSection()
                        }
                    }
                )
            }
            overridesSection.addView(hdr, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            for ((pStart, pct) in ovs.entries.sortedByDescending { it.key }) {
                val pEnd = pStart.plusDays(20)
                val rangeText = "${pStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)}–${pEnd.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 7))
                }
                r.addView(
                    TextView(context).apply {
                        text = "$rangeText  •  $pct %"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                r.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                        setTextColor(negFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                        setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            ShiftAllowanceHelper.savePeriodWorkPercentOverride(context, pStart, null)
                            mutatedLive = true
                            populateOverridesSection()
                        }
                    }
                )
                overridesSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }
        }
        contentContainer.addView(overridesSection)

        // 6c. Jaksokohtaiset maksupäiväpoikkeukset (esim. vuodenvaihteen erillisajo)
        val payoutOverridesSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        fun populatePayoutOverridesSection() {
            payoutOverridesSection.removeAllViews()
            val ovs = ShiftAllowanceHelper.getPeriodPayoutOverrides(context)
            if (ovs.isEmpty()) {
                payoutOverridesSection.visibility = View.GONE
                return
            }
            payoutOverridesSection.visibility = View.VISIBLE
            payoutOverridesSection.addView(
                View(context).apply { setBackgroundColor(hairlineColor) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = UiStyleHelper.dp(context, 2)
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
            hdr.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.payout_overrides_section_label, ovs.size)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (ovs.size >= 2) {
                hdr.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.salary_overrides_clear_all)
                        setTextColor(negFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            ShiftAllowanceHelper.clearPeriodPayoutOverrides(context)
                            mutatedLive = true
                            populatePayoutOverridesSection()
                        }
                    }
                )
            }
            payoutOverridesSection.addView(hdr, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            for ((pStart, payDate) in ovs.entries.sortedByDescending { it.key }) {
                val pEnd = pStart.plusDays(20)
                val rangeText = "${pStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)}–${pEnd.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 7))
                }
                r.addView(
                    TextView(context).apply {
                        text = "$rangeText → ${payDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                r.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                        setTextColor(negFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
                        setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            ShiftAllowanceHelper.savePeriodPayoutOverride(context, pStart, null)
                            mutatedLive = true
                            populatePayoutOverridesSection()
                        }
                    }
                )
                payoutOverridesSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }
        }
        populatePayoutOverridesSection()
        contentContainer.addView(payoutOverridesSection)
        root.addView(contentContainer)

        fun updateModeUi() {
            val isMonthly = selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            btnMonthly.background = if (isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnMonthly.setTextColor(if (isMonthly) infoFgColor else secondaryColor)

            btnHourly.background = if (!isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnHourly.setTextColor(if (!isMonthly) infoFgColor else secondaryColor)

            lblAmount.text = DemoModeHelper.str(
                context,
                if (isMonthly) R.string.allowance_salary_amount_monthly else R.string.allowance_salary_amount_hourly
            )
            editAmount.hint = if (isMonthly) "2850" else "17,50"
            divisorSection.visibility = if (isMonthly) View.VISIBLE else View.GONE
            populateWorkHistorySection()
            populateOverridesSection()
            updateLivePreviews()
        }

        btnMonthly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            updateModeUi()
        }
        btnHourly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_HOURLY
            updateModeUi()
        }
        updateModeUi()

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        var savedAndClosed = false
        dialog.setOnDismissListener {
            if (mutatedLive && !savedAndClosed) {
                onSaved()
            }
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyleHelper.dp(context, 6), 0, 0)
        }
        if (initialVal > 0.0 || ShiftAllowanceHelper.getSalaryHistory(context).isNotEmpty()) {
            val btnClear = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                isAllCaps = false
                setTextColor(negFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, nBg, 10f, strokeHex = nBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    UiStyleHelper.showConfirmBottomSheet(
                        context = context,
                        header = DemoModeHelper.str(context, R.string.salary_clear_confirm_title),
                        message = DemoModeHelper.str(context, R.string.salary_clear_confirm_body),
                        positiveLabel = DemoModeHelper.str(context, R.string.allowance_salary_clear),
                        style = UiStyleHelper.ConfirmStyle.DANGER,
                        onPositive = {
                            ShiftAllowanceHelper.clearSalarySettings(context)
                            savedAndClosed = true
                            dialog.dismiss()
                            onSaved()
                        }
                    )
                }
            }
            actionRow.addView(btnClear, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                if (!enabledState) {
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, false)
                    savedAndClosed = true
                    dialog.dismiss()
                    onSaved()
                    return@setOnClickListener
                }
                val rawAmt = editAmount.text?.toString().orEmpty().trim()
                if (rawAmt.isEmpty()) {
                    // Tyhjä kenttä jättää toiminnon siististi pois käytöstä ilman virheilmoitusta
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, false)
                    savedAndClosed = true
                    dialog.dismiss()
                    onSaved()
                    return@setOnClickListener
                }
                val parsed = ShiftDomainUtils.parsePositiveDecimal(rawAmt)
                if (parsed == null) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_salary_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val div = editDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                    ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
                val rawTaxInput = editTaxPct.text?.toString().orEmpty().trim()
                val parsedTaxPct: Double? = if (rawTaxInput.isEmpty()) {
                    null
                } else {
                    val v = ShiftDomainUtils.parsePositiveDecimal(rawTaxInput)
                    if (v == null || v > ShiftAllowanceHelper.MAX_TAX_PERCENT) {
                        Toast.makeText(context, DemoModeHelper.str(context, R.string.salary_tax_invalid), Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    v
                }
                val parsedStatPct = editStatutoryPct.text?.toString().orEmpty().trim()
                    .replace(",", ".")
                    .toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.coerceIn(0.0, ShiftAllowanceHelper.MAX_STATUTORY_DEDUCTIONS_PERCENT)
                    ?: ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
                val rawUnionInput = editUnionPct.text?.toString().orEmpty().trim()
                val isFixedUnionSave = unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
                val maxUnionSave = if (isFixedUnionSave) {
                    ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS
                } else {
                    ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
                }
                val parsedUnionPct: Double = if (parsedTaxPct == null || rawUnionInput.isEmpty()) {
                    0.0
                } else {
                    val u = rawUnionInput.replace(",", ".").toDoubleOrNull()
                    if (u == null || !u.isFinite() || u < 0.0 || u > maxUnionSave) {
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(
                                context,
                                if (isFixedUnionSave) R.string.salary_union_fixed_invalid else R.string.salary_union_invalid
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setOnClickListener
                    }
                    u
                }
                val changedExisting = initialVal > 0.0 && (
                    selectedMode != initialMode ||
                        abs(parsed - initialVal) >= 0.005 ||
                        (selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && div != initialDiv)
                    )
                val effectiveBonusMode = if (selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                    selectedBonusMode
                } else {
                    ShiftAllowanceHelper.HOLIDAY_BONUS_NONE
                }
                val effectiveWorkPctSave = if (selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                    selectedWorkPct
                } else {
                    ShiftAllowanceHelper.DEFAULT_WORK_TIME_PERCENT
                }
                if (changedExisting) {
                    savedAndClosed = true
                    dialog.dismiss()
                    showSalaryScopeConfirmDialog(context) { applyToOlder, effectiveFrom ->
                        ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, true)
                        if (applyToOlder) {
                            ShiftAllowanceHelper.saveSalarySettings(
                                context = context,
                                mode = selectedMode,
                                value = parsed,
                                monthlyDivisor = div,
                                applyToOlder = true
                            )
                        } else {
                            ShiftAllowanceHelper.upsertSalaryHistoryEntry(
                                context = context,
                                entry = SalaryHistoryEntry(
                                    effectiveFrom = effectiveFrom,
                                    mode = selectedMode,
                                    value = parsed,
                                    monthlyDivisor = div.coerceIn(100, 220)
                                )
                            )
                        }
                        ShiftAllowanceHelper.saveDefaultWorkTimePercent(context, effectiveWorkPctSave)
                        ShiftAllowanceHelper.saveHolidayBonusMode(context, effectiveBonusMode)
                        ShiftAllowanceHelper.saveHolidayBonusMonth(context, selectedBonusMonth)
                        ShiftAllowanceHelper.savePaydaySettings(context, selectedPaydayDay, selectedPayoutRule)
                        ShiftAllowanceHelper.saveTaxSettings(context, parsedTaxPct, includeStatutoryState, parsedStatPct, parsedUnionPct, unionFeeModeState)
                        onSaved()
                    }
                } else {
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, true)
                    if (initialVal <= 0.0) {
                        ShiftAllowanceHelper.saveSalarySettings(
                            context = context,
                            mode = selectedMode,
                            value = parsed,
                            monthlyDivisor = div,
                            applyToOlder = true
                        )
                    }
                    ShiftAllowanceHelper.saveDefaultWorkTimePercent(context, effectiveWorkPctSave)
                    ShiftAllowanceHelper.saveHolidayBonusMode(context, effectiveBonusMode)
                    ShiftAllowanceHelper.saveHolidayBonusMonth(context, selectedBonusMonth)
                    ShiftAllowanceHelper.savePaydaySettings(context, selectedPaydayDay, selectedPayoutRule)
                    ShiftAllowanceHelper.saveTaxSettings(context, parsedTaxPct, includeStatutoryState, parsedStatPct, parsedUnionPct, unionFeeModeState)
                    savedAndClosed = true
                    dialog.dismiss()
                    onSaved()
                }
            }
        }
        actionRow.addView(btnSave, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f))
        root.addView(actionRow)
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        dialog.show()
    }

    private fun showSalaryScopeConfirmDialog(
        context: Context,
        onChoose: (applyToOlder: Boolean, effectiveFrom: LocalDate) -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val defaultStart = LocalDate.now().withDayOfMonth(1)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_scope_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_scope_body)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 14))
            }
        )

        val confirmDialog = UiStyleHelper.createBottomSheetDialog(context, root)

        val btnPickDate = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_scope_pick_date)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                confirmDialog.dismiss()
                val picker = DatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        val pickedDate = LocalDate.of(y, m + 1, d)
                        onChoose(false, pickedDate)
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(
                                context,
                                R.string.allowance_salary_effective_saved,
                                pickedDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    defaultStart.year,
                    defaultStart.monthValue - 1,
                    defaultStart.dayOfMonth
                )
                picker.setTitle(DemoModeHelper.str(context, R.string.allowance_salary_effective_date_title))
                picker.show()
            }
        }
        root.addView(
            btnPickDate,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        val btnUpdateOlder = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_scope_update_older)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                confirmDialog.dismiss()
                onChoose(true, defaultStart)
            }
        }
        root.addView(
            btnUpdateOlder,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44))
        )
        confirmDialog.show()
    }

    internal fun showCustomPaydayDayDialog(
        context: Context,
        currentDay: Int,
        onPicked: (Int) -> Unit
    ) {
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.payday_custom_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val editDay = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = DemoModeHelper.str(context, R.string.payday_custom_hint)
            setText(currentDay.coerceIn(1, 31).toString())
            setSelection(text.length)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(
            editDay,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnSet = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_custom_apply)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val v = editDay.text?.toString().orEmpty().trim().toIntOrNull()
                if (v == null || v !in 1..31) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.payday_custom_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                onPicked(v)
            }
        }
        root.addView(btnSet, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        dialog.show()
    }

    fun showPeriodPayoutDateDialog(
        context: Context,
        periodLabel: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        onSaved: () -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)

        val paydayDay = ShiftAllowanceHelper.getPaydayDay(context)
        if (paydayDay <= ShiftAllowanceHelper.PAYDAY_OFF) {
            show(context, onSaved)
            return
        }
        val payoutRule = ShiftAllowanceHelper.getPayoutRule(context)
        val defaultDate = ShiftAllowanceHelper.resolvePeriodPayoutDatePure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            paydayDay = paydayDay,
            payoutRule = payoutRule,
            overrides = emptyMap()
        ) ?: return
        val currentOverride = ShiftAllowanceHelper.getPeriodPayoutOverride(context, periodStart)
        val currentEffective = currentOverride ?: defaultDate
        val endMonthLastBday = ShiftAllowanceHelper.resolveBusinessDayOnOrBefore(YearMonth.from(periodEnd).atEndOfMonth())
        val nextMonthPayday = ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.from(periodEnd).plusMonths(1), paydayDay)
        val fmt = ShiftDomainUtils.FMT_DATE_SINGLE

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_payout_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_payout_dialog_sub, periodLabel, defaultDate.format(fmt))
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun addQuickOption(label: String, targetDate: LocalDate, isPrimary: Boolean = false) {
            val isSelected = currentEffective == targetDate
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextColor(
                    when {
                        isPrimary -> UiStyleHelper.onAccentColor()
                        isSelected -> infoFgColor
                        else -> secondaryColor
                    }
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                background = when {
                    isPrimary -> UiStyleHelper.primaryButtonBg(context, 11f)
                    isSelected -> UiStyleHelper.rippleHairlineBg(context, iBg, 11f, strokeHex = iBd)
                    else -> UiStyleHelper.rippleHairlineBg(context, btnBg, 11f)
                }
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val saveVal = if (targetDate == defaultDate) null else targetDate
                    ShiftAllowanceHelper.savePeriodPayoutOverride(context, periodStart, saveVal)
                    dialog.dismiss()
                    onSaved()
                }
            }
            root.addView(
                btn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
        }

        if (!endMonthLastBday.isBefore(periodEnd) && endMonthLastBday != defaultDate) {
            addQuickOption(
                DemoModeHelper.str(context, R.string.period_payout_opt_same_month_end, endMonthLastBday.format(fmt)),
                endMonthLastBday
            )
        }
        if (nextMonthPayday != null && nextMonthPayday != defaultDate) {
            addQuickOption(
                DemoModeHelper.str(context, R.string.period_payout_opt_next_month_payday, nextMonthPayday.format(fmt)),
                nextMonthPayday
            )
        }

        val btnPickCustom = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.period_payout_opt_pick_date)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 11f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
                val picker = DatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        val picked = LocalDate.of(y, m + 1, d)
                        val saveVal = if (picked == defaultDate) null else picked
                        ShiftAllowanceHelper.savePeriodPayoutOverride(context, periodStart, saveVal)
                        onSaved()
                    },
                    currentEffective.year,
                    currentEffective.monthValue - 1,
                    currentEffective.dayOfMonth
                )
                picker.setTitle(DemoModeHelper.str(context, R.string.period_payout_dialog_title))
                picker.show()
            }
        }
        root.addView(
            btnPickCustom,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        if (currentOverride != null) {
            addQuickOption(
                DemoModeHelper.str(context, R.string.period_payout_opt_reset_default, defaultDate.format(fmt)),
                defaultDate
            )
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_payout_dialog_note)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))
        )
        dialog.show()
    }

    private fun showCustomWorkPercentDialog(
        context: Context,
        currentPercent: Int,
        onPicked: (Int) -> Unit
    ) {
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_work_pct_custom_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val editPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = DemoModeHelper.str(context, R.string.allowance_work_pct_custom_hint)
            setText(currentPercent.toString())
            setSelection(text.length)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            editPct,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 12)
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnSet = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_custom_apply)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val v = editPct.text?.toString().orEmpty().trim().toIntOrNull()
                if (v == null || v !in ShiftAllowanceHelper.MIN_WORK_TIME_PERCENT..ShiftAllowanceHelper.MAX_WORK_TIME_PERCENT) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_work_pct_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                onPicked(v)
            }
        }
        root.addView(btnSet, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        dialog.show()
    }

    fun showPeriodWorkPercentDialog(
        context: Context,
        periodLabel: String,
        periodStart: LocalDate,
        suggestedPercent: Int? = null,
        onSaved: () -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)

        val baseForPeriod = ShiftAllowanceHelper.resolveBaseWorkTimePercentForDate(context, periodStart)
        val currentOverride = ShiftAllowanceHelper.getPeriodWorkPercentOverride(context, periodStart)
        val currentResolved = currentOverride ?: baseForPeriod
        var pickedPct = suggestedPercent?.coerceIn(
            ShiftAllowanceHelper.MIN_WORK_TIME_PERCENT,
            ShiftAllowanceHelper.MAX_WORK_TIME_PERCENT
        ) ?: currentResolved

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_work_pct_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_work_pct_dialog_sub, periodLabel, baseForPeriod)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        if (suggestedPercent != null && suggestedPercent != currentResolved) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(
                        context,
                        R.string.period_work_pct_mismatch_dialog_banner,
                        suggestedPercent,
                        currentResolved
                    )
                    setTextColor(UiStyleHelper.parseColorCached(wFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, wBg, 10f, wBd)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8))
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val presets = listOf(100, 80, 75, 60, 50)
        val chipButtons = ArrayList<Pair<Int?, Button>>()
        lateinit var btnApplyOnce: Button
        lateinit var btnApplyPermanent: Button
        val periodStartText = periodStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)

        fun refreshSelectionUi() {
            val isPreset = pickedPct in presets
            for ((pctVal, b) in chipButtons) {
                val active = if (pctVal != null) pctVal == pickedPct else !isPreset
                if (pctVal == null) {
                    b.text = if (!isPreset) "$pickedPct %" else DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                }
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                b.setTextColor(if (active) infoFgColor else secondaryColor)
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                }
            }
            btnApplyOnce.text = DemoModeHelper.str(context, R.string.period_work_pct_apply_temp_btn, pickedPct)
            btnApplyPermanent.text = DemoModeHelper.str(context, R.string.period_work_pct_apply_perm_btn, pickedPct, periodStartText)
        }

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
        }
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
        }
        val entries: List<Int?> = presets + listOf<Int?>(null)
        entries.forEachIndexed { idx, pctVal ->
            val btn = Button(context).apply {
                text = if (pctVal != null) "$pctVal %" else DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    if (pctVal != null) {
                        pickedPct = pctVal
                        refreshSelectionUi()
                    } else {
                        showCustomWorkPercentDialog(context, pickedPct) { picked ->
                            pickedPct = picked
                            refreshSelectionUi()
                        }
                    }
                }
            }
            chipButtons.add(pctVal to btn)
            val targetRow = if (idx < 3) row1 else row2
            val isLast = (idx == 2 || idx == entries.lastIndex)
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 40), 1f).apply {
                    if (!isLast) marginEnd = UiStyleHelper.dp(context, 8)
                }
            )
        }
        root.addView(row1)
        root.addView(row2)

        btnApplyOnce = Button(context).apply {
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ShiftAllowanceHelper.savePeriodWorkPercentOverride(context, periodStart, pickedPct)
                dialog.dismiss()
                onSaved()
            }
        }
        root.addView(
            btnApplyOnce,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        btnApplyPermanent = Button(context).apply {
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ShiftAllowanceHelper.saveWorkTimePercentFromPeriod(context, periodStart, pickedPct)
                dialog.dismiss()
                onSaved()
            }
        }
        root.addView(
            btnApplyPermanent,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )
        refreshSelectionUi()

        if (suggestedPercent != null && suggestedPercent != currentResolved) {
            val btnKeepCurrent = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.period_work_pct_keep_dismiss_btn, currentResolved)
                isAllCaps = false
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    ShiftAllowanceHelper.dismissWorkPercentHint(context, periodStart)
                    dialog.dismiss()
                    onSaved()
                }
            }
            root.addView(
                btnKeepCurrent,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 38)).apply {
                    bottomMargin = UiStyleHelper.dp(context, 6)
                }
            )
        } else if (currentOverride != null) {
            val btnReset = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.period_work_pct_reset_default, baseForPeriod)
                isAllCaps = false
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    ShiftAllowanceHelper.savePeriodWorkPercentOverride(context, periodStart, null)
                    dialog.dismiss()
                    onSaved()
                }
            }
            root.addView(
                btnReset,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                    bottomMargin = UiStyleHelper.dp(context, 6)
                }
            )
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.period_work_pct_dialog_note)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 6))
            }
        )
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))
        )
        dialog.show()
    }

    private fun showHolidayBonusMonthPickerDialog(
        context: Context,
        currentMonth: Int,
        onPicked: (Int) -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val months = DemoModeHelper.strArray(context, R.array.months_full)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_month_picker_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        for (rowIdx in 0 until 4) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
            for (colIdx in 0 until 3) {
                val monthNum = rowIdx * 3 + colIdx + 1
                val active = monthNum == currentMonth
                val btn = Button(context).apply {
                    text = months.getOrElse(monthNum - 1) { monthNum.toString() }
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (active) UiStyleHelper.parseColorCached(iFg) else secondaryColor)
                    background = if (active) {
                        UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    }
                    setPadding(UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 4), 0)
                    maxLines = 1
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        dialog.dismiss()
                        onPicked(monthNum)
                    }
                }
                row.addView(
                    btn,
                    LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 40), 1f).apply {
                        if (colIdx < 2) marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
            }
            root.addView(row)
        }
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))
        )
        dialog.show()
    }
}
