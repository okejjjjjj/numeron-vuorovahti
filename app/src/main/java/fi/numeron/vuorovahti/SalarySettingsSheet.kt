package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * Keskitetty palkan, työaikaprosentin, palkkahistorian, jaksopoikkeusten ja lomarahan
 * asetussheet. Pääkytkimellä koko palkan euroarvioinnin voi kytkeä kokonaan pois päältä
 * (säilyttäen tallennetut arvot tai tyhjentäen ne kokonaan).
 */
internal object SalarySettingsSheet {

    private val EPOCH_DATE: LocalDate get() = ShiftAllowanceHelper.EPOCH_DATE

    private class CollapsibleSectionHolder(
        val card: LinearLayout,
        val headerRow: LinearLayout,
        val titleTv: TextView,
        val summaryTv: TextView,
        val chevronIv: ImageView,
        val body: LinearLayout,
        var expanded: Boolean
    )

    fun show(context: Context, onSaved: () -> Unit) =
        show(context, expandTaxCard = false, onSaved = onSaved)

    fun show(context: Context, expandTaxCard: Boolean, onSaved: () -> Unit) {
        val en = DemoModeHelper.isEnglish(context)
        val surfaceBg = UiStyleHelper.cardHex(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)
        val negFgColor = UiStyleHelper.parseColorCached(nFg)
        val posFgColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val activeEntry = ShiftAllowanceHelper.getCurrentEffectiveSalary(context)
        var initialMode = activeEntry?.mode ?: ShiftAllowanceHelper.getSalaryMode(context)
        var selectedMode = initialMode
        var initialVal = activeEntry?.value ?: ShiftAllowanceHelper.getSalaryValue(context)
        var initialDiv = activeEntry?.monthlyDivisor ?: ShiftAllowanceHelper.getMonthlyDivisor(context)
        var selectedWorkPct = ShiftAllowanceHelper.getDefaultWorkTimePercent(context)
        var selectedBonusMode = ShiftAllowanceHelper.getHolidayBonusMode(context)
        var selectedBonusMonth = ShiftAllowanceHelper.getHolidayBonusMonth(context)
        var selectedServiceStartDate: LocalDate? = ShiftAllowanceHelper.getServiceStartDate(context)
        var autoExpBonusState = ShiftAllowanceHelper.isAutoExperienceBonusEnabled(context)
        var serviceInputMode = 0 // 0=työsuhteen alkupäivä, 1=kertynyt palvelusaika viitepäivänä
        var serviceDurationRefDate = LocalDate.now()
        var refreshServiceUiRef: (() -> Unit)? = null
        var refreshBonusChipsRef: (() -> Unit)? = null
        var selectedPaydayDay = ShiftAllowanceHelper.getPaydayDay(context)
        var selectedPayoutRule = ShiftAllowanceHelper.getPayoutRule(context)
        var initialTaxPct = ShiftAllowanceHelper.getTaxPercent(context)
        var includeStatutoryState = ShiftAllowanceHelper.isIncludeStatutoryDeductions(context)
        val initialStatutoryPct = ShiftAllowanceHelper.getStatutoryDeductionsPercent(context)
        var unionFeeModeState = ShiftAllowanceHelper.getUnionFeeMode(context)
        val initialUnionVal = ShiftAllowanceHelper.getUnionFeeRawValue(context)
        var initialIncomeLimit = ShiftAllowanceHelper.getTaxIncomeLimitEuros(context)
        var selectedTesProfile = ShiftAllowanceHelper.getTesProfile(context)
        val initialCustomRules = ShiftAllowanceHelper.getStoredCustomRules(context)
            ?: ShiftAllowanceHelper.presetRulesForProfile(
                if (selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_CUSTOM) ShiftAllowanceHelper.TES_PROFILE_SOTE else selectedTesProfile
            ).copy(profileKey = ShiftAllowanceHelper.TES_PROFILE_CUSTOM, isCustom = true)
        var customRateModeState = initialCustomRules.rateMode
        var customEveStartState = initialCustomRules.eveStartHour
        var enabledState = ShiftAllowanceHelper.isSalaryEstimatesEnabled(context)
        var mutatedLive = false

        fun createCollapsibleCard(
            titleText: String,
            initialExpanded: Boolean,
            initialSummary: String = ""
        ): CollapsibleSectionHolder {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.cardCornerAccentBg(
                    context = context,
                    fillHex = altBg,
                    radiusDp = 14f,
                    accentHex = accentHex,
                    strong = false
                )
                setPadding(UiStyleHelper.dp(context, 13), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 13), UiStyleHelper.dp(context, 11))
            }
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 2))
            }
            val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val titleTv = TextView(context).apply {
                text = titleText
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
            val summaryTv = TextView(context).apply {
                text = initialSummary
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
                visibility = if (initialSummary.isNotEmpty()) View.VISIBLE else View.GONE
                UiStyleHelper.applyTabularNums(this)
            }
            textCol.addView(titleTv)
            textCol.addView(summaryTv)
            val chevronIv = ImageView(context).apply {
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, mutedHex, 18))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                rotation = if (initialExpanded) 180f else 0f
            }
            headerRow.addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = UiStyleHelper.dp(context, 8)
                }
            )
            headerRow.addView(chevronIv, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 22), UiStyleHelper.dp(context, 22)))
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (initialExpanded) View.VISIBLE else View.GONE
                setPadding(0, UiStyleHelper.dp(context, 8), 0, 0)
            }
            card.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            card.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            val holder = CollapsibleSectionHolder(card, headerRow, titleTv, summaryTv, chevronIv, body, initialExpanded)
            headerRow.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                holder.expanded = !holder.expanded
                UiStyleHelper.beginSmoothLayoutTransition((card.parent as? android.view.ViewGroup) ?: card, 170L)
                body.visibility = if (holder.expanded) View.VISIBLE else View.GONE
                val targetRot = if (holder.expanded) 180f else 0f
                if (animEnabled) {
                    chevronIv.animate().rotation(targetRot).setDuration(150L).start()
                } else {
                    chevronIv.rotation = targetRot
                }
            }
            return holder
        }

        fun createNestedAccordion(initialTitle: String): CollapsibleSectionHolder {
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
            }
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleTransparentBg(context, 6f)
            }
            val titleTv = TextView(context).apply {
                text = initialTitle
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
            val summaryTv = TextView(context).apply { visibility = View.GONE }
            val chevronIv = ImageView(context).apply {
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, mutedHex, 16))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                rotation = 0f
            }
            headerRow.addView(
                titleTv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = UiStyleHelper.dp(context, 6)
                }
            )
            headerRow.addView(chevronIv, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 20)))
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(0, UiStyleHelper.dp(context, 8), 0, 0)
            }
            wrap.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            wrap.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            val holder = CollapsibleSectionHolder(wrap, headerRow, titleTv, summaryTv, chevronIv, body, false)
            headerRow.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                holder.expanded = !holder.expanded
                UiStyleHelper.beginSmoothLayoutTransition((wrap.parent as? android.view.ViewGroup) ?: wrap, 160L)
                body.visibility = if (holder.expanded) View.VISIBLE else View.GONE
                val targetRot = if (holder.expanded) 180f else 0f
                if (animEnabled) {
                    chevronIv.animate().rotation(targetRot).setDuration(140L).start()
                } else {
                    chevronIv.rotation = targetRot
                }
            }
            return holder
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 18), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 18), UiStyleHelper.dp(context, 8))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )

        // 0. Kiinteä pääkytkin yläreunassa (ON / OFF)
        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 4))
        }
        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.62f)
            .toInt()
            .coerceAtLeast(UiStyleHelper.dp(context, 240))
        val scroll = UiStyleHelper.createMaxHeightScrollView(
            context = context,
            maxHeightPx = maxScrollH,
            content = contentContainer,
            dynamicWindowReservePx = UiStyleHelper.dp(context, 195),
            minDynamicHeightPx = UiStyleHelper.dp(context, 140)
        )
        val scrollWrap = UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll)
        var refreshMasterVisRef: ((Boolean) -> Unit)? = null

        fun createDeleteChip(onClick: () -> Unit): TextView = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
            setTextColor(negFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, nBg, 8f, strokeHex = nBd)
            setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 4))
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onClick()
            }
        }

        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
        }
        val toggleTextCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        toggleTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_master_toggle_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        toggleTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_master_toggle_sub)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
            }
        )
        val masterSwitch = Switch(context).apply {
            isChecked = enabledState
            UiStyleHelper.applySwitchTheme(context, this)
            setOnCheckedChangeListener { swView, checked ->
                UiStyleHelper.performTickHaptic(swView)
                enabledState = checked
                refreshMasterVisRef?.invoke(true)
            }
        }
        toggleRow.setOnClickListener { masterSwitch.isChecked = !masterSwitch.isChecked }
        toggleRow.addView(toggleTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 10) })
        toggleRow.addView(masterSwitch)
        root.addView(
            toggleRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        // =====================================================================
        // KORTTI 1: PERUSPALKKA JA TYÖAIKA (aina auki ylimpänä)
        // =====================================================================
        val baseCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = accentHex,
                strong = false
            )
            setPadding(UiStyleHelper.dp(context, 13), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 13), UiStyleHelper.dp(context, 11))
        }
        baseCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_card_base_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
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
        modeRow.addView(btnMonthly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 36), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        modeRow.addView(btnHourly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 36), 1f))
        baseCard.addView(modeRow)

        val lblAmount = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        baseCard.addView(lblAmount)

        val editAmount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9))
            UiStyleHelper.applyTabularNums(this)
            if (initialVal > 0.0) {
                val sep = ShiftDomainUtils.decimalSeparator(en)
                setText(String.format(Locale.US, "%.2f", initialVal).replace(".", sep))
            }
        }
        baseCard.addView(
            editAmount,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        val divisorSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var divisorExpanded = initialDiv != ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR

        val divisorSummaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 6f)
            setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 6))
        }
        val tvDivisorHint = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        val tvDivisorExpHint = TextView(context).apply {
            setTextColor(posFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        val divisorLeftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvDivisorHint)
            addView(tvDivisorExpHint)
        }
        val tvDivisorToggle = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
            UiStyleHelper.applyTabularNums(this)
        }
        divisorSummaryRow.addView(
            divisorLeftCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiStyleHelper.dp(context, 8)
            }
        )
        divisorSummaryRow.addView(tvDivisorToggle)
        divisorSection.addView(divisorSummaryRow)

        val divisorEditBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (divisorExpanded) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val divisorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 3))
        }
        divisorRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiStyleHelper.dp(context, 8)
            }
        )
        val editDivisor = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            setText(initialDiv.toString())
        }
        divisorRow.addView(editDivisor, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 78), LinearLayout.LayoutParams.WRAP_CONTENT))
        divisorEditBox.addView(divisorRow)
        divisorEditBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            }
        )
        divisorSection.addView(divisorEditBox)

        // Oletustyöaika-%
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
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            UiStyleHelper.applyTabularNums(this)
        }
        fun updateLivePreviews() {
            val isMonthly = selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            val supportsAutoExp = selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_SOTE ||
                selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_TPTES
            val autoExpActive = isMonthly && autoExpBonusState && supportsAutoExp
            lblAmount.text = DemoModeHelper.str(
                context,
                when {
                    !isMonthly -> R.string.allowance_salary_amount_hourly
                    autoExpActive -> R.string.allowance_salary_amount_monthly_base
                    else -> R.string.allowance_salary_amount_monthly
                }
            )
            val expPctNow = if (autoExpActive) {
                ShiftAllowanceHelper.resolveExperienceBonusPercentPure(
                    serviceStart = selectedServiceStartDate,
                    date = LocalDate.now(),
                    tesProfile = selectedTesProfile,
                    enabled = true
                )
            } else {
                0.0
            }
            val parsedAmt = ShiftDomainUtils.parsePositiveDecimal(editAmount.text?.toString())
            val divVal = (editDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
            tvDivisorToggle.text = DemoModeHelper.str(
                context,
                R.string.salary_divisor_toggle_chip,
                divVal,
                if (divisorExpanded) "▴" else "▾"
            )
            if (parsedAmt != null && divVal > 0) {
                val hourlyPreview = parsedAmt / divVal.toDouble()
                tvDivisorHint.text = DemoModeHelper.str(
                    context,
                    R.string.salary_divisor_hourly_preview,
                    ShiftAllowanceHelper.formatEuros(hourlyPreview, en)
                )
                if (expPctNow > 0.0) {
                    val boostedHourly = (parsedAmt * (1.0 + expPctNow / 100.0)) / divVal.toDouble()
                    tvDivisorExpHint.text = DemoModeHelper.str(
                        context,
                        R.string.salary_divisor_hourly_exp_preview,
                        Math.round(expPctNow).toInt(),
                        ShiftAllowanceHelper.formatEuros(boostedHourly, en)
                    )
                    tvDivisorExpHint.visibility = View.VISIBLE
                } else {
                    tvDivisorExpHint.visibility = View.GONE
                }
            } else {
                tvDivisorHint.text = ""
                tvDivisorExpHint.visibility = View.GONE
            }
            tvWorkPctPreview.text = when {
                parsedAmt != null && expPctNow > 0.0 -> {
                    val payable = parsedAmt * (1.0 + expPctNow / 100.0) * (selectedWorkPct / 100.0)
                    DemoModeHelper.str(
                        context,
                        R.string.allowance_work_pct_preview_with_exp,
                        selectedWorkPct,
                        Math.round(expPctNow).toInt(),
                        ShiftAllowanceHelper.formatEuros(payable, en)
                    )
                }
                selectedWorkPct < 100 && parsedAmt != null -> {
                    val payable = parsedAmt * (selectedWorkPct / 100.0)
                    DemoModeHelper.str(
                        context,
                        R.string.allowance_work_pct_preview_part,
                        selectedWorkPct,
                        ShiftAllowanceHelper.formatEuros(payable, en)
                    )
                }
                else -> DemoModeHelper.str(context, R.string.allowance_work_pct_preview_full)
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
        editAmount.doAfterTextChanged { updateLivePreviews(); refreshServiceUiRef?.invoke() }
        divisorSummaryRow.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            divisorExpanded = !divisorExpanded
            UiStyleHelper.beginSmoothLayoutTransition(divisorSection, 150L)
            divisorEditBox.visibility = if (divisorExpanded) View.VISIBLE else View.GONE
            updateLivePreviews()
        }
        editDivisor.doAfterTextChanged { updateLivePreviews(); refreshServiceUiRef?.invoke() }
        updateWorkPctStyles()
        divisorSection.addView(workRow1)
        divisorSection.addView(workRow2)
        divisorSection.addView(tvWorkPctPreview)
        baseCard.addView(divisorSection)

        // Alaosio 1a (taitettava): Palkkahistoria
        val salaryHistAccordion = createNestedAccordion(DemoModeHelper.str(context, R.string.salary_history_section_label))
        var refreshModeUiRef: (() -> Unit)? = null
        fun syncCurrentSalaryInputsFromHistory() {
            val fresh = ShiftAllowanceHelper.getCurrentEffectiveSalary(context)
            if (fresh != null) {
                initialMode = fresh.mode
                selectedMode = fresh.mode
                initialVal = fresh.value
                initialDiv = fresh.monthlyDivisor
                editAmount.setText(ShiftDomainUtils.formatDecimal(fresh.value, en, 2).replace(" ", ""))
                editDivisor.setText(fresh.monthlyDivisor.toString())
                if (fresh.monthlyDivisor != ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR) {
                    divisorExpanded = true
                    divisorEditBox.visibility = View.VISIBLE
                }
                refreshModeUiRef?.invoke()
            }
        }
        fun populateHistorySection() {
            val host = salaryHistAccordion.body
            host.removeAllViews()
            val hist = ShiftAllowanceHelper.getSalaryHistory(context)
            val today = LocalDate.now()
            val activeNow = hist.lastOrNull { !it.effectiveFrom.isAfter(today) } ?: hist.firstOrNull()
            val baseTitle = DemoModeHelper.str(context, R.string.salary_history_section_label)
            salaryHistAccordion.titleTv.text = if (hist.isNotEmpty()) "$baseTitle (${hist.size})" else baseTitle

            fun openAddPastSalaryDialog(preferredDate: LocalDate? = null) {
                val curHist = ShiftAllowanceHelper.getSalaryHistory(context)
                val datedYears = curHist.mapNotNull { e -> e.effectiveFrom.takeUnless { d -> d == EPOCH_DATE }?.year }
                val suggestedYear = ((datedYears.minOrNull() ?: today.year) - 1).coerceAtLeast(2000)
                val startDate = preferredDate ?: LocalDate.of(suggestedYear, 1, 1)
                val epochOnlyCurrent = if (curHist.size == 1 && curHist[0].effectiveFrom == EPOCH_DATE) curHist[0] else null
                showSalaryHistoryEntryDialog(
                    context = context,
                    existing = null,
                    defaultMode = selectedMode,
                    defaultDivisor = editDivisor.text?.toString()?.trim()?.toIntOrNull()
                        ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR,
                    defaultFromDate = startDate,
                    pickerInitialDate = startDate,
                    epochOnlyCurrentEntry = epochOnlyCurrent
                ) { newEntry, movedCurrentDate, addAnother ->
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, true)
                    ShiftAllowanceHelper.addPastSalaryEntryWithCurrentStart(
                        context = context,
                        pastEntry = newEntry,
                        newCurrentEffectiveFrom = movedCurrentDate
                    )
                    mutatedLive = true
                    syncCurrentSalaryInputsFromHistory()
                    populateHistorySection()
                    if (addAnother) {
                        val nextYear = (newEntry.effectiveFrom.year - 1).coerceAtLeast(2000)
                        openAddPastSalaryDialog(LocalDate.of(nextYear, 1, 1))
                    }
                }
            }

            val addBtn = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_history_add_past_btn)
                setTextColor(infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    openAddPastSalaryDialog()
                }
            }
            host.addView(
                addBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 6)
                }
            )

            if (hist.size <= 1 && (hist.isEmpty() || hist[0].effectiveFrom == EPOCH_DATE)) {
                host.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.salary_history_add_past_hint)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
                    }
                )
            }
            val sortedAsc = hist.sortedBy { it.effectiveFrom }
            val nextStartByEntry = HashMap<LocalDate, LocalDate>(sortedAsc.size)
            val prevEntryByEntry = HashMap<LocalDate, SalaryHistoryEntry>(sortedAsc.size)
            for (i in sortedAsc.indices) {
                sortedAsc.getOrNull(i + 1)?.let { nextStartByEntry[sortedAsc[i].effectiveFrom] = it.effectiveFrom }
                sortedAsc.getOrNull(i - 1)?.let { prevEntryByEntry[sortedAsc[i].effectiveFrom] = it }
            }
            val earliestDatedYear = sortedAsc.firstOrNull { it.effectiveFrom != EPOCH_DATE }?.effectiveFrom?.year
            val fmtSingle = ShiftDomainUtils.FMT_DATE_SINGLE

            for (entry in sortedAsc.asReversed()) {
                val isCurrent = activeNow != null && entry.effectiveFrom == activeNow.effectiveFrom
                val nextStart = nextStartByEntry[entry.effectiveFrom]
                val prevEntry = prevEntryByEntry[entry.effectiveFrom]
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, altBg, 9f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 6))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val pickerSeed = if (entry.effectiveFrom == EPOCH_DATE) {
                            val yr = ((earliestDatedYear ?: today.year) - 1).coerceAtLeast(2000)
                            LocalDate.of(yr, 1, 1)
                        } else {
                            entry.effectiveFrom
                        }
                        showSalaryHistoryEntryDialog(
                            context = context,
                            existing = entry,
                            defaultMode = entry.mode,
                            defaultDivisor = entry.monthlyDivisor,
                            defaultFromDate = entry.effectiveFrom,
                            pickerInitialDate = pickerSeed,
                            epochOnlyCurrentEntry = null
                        ) { edited, _, _ ->
                            ShiftAllowanceHelper.replaceSalaryHistoryEntry(context, entry.effectiveFrom, edited)
                            mutatedLive = true
                            syncCurrentSalaryInputsFromHistory()
                            populateHistorySection()
                        }
                    }
                }
                val dateLbl = when {
                    entry.effectiveFrom == EPOCH_DATE && nextStart != null ->
                        DemoModeHelper.str(
                            context,
                            R.string.salary_history_until_date,
                            nextStart.minusDays(1).format(fmtSingle)
                        )
                    entry.effectiveFrom == EPOCH_DATE ->
                        DemoModeHelper.str(context, R.string.salary_history_initial_label)
                    nextStart != null ->
                        "${entry.effectiveFrom.format(fmtSingle)}–${nextStart.minusDays(1).format(fmtSingle)}"
                    else ->
                        DemoModeHelper.str(context, R.string.salary_history_from_date, entry.effectiveFrom.format(fmtSingle))
                }
                val valStr = if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                    "${ShiftAllowanceHelper.formatEuros(entry.value, en)}/h"
                } else {
                    "${ShiftAllowanceHelper.formatEuros(entry.value, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)} (÷ ${entry.monthlyDivisor})"
                }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val titleText = if (isCurrent && hist.size > 1) {
                    "$valStr • ${DemoModeHelper.str(context, R.string.salary_history_current_tag)}"
                } else {
                    valStr
                }
                col.addView(
                    TextView(context).apply {
                        text = titleText
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                col.addView(
                    TextView(context).apply {
                        text = dateLbl
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (prevEntry != null && prevEntry.value > 0.0) {
                    val sameMode = entry.mode == prevEntry.mode
                    val curComp = if (sameMode) {
                        entry.value
                    } else if (entry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                        entry.value
                    } else {
                        entry.value / entry.monthlyDivisor.coerceAtLeast(1).toDouble()
                    }
                    val prevComp = if (sameMode) {
                        prevEntry.value
                    } else if (prevEntry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                        prevEntry.value
                    } else {
                        prevEntry.value / prevEntry.monthlyDivisor.coerceAtLeast(1).toDouble()
                    }
                    val deltaVal = curComp - prevComp
                    if (abs(deltaVal) >= 0.005 && prevComp > 0.0) {
                        val deltaPct = (deltaVal / prevComp) * 100.0
                        val sign = if (deltaVal > 0.0) "+" else "−"
                        val amtStr = ShiftAllowanceHelper.formatEuros(abs(deltaVal), en)
                        val unitPart = if (!sameMode) "/h" else ""
                        val pctStr = ShiftDomainUtils.formatDecimal(abs(deltaPct), en, 1)
                        col.addView(
                            TextView(context).apply {
                                text = "$sign$amtStr$unitPart ($sign$pctStr %)"
                                setTextColor(if (deltaVal > 0.0) posFgColor else negFgColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                setTypeface(typeface, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                    }
                }
                r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                if (hist.size > 1) {
                    r.addView(
                        createDeleteChip {
                            UiStyleHelper.showConfirmBottomSheet(
                                context = context,
                                header = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_title),
                                message = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_body, "$valStr • $dateLbl"),
                                positiveLabel = DemoModeHelper.str(context, R.string.allowance_salary_clear),
                                style = UiStyleHelper.ConfirmStyle.DANGER,
                                onPositive = {
                                    ShiftAllowanceHelper.deleteSalaryHistoryEntry(context, entry.effectiveFrom)
                                    mutatedLive = true
                                    syncCurrentSalaryInputsFromHistory()
                                    populateHistorySection()
                                }
                            )
                        }
                    )
                }
                host.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 5)
                    }
                )
            }
        }
        populateHistorySection()
        baseCard.addView(
            salaryHistAccordion.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiStyleHelper.dp(context, 2)
            }
        )

        // Alaosio 1b (taitettava, vain kuukausipalkka): Työaikahistoria ja jaksopoikkeukset
        val workExtrasAccordion = createNestedAccordion("")
        val workHistSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val overridesSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        workExtrasAccordion.body.addView(workHistSection)
        workExtrasAccordion.body.addView(overridesSection)

        fun refreshWorkExtrasHeaderVisibility() {
            if (selectedMode != ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                workExtrasAccordion.card.visibility = View.GONE
                return
            }
            val wh = ShiftAllowanceHelper.getWorkTimeHistory(context)
            val hasWh = wh.size > 1 || (wh.size == 1 && wh[0].effectiveFrom != EPOCH_DATE)
            val ovs = ShiftAllowanceHelper.getPeriodWorkPercentOverrides(context)
            val totalCount = (if (hasWh) wh.size else 0) + ovs.size
            if (totalCount == 0) {
                workExtrasAccordion.card.visibility = View.GONE
            } else {
                workExtrasAccordion.card.visibility = View.VISIBLE
                workExtrasAccordion.titleTv.text = DemoModeHelper.str(context, R.string.salary_work_exceptions_toggle, totalCount)
            }
        }
        fun populateWorkHistorySection() {
            workHistSection.removeAllViews()
            val wh = ShiftAllowanceHelper.getWorkTimeHistory(context)
            if (selectedMode != ShiftAllowanceHelper.SALARY_MODE_MONTHLY ||
                (wh.size <= 1 && (wh.isEmpty() || wh[0].effectiveFrom == EPOCH_DATE))
            ) {
                workHistSection.visibility = View.GONE
                refreshWorkExtrasHeaderVisibility()
                return
            }
            workHistSection.visibility = View.VISIBLE
            workHistSection.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.work_pct_history_section_label)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, UiStyleHelper.dp(context, 5))
                }
            )
            for (entry in wh.sortedByDescending { it.effectiveFrom }) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 9f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 6))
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                col.addView(
                    TextView(context).apply {
                        text = dateLbl
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                if (wh.size > 1) {
                    r.addView(
                        createDeleteChip {
                            UiStyleHelper.showConfirmBottomSheet(
                                context = context,
                                header = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_title),
                                message = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_body, "${entry.percent} % • $dateLbl"),
                                positiveLabel = DemoModeHelper.str(context, R.string.allowance_salary_clear),
                                style = UiStyleHelper.ConfirmStyle.DANGER,
                                onPositive = {
                                    ShiftAllowanceHelper.deleteWorkTimeHistoryEntry(context, entry.effectiveFrom)
                                    selectedWorkPct = ShiftAllowanceHelper.getDefaultWorkTimePercent(context)
                                    updateWorkPctStyles()
                                    mutatedLive = true
                                    populateWorkHistorySection()
                                }
                            )
                        }
                    )
                }
                workHistSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 5)
                    }
                )
            }
            refreshWorkExtrasHeaderVisibility()
        }
        fun populateOverridesSection() {
            overridesSection.removeAllViews()
            val ovs = ShiftAllowanceHelper.getPeriodWorkPercentOverrides(context)
            if (ovs.isEmpty() || selectedMode != ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                overridesSection.visibility = View.GONE
                refreshWorkExtrasHeaderVisibility()
                return
            }
            overridesSection.visibility = View.VISIBLE
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, if (workHistSection.visibility == View.VISIBLE) UiStyleHelper.dp(context, 6) else 0, 0, UiStyleHelper.dp(context, 5))
            }
            hdr.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.salary_overrides_section_label, ovs.size)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            UiStyleHelper.showConfirmBottomSheet(
                                context = context,
                                header = DemoModeHelper.str(context, R.string.salary_overrides_clear_confirm_title),
                                message = DemoModeHelper.str(context, R.string.salary_overrides_clear_confirm_body, ovs.size),
                                positiveLabel = DemoModeHelper.str(context, R.string.salary_overrides_clear_all),
                                style = UiStyleHelper.ConfirmStyle.DANGER,
                                onPositive = {
                                    ShiftAllowanceHelper.clearPeriodWorkPercentOverrides(context)
                                    mutatedLive = true
                                    populateOverridesSection()
                                }
                            )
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
                    background = UiStyleHelper.hairlineBg(context, altBg, 9f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 6))
                }
                r.addView(
                    TextView(context).apply {
                        text = "$rangeText  •  $pct %"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                r.addView(
                    createDeleteChip {
                        ShiftAllowanceHelper.savePeriodWorkPercentOverride(context, pStart, null)
                        mutatedLive = true
                        populateOverridesSection()
                    }
                )
                overridesSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 5)
                    }
                )
            }
            refreshWorkExtrasHeaderVisibility()
        }
        baseCard.addView(
            workExtrasAccordion.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiStyleHelper.dp(context, 6)
            }
        )
        contentContainer.addView(
            baseCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        // =====================================================================
        // KORTTI 1B: TYÖEHTOSOPIMUS JA LISÄT (SOTE / SOSTES / TPTES / Oma)
        // =====================================================================
        val tesCard = createCollapsibleCard(
            titleText = DemoModeHelper.str(context, R.string.salary_card_tes_title),
            initialExpanded = false
        )
        val tesBody = tesCard.body
        val tesOptions = listOf(
            ShiftAllowanceHelper.TES_PROFILE_SOTE to DemoModeHelper.str(context, R.string.tes_profile_sote_name),
            ShiftAllowanceHelper.TES_PROFILE_SOSTES to DemoModeHelper.str(context, R.string.tes_profile_sostes_name),
            ShiftAllowanceHelper.TES_PROFILE_TPTES to DemoModeHelper.str(context, R.string.tes_profile_tptes_name),
            ShiftAllowanceHelper.TES_PROFILE_CUSTOM to DemoModeHelper.str(context, R.string.tes_profile_custom_name)
        )
        val tesButtons = ArrayList<Pair<String, Button>>()
        val tesRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val tesRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val tvTesPresetSummary = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setLineSpacing(0f, 1.18f)
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
            UiStyleHelper.applyTabularNums(this)
        }
        val customTesBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8))
            visibility = if (selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_CUSTOM) View.VISIBLE else View.GONE
        }

        val customModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
        }
        val btnCustomPct = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.tes_custom_mode_pct)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 32)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2))
        }
        val btnCustomEur = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.tes_custom_mode_eur)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 32)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2))
        }
        customModeRow.addView(btnCustomPct, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 32), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        customModeRow.addView(btnCustomEur, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 32), 1f))
        customTesBox.addView(customModeRow)

        fun formatCustomRateForInput(rate: Double, isEur: Boolean): String {
            if (rate <= 0.0) return "0"
            return if (isEur) {
                ShiftDomainUtils.formatDecimal(rate, en, 2).replace(" ", "")
            } else {
                val r = Math.round(rate)
                if (abs(rate - r.toDouble()) < 0.05) r.toString()
                else ShiftDomainUtils.formatDecimal(rate, en, 1).replace(" ", "")
            }
        }

        val initCustomIsEur = customRateModeState == ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO
        val customRateUnitLabels = ArrayList<TextView>(3)

        fun makeSmallNumField(initText: String, decimal: Boolean): EditText = EditText(context).apply {
            inputType = if (decimal) {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else {
                InputType.TYPE_CLASS_NUMBER
            }
            setText(initText)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = UiStyleHelper.hairlineBg(context, altBg, 8f)
            setPadding(UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 5))
            UiStyleHelper.applyTabularNums(this)
        }

        fun buildCustomAllowanceRow(
            labelRes: Int,
            startH: Int,
            endH: Int,
            rate: Double
        ): Triple<EditText, EditText, EditText> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
            }
            row.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, labelRes)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 4) }
            )
            val etStart = makeSmallNumField(startH.toString(), decimal = false)
            val etEnd = makeSmallNumField(endH.toString(), decimal = false)
            val etRate = makeSmallNumField(formatCustomRateForInput(rate, initCustomIsEur), decimal = true)
            val tvUnit = TextView(context).apply {
                text = if (initCustomIsEur) "€/h" else "%"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                setPadding(UiStyleHelper.dp(context, 4), 0, 0, 0)
            }
            customRateUnitLabels.add(tvUnit)
            row.addView(etStart, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 40), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(
                TextView(context).apply {
                    text = "–"
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3), 0)
                }
            )
            row.addView(etEnd, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 40), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = UiStyleHelper.dp(context, 8) })
            row.addView(etRate, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 54), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(tvUnit)
            customTesBox.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            return Triple(etStart, etEnd, etRate)
        }

        val (etCustEvStart, etCustEvEnd, etCustEvRate) = buildCustomAllowanceRow(
            R.string.tes_custom_row_evening,
            initialCustomRules.eveningStartHour,
            initialCustomRules.eveningEndHour,
            initialCustomRules.eveningRate
        )
        val (etCustNiStart, etCustNiEnd, etCustNiRate) = buildCustomAllowanceRow(
            R.string.tes_custom_row_night,
            initialCustomRules.nightStartHour,
            initialCustomRules.nightEndHour,
            initialCustomRules.nightRate
        )
        val (etCustSaStart, etCustSaEnd, etCustSaRate) = buildCustomAllowanceRow(
            R.string.tes_custom_row_saturday,
            initialCustomRules.saturdayStartHour,
            initialCustomRules.saturdayEndHour,
            initialCustomRules.saturdayRate
        )

        val sunCustomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 4))
        }
        sunCustomRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.tes_custom_row_sunday)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) }
        )
        val etCustSuRate = makeSmallNumField(formatCustomRateForInput(initialCustomRules.sundayRatePercent, isEur = false), decimal = true)
        sunCustomRow.addView(etCustSuRate, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 54), LinearLayout.LayoutParams.WRAP_CONTENT))
        sunCustomRow.addView(
            TextView(context).apply {
                text = "%"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                setPadding(UiStyleHelper.dp(context, 4), 0, 0, 0)
            }
        )
        customTesBox.addView(sunCustomRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val eveRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 4))
        }
        eveRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.tes_custom_eve_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) }
        )
        val eveChoices = listOf(
            18 to "18:00",
            20 to "20:00",
            24 to DemoModeHelper.str(context, R.string.tes_custom_eve_off)
        )
        val eveButtons = ArrayList<Pair<Int, Button>>()
        for ((idx, pair) in eveChoices.withIndex()) {
            val (hr, lbl) = pair
            val b = Button(context).apply {
                text = lbl
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                minWidth = 0
                minimumWidth = UiStyleHelper.dp(context, 44)
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 28)
                setPadding(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 2))
                UiStyleHelper.applyTabularNums(this)
            }
            eveButtons.add(hr to b)
            eveRow.addView(
                b,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, UiStyleHelper.dp(context, 28)).apply {
                    if (idx < eveChoices.lastIndex) marginEnd = UiStyleHelper.dp(context, 4)
                }
            )
        }
        customTesBox.addView(eveRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        customTesBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.tes_custom_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, 0)
            }
        )

        fun readCurrentCustomRulesDraft(): AllowanceTesRules {
            val isEur = customRateModeState == ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO
            val maxR = if (isEur) ShiftAllowanceHelper.MAX_CUSTOM_ALLOWANCE_EURO else ShiftAllowanceHelper.MAX_CUSTOM_ALLOWANCE_PERCENT
            fun parseRateOrZero(et: EditText): Double {
                val raw = et.text?.toString().orEmpty().trim().replace(",", ".")
                if (raw.isEmpty()) return 0.0
                return raw.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(maxR) ?: 0.0
            }
            val suRate = etCustSuRate.text?.toString().orEmpty().trim().replace(",", ".")
                .toDoubleOrNull()
                ?.takeIf { it.isFinite() && it >= 0.0 }
                ?.coerceAtMost(ShiftAllowanceHelper.MAX_CUSTOM_ALLOWANCE_PERCENT)
                ?: 100.0
            return ShiftAllowanceHelper.sanitizeCustomRules(
                AllowanceTesRules(
                    profileKey = ShiftAllowanceHelper.TES_PROFILE_CUSTOM,
                    isCustom = true,
                    rateMode = customRateModeState,
                    eveningStartHour = etCustEvStart.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 23) ?: 18,
                    eveningEndHour = etCustEvEnd.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 24) ?: 22,
                    eveningRate = parseRateOrZero(etCustEvRate),
                    nightStartHour = etCustNiStart.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 23) ?: 22,
                    nightEndHour = etCustNiEnd.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 24) ?: 7,
                    nightRate = parseRateOrZero(etCustNiRate),
                    saturdayStartHour = etCustSaStart.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 23) ?: 6,
                    saturdayEndHour = etCustSaEnd.text?.toString().orEmpty().trim().toIntOrNull()?.coerceIn(0, 24) ?: 18,
                    saturdayRate = parseRateOrZero(etCustSaRate),
                    sundayRatePercent = suRate,
                    eveStartHour = customEveStartState,
                    fullDayMajorEves = customEveStartState in 0..23,
                    fullPeriodRegularMinutes = ShiftAllowanceHelper.FULL_PERIOD_REGULAR_MINUTES,
                    holidayReductionMinutes = ShiftAllowanceHelper.ARKIPYHA_REDUCTION_MINUTES
                )
            )
        }

        fun updateTesUi() {
            for ((k, b) in tesButtons) {
                val active = k == selectedTesProfile
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
                }
                b.setTextColor(if (active) infoFgColor else secondaryColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            val isCustom = selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_CUSTOM
            val isEur = customRateModeState == ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO
            btnCustomPct.background = if (!isEur) UiStyleHelper.rippleHairlineBg(context, iBg, 8f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
            btnCustomPct.setTextColor(if (!isEur) infoFgColor else secondaryColor)
            btnCustomEur.background = if (isEur) UiStyleHelper.rippleHairlineBg(context, iBg, 8f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
            btnCustomEur.setTextColor(if (isEur) infoFgColor else secondaryColor)
            for (uTv in customRateUnitLabels) {
                uTv.text = if (isEur) "€/h" else "%"
            }
            for ((hr, b) in eveButtons) {
                val active = hr == customEveStartState
                b.background = if (active) UiStyleHelper.rippleHairlineBg(context, iBg, 8f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
                b.setTextColor(if (active) infoFgColor else secondaryColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            val nextCustomVis = if (isCustom) View.VISIBLE else View.GONE
            val nextPresetVis = if (isCustom) View.GONE else View.VISIBLE
            if (customTesBox.visibility != nextCustomVis || tvTesPresetSummary.visibility != nextPresetVis) {
                UiStyleHelper.beginSmoothLayoutTransition(tesBody, 155L)
                customTesBox.visibility = nextCustomVis
                tvTesPresetSummary.visibility = nextPresetVis
            }
            val activeRules = if (isCustom) readCurrentCustomRulesDraft() else ShiftAllowanceHelper.presetRulesForProfile(selectedTesProfile)
            tvTesPresetSummary.text = ShiftAllowanceHelper.formatTesRulesSummary(context, activeRules)
            tesCard.summaryTv.text = ShiftAllowanceHelper.formatTesProfileName(context, selectedTesProfile, short = true)
            tesCard.summaryTv.setTextColor(primaryColor)
            tesCard.summaryTv.visibility = View.VISIBLE
            refreshServiceUiRef?.invoke()
        }

        tesOptions.forEachIndexed { idx, (key, label) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2))
                minHeight = 0
                minimumHeight = UiStyleHelper.dp(context, 34)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val prevKey = selectedTesProfile
                    selectedTesProfile = key
                    if (key == ShiftAllowanceHelper.TES_PROFILE_CUSTOM &&
                        prevKey != ShiftAllowanceHelper.TES_PROFILE_CUSTOM &&
                        ShiftAllowanceHelper.getStoredCustomRules(context) == null
                    ) {
                        val seed = ShiftAllowanceHelper.presetRulesForProfile(prevKey)
                        customRateModeState = seed.rateMode
                        customEveStartState = seed.eveStartHour
                        etCustEvStart.setText(seed.eveningStartHour.toString())
                        etCustEvEnd.setText(seed.eveningEndHour.toString())
                        etCustEvRate.setText(formatCustomRateForInput(seed.eveningRate, isEur = false))
                        etCustNiStart.setText(seed.nightStartHour.toString())
                        etCustNiEnd.setText(seed.nightEndHour.toString())
                        etCustNiRate.setText(formatCustomRateForInput(seed.nightRate, isEur = false))
                        etCustSaStart.setText(seed.saturdayStartHour.toString())
                        etCustSaEnd.setText(seed.saturdayEndHour.toString())
                        etCustSaRate.setText(formatCustomRateForInput(seed.saturdayRate, isEur = false))
                        etCustSuRate.setText(formatCustomRateForInput(seed.sundayRatePercent, isEur = false))
                    }
                    updateTesUi()
                }
            }
            tesButtons.add(key to btn)
            val targetRow = if (idx < 2) tesRow1 else tesRow2
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 34), 1f).apply {
                    if (idx % 2 == 0) marginEnd = UiStyleHelper.dp(context, 6)
                }
            )
        }
        btnCustomPct.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            customRateModeState = ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_PERCENT
            updateTesUi()
        }
        btnCustomEur.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            customRateModeState = ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO
            updateTesUi()
        }
        for ((hr, b) in eveButtons) {
            b.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                customEveStartState = hr
                updateTesUi()
            }
        }
        tesBody.addView(tesRow1)
        tesBody.addView(tesRow2)
        tesBody.addView(tvTesPresetSummary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        tesBody.addView(customTesBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        updateTesUi()
        contentContainer.addView(
            tesCard.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        // =====================================================================
        // KORTTI 2: VEROTUS JA PIDÄTYKSET (taitettava)
        // =====================================================================
        val taxCard = createCollapsibleCard(
            titleText = DemoModeHelper.str(context, R.string.salary_card_tax_title),
            initialExpanded = expandTaxCard
        )
        val taxBody = taxCard.body
        taxBody.addView(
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
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
            UiStyleHelper.applyTabularNums(this)
            initialTaxPct?.let { pct ->
                setText(ShiftDomainUtils.formatDecimal(pct, en, 1).replace(" ", ""))
            }
        }
        taxBody.addView(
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
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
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
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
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
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            if (initialUnionVal > 0.0) {
                val decs = if (unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) 2 else 1
                setText(ShiftDomainUtils.formatDecimal(initialUnionVal, en, decs).replace(" ", ""))
            }
        }
        val btnUnionModeToggle = Button(context).apply {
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
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_union_pct_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        editUnionRow.addView(editUnionPct, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 74), LinearLayout.LayoutParams.WRAP_CONTENT))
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
                if (statutoryBox.visibility != View.GONE) {
                    UiStyleHelper.beginSmoothLayoutTransition(taxBody, 150L)
                    statutoryBox.visibility = View.GONE
                }
                tvTaxPreview.text = DemoModeHelper.str(context, R.string.salary_tax_empty_hint)
                taxCard.summaryTv.text = DemoModeHelper.str(context, R.string.salary_card_tax_gross_only)
                taxCard.summaryTv.setTextColor(mutedColor)
                taxCard.summaryTv.visibility = View.VISIBLE
                return
            }
            val nextEditStatVis = if (includeStatutoryState) View.VISIBLE else View.GONE
            if (statutoryBox.visibility != View.VISIBLE || editStatutoryRow.visibility != nextEditStatVis) {
                UiStyleHelper.beginSmoothLayoutTransition(taxBody, 150L)
            }
            statutoryBox.visibility = View.VISIBLE
            editStatutoryRow.visibility = nextEditStatVis
            val parsedStat = ShiftDomainUtils.parseNonNegativeDecimal(
                editStatutoryPct.text?.toString(),
                ShiftAllowanceHelper.MAX_STATUTORY_DEDUCTIONS_PERCENT
            ) ?: ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
            val isFixedUnion = unionFeeModeState == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            val maxUnionVal = if (isFixedUnion) {
                ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS
            } else {
                ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
            }
            val parsedUnionRaw = ShiftDomainUtils.parsePositiveDecimal(editUnionPct.text?.toString())
                ?.takeIf { it <= maxUnionVal }
                ?: 0.0
            val unionPctEff = if (!isFixedUnion) parsedUnionRaw else 0.0
            val unionFixedEff = if (isFixedUnion) parsedUnionRaw else 0.0
            val statEff = if (includeStatutoryState) parsedStat else 0.0
            val totalDed = (parsedTax + statEff + unionPctEff)
                .coerceIn(0.1, ShiftAllowanceHelper.MAX_TOTAL_DEDUCTION_PERCENT)
            val totalStr = ShiftDomainUtils.formatDecimal(totalDed, en, 1)
            val taxStr = ShiftDomainUtils.formatDecimal(parsedTax, en, 1)

            val summaryLine = if (unionFixedEff > 0.0) {
                val fStr = "${ShiftAllowanceHelper.formatEuros(unionFixedEff, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                "$totalStr % + $fStr • ${DemoModeHelper.str(context, R.string.salary_tax_summary_tag, taxStr)}"
            } else {
                "$totalStr % • ${DemoModeHelper.str(context, R.string.salary_tax_summary_tag, taxStr)}"
            }
            taxCard.summaryTv.text = summaryLine
            taxCard.summaryTv.setTextColor(primaryColor)
            taxCard.summaryTv.visibility = View.VISIBLE

            tvTaxPreview.text = ShiftAllowanceHelper.formatTaxDeductionPreview(
                context = context,
                taxPercent = parsedTax,
                includeStatutory = includeStatutoryState,
                statutoryPercent = parsedStat,
                unionFeeRaw = parsedUnionRaw,
                unionFeeMode = unionFeeModeState
            )
        }

        val statutorySwitch = Switch(context).apply {
            isChecked = includeStatutoryState
            UiStyleHelper.applySwitchTheme(context, this)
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

        val editIncomeLimitRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), 0, 0)
        }
        val editIncomeLimit = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "36000"
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            initialIncomeLimit?.let { lim ->
                setText(Math.round(lim).toString())
            }
        }
        editIncomeLimitRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_income_limit_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        editIncomeLimitRow.addView(editIncomeLimit, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 92), LinearLayout.LayoutParams.WRAP_CONTENT))
        editIncomeLimitRow.addView(
            TextView(context).apply {
                text = "€"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(UiStyleHelper.dp(context, 6), 0, UiStyleHelper.dp(context, 2), 0)
            }
        )
        statutoryBox.addView(editIncomeLimitRow)
        statutoryBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_income_limit_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 3), 0, 0)
            }
        )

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
        taxBody.addView(statutoryBox)
        taxBody.addView(tvTaxPreview)
        taxBody.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_current_year_note, LocalDate.now().year)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 8))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        updateTaxPreview()

        // Marras-joulukuussa pikapainike seuraavan vuoden verokortille (1.1.YYYY alk.)
        var refreshNextYearTaxRowRef: (() -> Unit)? = null
        val nextYearTaxCardHolder: LinearLayout? = if (ShiftAllowanceHelper.canEnterNextYearTaxCard(LocalDate.now())) {
            val nyWrap = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8))
            }
            val nyTextCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val nyTitleTv = TextView(context).apply {
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTypeface(typeface, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
            val nySubTv = TextView(context).apply {
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
            nyTextCol.addView(nyTitleTv)
            nyTextCol.addView(nySubTv)
            val nyActionTv = TextView(context).apply {
                setTextColor(infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                setTypeface(typeface, Typeface.BOLD)
            }
            nyWrap.addView(
                nyTextCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = UiStyleHelper.dp(context, 8)
                }
            )
            nyWrap.addView(nyActionTv)
            nyWrap.tag = Triple(nyTitleTv, nySubTv, nyActionTv)
            taxBody.addView(
                nyWrap,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
            nyWrap
        } else {
            null
        }

        // Alaosio 2a (taitettava): Veroprosenttihistoria
        val taxHistAccordion = createNestedAccordion(DemoModeHelper.str(context, R.string.salary_tax_history_section_label))
        fun refreshTaxInputFromHistory(affectsCurrentYear: Boolean) {
            if (!affectsCurrentYear) return
            val freshTax = ShiftAllowanceHelper.getTaxPercent(context)
            initialTaxPct = freshTax
            if (freshTax != null) {
                editTaxPct.setText(ShiftDomainUtils.formatDecimal(freshTax, en, 1).replace(" ", ""))
            } else {
                editTaxPct.setText("")
            }
            val freshLimit = ShiftAllowanceHelper.getTaxIncomeLimitEuros(context)
            initialIncomeLimit = freshLimit
            if (freshLimit != null) {
                editIncomeLimit.setText(Math.round(freshLimit).toString())
            } else {
                editIncomeLimit.setText("")
            }
            updateTaxPreview()
        }
        fun populateTaxHistorySection() {
            val host = taxHistAccordion.body
            host.removeAllViews()
            val tHist = ShiftAllowanceHelper.getTaxHistory(context)
            val today = LocalDate.now()
            val baseTaxHistTitle = DemoModeHelper.str(context, R.string.salary_tax_history_section_label)
            taxHistAccordion.titleTv.text = if (tHist.isNotEmpty()) "$baseTaxHistTitle (${tHist.size})" else baseTaxHistTitle
            refreshNextYearTaxRowRef?.invoke()

            val btnAddTaxHist = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_history_add_btn)
                setTextColor(infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val curYears = tHist.map { e -> e.effectiveFrom.year }.toSet()
                    val nextYr = today.year + 1
                    val defaultDate = when {
                        ShiftAllowanceHelper.canEnterNextYearTaxCard(today) && today.year in curYears && nextYr !in curYears ->
                            LocalDate.of(nextYr, 1, 1)
                        today.year !in curYears ->
                            LocalDate.of(today.year, 1, 1)
                        else -> {
                            val minYr = curYears.minOrNull() ?: today.year
                            LocalDate.of((minYr - 1).coerceAtLeast(2000), 1, 1)
                        }
                    }
                    showTaxHistoryEntryDialog(
                        context = context,
                        existing = null,
                        defaultDate = defaultDate
                    ) { newEntry, newLimit ->
                        ShiftAllowanceHelper.upsertTaxHistoryEntry(context, newEntry)
                        if (newEntry.effectiveFrom.year >= today.year) {
                            ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, newLimit, newEntry.effectiveFrom.year)
                        }
                        mutatedLive = true
                        refreshTaxInputFromHistory(newEntry.effectiveFrom.year == today.year)
                        populateTaxHistorySection()
                    }
                }
            }
            host.addView(
                btnAddTaxHist,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 6)
                }
            )

            if (tHist.isEmpty()) {
                host.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.salary_tax_history_empty_hint)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    }
                )
                return
            }

            val sortedAsc = tHist.sortedBy { it.effectiveFrom }
            val endDateByStart = HashMap<LocalDate, LocalDate>(sortedAsc.size)
            for (i in sortedAsc.indices) {
                val cur = sortedAsc[i]
                val yrEnd = LocalDate.of(cur.effectiveFrom.year, 12, 31)
                val nextSameYear = sortedAsc.getOrNull(i + 1)
                    ?.takeIf { it.effectiveFrom.year == cur.effectiveFrom.year }
                endDateByStart[cur.effectiveFrom] = nextSameYear?.effectiveFrom?.minusDays(1) ?: yrEnd
            }

            val coverageByYear = HashMap<Int, YearlyTaxCoverageInfo>()
            for (entry in sortedAsc.asReversed()) {
                val yr = entry.effectiveFrom.year
                val cov = coverageByYear.getOrPut(yr) {
                    ShiftAllowanceHelper.computeYearlyTaxCoveragePure(sortedAsc, yr, today)
                }
                val endDate = endDateByStart[entry.effectiveFrom] ?: LocalDate.of(yr, 12, 31)
                val rangeStr = "${entry.effectiveFrom.format(ShiftDomainUtils.FMT_DATE_SINGLE)}–${endDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                val pctStr = ShiftDomainUtils.formatDecimal(entry.taxPercent, en, 1)
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, altBg, 9f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 6))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showTaxHistoryEntryDialog(
                            context = context,
                            existing = entry,
                            defaultDate = entry.effectiveFrom
                        ) { edited, editedLimit ->
                            ShiftAllowanceHelper.replaceTaxHistoryEntry(context, entry.effectiveFrom, edited)
                            if (edited.effectiveFrom.year >= today.year) {
                                ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, editedLimit, edited.effectiveFrom.year)
                            }
                            mutatedLive = true
                            refreshTaxInputFromHistory(entry.effectiveFrom.year == today.year || edited.effectiveFrom.year == today.year)
                            populateTaxHistorySection()
                        }
                    }
                }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val entryTitleStr = if (yr > today.year) {
                    "$pctStr % • ${DemoModeHelper.str(context, R.string.salary_tax_upcoming_tag)}"
                } else {
                    "$pctStr %"
                }
                val entryLimitEur = if (yr >= today.year) ShiftAllowanceHelper.getTaxIncomeLimitEuros(context, yr) else null
                val entryRangeLine = if (entryLimitEur != null) {
                    "$rangeStr • ${DemoModeHelper.str(context, R.string.salary_tax_limit_inline_tag, ShiftAllowanceHelper.formatEuros(entryLimitEur, en))}"
                } else {
                    rangeStr
                }
                col.addView(
                    TextView(context).apply {
                        text = entryTitleStr
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                col.addView(
                    TextView(context).apply {
                        text = entryRangeLine
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (yr < today.year && !cov.isSufficientForNet) {
                    val covPctInt = Math.round(cov.coverageRatio * 100.0).toInt()
                    col.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.salary_tax_past_low_coverage_warn, covPctInt)
                            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                r.addView(
                    createDeleteChip {
                        UiStyleHelper.showConfirmBottomSheet(
                            context = context,
                            header = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_title),
                            message = DemoModeHelper.str(context, R.string.salary_delete_entry_confirm_body, "$pctStr % • $rangeStr"),
                            positiveLabel = DemoModeHelper.str(context, R.string.allowance_salary_clear),
                            style = UiStyleHelper.ConfirmStyle.DANGER,
                            onPositive = {
                                ShiftAllowanceHelper.deleteTaxHistoryEntry(context, entry.effectiveFrom)
                                if (entry.effectiveFrom.year > today.year &&
                                    ShiftAllowanceHelper.getTaxHistory(context).none { e -> e.effectiveFrom.year == entry.effectiveFrom.year }
                                ) {
                                    ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, null, entry.effectiveFrom.year)
                                }
                                mutatedLive = true
                                refreshTaxInputFromHistory(entry.effectiveFrom.year == today.year)
                                populateTaxHistorySection()
                            }
                        )
                    }
                )
                host.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 5)
                    }
                )
            }
        }
        if (nextYearTaxCardHolder != null) {
            @Suppress("UNCHECKED_CAST")
            val nyViews = nextYearTaxCardHolder.tag as Triple<TextView, TextView, TextView>
            val (nyTitleTv, nySubTv, nyActionTv) = nyViews
            fun refreshNextYearTaxRow() {
                val nowD = LocalDate.now()
                val nextYr = nowD.year + 1
                val nextEntry = ShiftAllowanceHelper.getTaxHistory(context)
                    .firstOrNull { e -> e.effectiveFrom.year == nextYr }
                val nextLimit = ShiftAllowanceHelper.getTaxIncomeLimitEuros(context, nextYr)
                nyTitleTv.text = DemoModeHelper.str(context, R.string.salary_tax_next_year_card_title, nextYr)
                if (nextEntry != null) {
                    val pctS = ShiftDomainUtils.formatDecimal(nextEntry.taxPercent, en, 1)
                    val fromS = nextEntry.effectiveFrom.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                    val limPart = if (nextLimit != null) {
                        " • ${DemoModeHelper.str(context, R.string.salary_tax_limit_inline_tag, ShiftAllowanceHelper.formatEuros(nextLimit, en))}"
                    } else {
                        ""
                    }
                    nySubTv.text = "$pctS % • ${DemoModeHelper.str(context, R.string.salary_history_from_date, fromS)}$limPart"
                    nyActionTv.text = DemoModeHelper.str(context, R.string.salary_tax_next_year_edit_btn)
                } else {
                    nySubTv.text = DemoModeHelper.str(
                        context,
                        R.string.salary_tax_next_year_card_empty,
                        LocalDate.of(nextYr, 1, 1).format(ShiftDomainUtils.FMT_DATE_SINGLE)
                    )
                    nyActionTv.text = DemoModeHelper.str(context, R.string.salary_tax_next_year_add_btn)
                }
            }
            refreshNextYearTaxRowRef = ::refreshNextYearTaxRow
            nextYearTaxCardHolder.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val nowD = LocalDate.now()
                val nextYr = nowD.year + 1
                val existingNext = ShiftAllowanceHelper.getTaxHistory(context)
                    .firstOrNull { e -> e.effectiveFrom.year == nextYr }
                showTaxHistoryEntryDialog(
                    context = context,
                    existing = existingNext,
                    defaultDate = existingNext?.effectiveFrom ?: LocalDate.of(nextYr, 1, 1)
                ) { savedEntry, savedLimit ->
                    if (existingNext != null) {
                        ShiftAllowanceHelper.replaceTaxHistoryEntry(context, existingNext.effectiveFrom, savedEntry)
                    } else {
                        ShiftAllowanceHelper.upsertTaxHistoryEntry(context, savedEntry)
                    }
                    if (savedEntry.effectiveFrom.year >= nowD.year) {
                        ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, savedLimit, savedEntry.effectiveFrom.year)
                    }
                    mutatedLive = true
                    refreshTaxInputFromHistory(savedEntry.effectiveFrom.year == nowD.year)
                    populateTaxHistorySection()
                }
            }
            refreshNextYearTaxRow()
        }
        populateTaxHistorySection()
        taxBody.addView(taxHistAccordion.card)
        contentContainer.addView(
            taxCard.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        // =====================================================================
        // KORTTI 3: PALKANMAKSU JA LISÄT (taitettava, sis. maksupäiväpoikkeukset)
        // =====================================================================
        val paydayCard = createCollapsibleCard(
            titleText = DemoModeHelper.str(context, R.string.salary_card_payday_title),
            initialExpanded = false
        )
        val paydayBody = paydayCard.body
        paydayBody.addView(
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
            -1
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
        val ruleTitleResByKey = mapOf(
            ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY to R.string.payout_rule_next_month_title,
            ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END to R.string.payout_rule_month_end_title,
            ShiftAllowanceHelper.PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG to R.string.payout_rule_min_lag_title
        )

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
            val nextPayoutVis = if (enabled) View.VISIBLE else View.GONE
            if (payoutRuleBox.visibility != nextPayoutVis) {
                UiStyleHelper.beginSmoothLayoutTransition(paydayBody, 150L)
                payoutRuleBox.visibility = nextPayoutVis
            }
            for ((ruleKey, rowView, texts) in payoutRuleRows) {
                val active = selectedPayoutRule == ruleKey
                rowView.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, surfaceBg, 10f)
                }
                texts.first.setTextColor(if (active) infoFgColor else primaryColor)
                texts.second.setTextColor(if (active) infoFgColor else mutedColor)
            }
            if (!enabled) {
                tvPaydayPreview.text = DemoModeHelper.str(context, R.string.payday_empty_hint)
                paydayCard.summaryTv.text = DemoModeHelper.str(context, R.string.payday_opt_off)
                paydayCard.summaryTv.setTextColor(mutedColor)
                paydayCard.summaryTv.visibility = View.VISIBLE
            } else {
                val nowYm = YearMonth.now()
                val exDate = ShiftAllowanceHelper.resolvePaydayForMonth(nowYm, selectedPaydayDay)
                val dateStr = exDate?.format(ShiftDomainUtils.FMT_DATE_SINGLE).orEmpty()
                tvPaydayPreview.text = DemoModeHelper.str(context, R.string.payday_preview_example, dateStr)
                val dayLbl = ShiftAllowanceHelper.formatPaydayDayLabel(context, selectedPaydayDay)
                val ruleRes = ruleTitleResByKey[selectedPayoutRule] ?: R.string.payout_rule_next_month_title
                val ruleTitle = DemoModeHelper.str(context, ruleRes)
                paydayCard.summaryTv.text = "$dayLbl • $ruleTitle"
                paydayCard.summaryTv.setTextColor(primaryColor)
                paydayCard.summaryTv.visibility = View.VISIBLE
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
        paydayBody.addView(paydayRow)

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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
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
        paydayBody.addView(payoutRuleBox)
        paydayBody.addView(tvPaydayPreview)
        updatePaydayUi()

        // Jaksokohtaiset maksupäiväpoikkeukset suoraan Palkanmaksu-kortin sisällä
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
                    topMargin = UiStyleHelper.dp(context, 8)
                    bottomMargin = UiStyleHelper.dp(context, 7)
                }
            )
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 5))
            }
            hdr.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.payout_overrides_section_label, ovs.size)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            UiStyleHelper.showConfirmBottomSheet(
                                context = context,
                                header = DemoModeHelper.str(context, R.string.salary_overrides_clear_confirm_title),
                                message = DemoModeHelper.str(context, R.string.salary_overrides_clear_confirm_body, ovs.size),
                                positiveLabel = DemoModeHelper.str(context, R.string.salary_overrides_clear_all),
                                style = UiStyleHelper.ConfirmStyle.DANGER,
                                onPositive = {
                                    ShiftAllowanceHelper.clearPeriodPayoutOverrides(context)
                                    mutatedLive = true
                                    populatePayoutOverridesSection()
                                }
                            )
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
                    background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
                    setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 6))
                }
                r.addView(
                    TextView(context).apply {
                        text = "$rangeText → ${payDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
                )
                r.addView(
                    createDeleteChip {
                        ShiftAllowanceHelper.savePeriodPayoutOverride(context, pStart, null)
                        mutatedLive = true
                        populatePayoutOverridesSection()
                    }
                )
                payoutOverridesSection.addView(
                    r,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiStyleHelper.dp(context, 5)
                    }
                )
            }
        }
        populatePayoutOverridesSection()
        paydayBody.addView(payoutOverridesSection)
        contentContainer.addView(
            paydayCard.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        // =====================================================================
        // KORTTI 4: PALVELUSAIKA JA LOMARAHA (taitettava, vain kuukausipalkkaiselle)
        // =====================================================================
        val bonusCard = createCollapsibleCard(
            titleText = DemoModeHelper.str(context, R.string.salary_card_bonus_title),
            initialExpanded = false
        )
        val bonusBody = bonusCard.body
        val shortMonthNames = DemoModeHelper.strArray(context, R.array.months_short)
        val bonusChoices = listOf(
            ShiftAllowanceHelper.HOLIDAY_BONUS_NONE to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_none),
            ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_auto),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_4),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_5),
            ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_6),
            ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 to DemoModeHelper.str(context, R.string.allowance_holiday_bonus_priv_50)
        )
        val bonusLabelByKey = bonusChoices.toMap()
        val bonusButtons = ArrayList<Pair<String, Button>>()
        val bonusMonthSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tvBonusAutoHint = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 4))
            visibility = View.GONE
        }

        // --- Palvelusaika-osio ---
        val serviceHdrRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        serviceHdrRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.service_time_section_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val btnClearService = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
            setTextColor(negFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 8f)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2))
            visibility = if (selectedServiceStartDate != null) View.VISIBLE else View.GONE
        }
        serviceHdrRow.addView(btnClearService)
        bonusBody.addView(serviceHdrRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val serviceModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val btnSvcModeStart = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.service_mode_start_date)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 32)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val btnSvcModeDuration = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.service_mode_accrued)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 32)
            setPadding(UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 2))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        serviceModeRow.addView(btnSvcModeStart, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 32), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        serviceModeRow.addView(btnSvcModeDuration, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 32), 1f))
        bonusBody.addView(serviceModeRow)

        val btnPickServiceStart = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 36)
            UiStyleHelper.applyTabularNums(this)
        }
        bonusBody.addView(
            btnPickServiceStart,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 36)).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )

        val serviceDurationBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 8))
            visibility = View.GONE
        }
        val svcDurRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
        }
        val initDurInfo = selectedServiceStartDate?.let {
            ShiftAllowanceHelper.computeServiceDurationPure(it, serviceDurationRefDate)
        }
        val etSvcYears = makeSmallNumField(initDurInfo?.years?.toString().orEmpty(), decimal = false).apply {
            hint = "0"
        }
        val etSvcMonths = makeSmallNumField(initDurInfo?.months?.toString().orEmpty(), decimal = false).apply {
            hint = "0"
        }
        svcDurRow1.addView(etSvcYears, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 52), LinearLayout.LayoutParams.WRAP_CONTENT))
        svcDurRow1.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.service_unit_years_short)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(UiStyleHelper.dp(context, 5), 0, UiStyleHelper.dp(context, 10), 0)
            }
        )
        svcDurRow1.addView(etSvcMonths, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 52), LinearLayout.LayoutParams.WRAP_CONTENT))
        svcDurRow1.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.unit_month_short)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(UiStyleHelper.dp(context, 5), 0, UiStyleHelper.dp(context, 10), 0)
            }
        )
        val btnSvcRefDate = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 32)
            setPadding(UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 2))
            UiStyleHelper.applyTabularNums(this)
        }
        svcDurRow1.addView(btnSvcRefDate, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 32), 1f))
        serviceDurationBox.addView(svcDurRow1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        serviceDurationBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.service_mode_accrued_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            }
        )
        bonusBody.addView(
            serviceDurationBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )

        val tvServiceLiveBox = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setLineSpacing(0f, 1.22f)
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
            UiStyleHelper.applyTabularNums(this)
            visibility = View.GONE
        }
        bonusBody.addView(
            tvServiceLiveBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )

        val expBonusSwitchCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, surfaceBg, 10f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
            visibility = View.GONE
        }
        val expSwitchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvExpSwitchTitle = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.service_exp_bonus_switch_title)
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val swAutoExpBonus = Switch(context).apply {
            isChecked = autoExpBonusState
            UiStyleHelper.applySwitchTheme(context, this)
        }
        expSwitchRow.addView(tvExpSwitchTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        expSwitchRow.addView(swAutoExpBonus)
        val tvExpSwitchSub = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            setLineSpacing(0f, 1.18f)
            setPadding(0, UiStyleHelper.dp(context, 3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        expBonusSwitchCard.addView(expSwitchRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        expBonusSwitchCard.addView(tvExpSwitchSub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bonusBody.addView(
            expBonusSwitchCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        bonusBody.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        bonusBody.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )

        fun refreshBonusCardSummary() {
            val todayNow = LocalDate.now()
            val summaryParts = ArrayList<String>(3)
            val svcStart = selectedServiceStartDate
            if (svcStart != null) {
                val dur = ShiftAllowanceHelper.computeServiceDurationPure(svcStart, todayNow)
                summaryParts.add(DemoModeHelper.str(context, R.string.service_duration_compact, dur.years, dur.months))
            }
            if (selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                if (summaryParts.isEmpty()) {
                    bonusCard.summaryTv.text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_none)
                    bonusCard.summaryTv.setTextColor(mutedColor)
                } else {
                    bonusCard.summaryTv.text = summaryParts.joinToString(" • ")
                    bonusCard.summaryTv.setTextColor(primaryColor)
                }
            } else {
                val mLbl = shortMonthNames.getOrElse(selectedBonusMonth - 1) { selectedBonusMonth.toString() }
                val modeLbl = if (selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO) {
                    val autoRule = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
                        ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
                        svcStart,
                        todayNow.year,
                        selectedTesProfile
                    )
                    when (autoRule.effectiveMode) {
                        ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 -> "Auto 4 %"
                        ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 -> "Auto 5 %"
                        ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 -> "Auto 6 %"
                        ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 -> "Auto 50 %"
                        else -> DemoModeHelper.str(context, R.string.allowance_holiday_bonus_auto)
                    }
                } else {
                    bonusLabelByKey[selectedBonusMode].orEmpty()
                }
                summaryParts.add("$modeLbl • $mLbl")
                bonusCard.summaryTv.text = summaryParts.joinToString(" • ")
                bonusCard.summaryTv.setTextColor(primaryColor)
            }
            bonusCard.summaryTv.visibility = View.VISIBLE
        }

        fun updateServiceUi() {
            val todayNow = LocalDate.now()
            val fmtSingle = ShiftDomainUtils.FMT_DATE_SINGLE
            val isStartMode = serviceInputMode == 0
            btnSvcModeStart.background = if (isStartMode) UiStyleHelper.rippleHairlineBg(context, iBg, 8f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
            btnSvcModeStart.setTextColor(if (isStartMode) infoFgColor else secondaryColor)
            btnSvcModeStart.setTypeface(null, if (isStartMode) Typeface.BOLD else Typeface.NORMAL)
            btnSvcModeDuration.background = if (!isStartMode) UiStyleHelper.rippleHairlineBg(context, iBg, 8f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
            btnSvcModeDuration.setTextColor(if (!isStartMode) infoFgColor else secondaryColor)
            btnSvcModeDuration.setTypeface(null, if (!isStartMode) Typeface.BOLD else Typeface.NORMAL)

            val nextStartVis = if (isStartMode) View.VISIBLE else View.GONE
            val nextDurVis = if (!isStartMode) View.VISIBLE else View.GONE
            if (btnPickServiceStart.visibility != nextStartVis || serviceDurationBox.visibility != nextDurVis) {
                UiStyleHelper.beginSmoothLayoutTransition(bonusBody, 140L)
                btnPickServiceStart.visibility = nextStartVis
                serviceDurationBox.visibility = nextDurVis
            }

            val svcStart = selectedServiceStartDate
            btnClearService.visibility = if (svcStart != null) View.VISIBLE else View.GONE
            btnPickServiceStart.text = if (svcStart != null) {
                DemoModeHelper.str(context, R.string.service_start_date_selected, svcStart.format(fmtSingle))
            } else {
                DemoModeHelper.str(context, R.string.service_start_date_pick)
            }
            btnPickServiceStart.background = if (svcStart != null) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
            }
            btnPickServiceStart.setTextColor(if (svcStart != null) infoFgColor else secondaryColor)

            btnSvcRefDate.text = DemoModeHelper.str(context, R.string.service_ref_date_btn, serviceDurationRefDate.format(fmtSingle))
            btnSvcRefDate.background = UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
            btnSvcRefDate.setTextColor(primaryColor)

            if (svcStart != null) {
                val durNow = ShiftAllowanceHelper.computeServiceDurationPure(svcStart, todayNow)
                val bonusRuleNow = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
                    ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
                    svcStart,
                    todayNow.year,
                    selectedTesProfile
                )
                val lines = ArrayList<String>(4)
                lines.add(
                    DemoModeHelper.str(
                        context,
                        R.string.service_live_now_line,
                        durNow.years,
                        durNow.months,
                        svcStart.format(fmtSingle)
                    )
                )
                val tierPctStr = when (bonusRuleNow.effectiveMode) {
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 -> "4 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 -> "5 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 -> "6 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 -> "50 %"
                    else -> null
                }
                if (tierPctStr != null) {
                    val vacHint = bonusRuleNow.vacationDaysHint
                    if (vacHint != null && vacHint > 0) {
                        lines.add(
                            DemoModeHelper.str(
                                context,
                                R.string.service_live_holiday_tier_days,
                                todayNow.year,
                                tierPctStr,
                                vacHint
                            )
                        )
                    } else {
                        lines.add(
                            DemoModeHelper.str(
                                context,
                                R.string.service_live_holiday_tier,
                                todayNow.year,
                                tierPctStr
                            )
                        )
                    }
                }
                val nextMs = ShiftAllowanceHelper.resolveNextServiceMilestonePure(svcStart, todayNow, selectedTesProfile)
                if (nextMs != null) {
                    lines.add(ShiftAllowanceHelper.formatServiceMilestone(context, nextMs))
                }
                if (selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_SOSTES) {
                    lines.add(DemoModeHelper.str(context, R.string.service_sostes_table_note))
                }
                tvServiceLiveBox.text = lines.joinToString("\n")
                tvServiceLiveBox.visibility = View.VISIBLE

                val supportsAutoExp = selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_SOTE ||
                    selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_TPTES
                expBonusSwitchCard.visibility = if (supportsAutoExp) View.VISIBLE else View.GONE
                if (supportsAutoExp) {
                    val expPctNow = ShiftAllowanceHelper.resolveExperienceBonusPercentPure(
                        svcStart,
                        todayNow,
                        selectedTesProfile,
                        enabled = true
                    )
                    val parsedBase = ShiftDomainUtils.parsePositiveDecimal(editAmount.text?.toString().orEmpty())
                    val curDiv = editDivisor.text?.toString()?.trim()?.toIntOrNull()?.coerceIn(100, 220)
                        ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
                    if (autoExpBonusState) {
                        if (expPctNow > 0.0 && parsedBase != null && selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                            val boosted = parsedBase * (1.0 + expPctNow / 100.0)
                            val boostedHourly = boosted / curDiv.toDouble()
                            tvExpSwitchSub.text = DemoModeHelper.str(
                                context,
                                R.string.service_exp_bonus_active_preview,
                                Math.round(expPctNow).toInt(),
                                ShiftAllowanceHelper.formatEuros(parsedBase, en),
                                ShiftAllowanceHelper.formatEuros(boosted, en),
                                ShiftAllowanceHelper.formatEuros(boostedHourly, en)
                            )
                            tvExpSwitchSub.setTextColor(posFgColor)
                        } else if (expPctNow <= 0.0) {
                            tvExpSwitchSub.text = DemoModeHelper.str(context, R.string.service_exp_bonus_active_pending)
                            tvExpSwitchSub.setTextColor(infoFgColor)
                        } else {
                            tvExpSwitchSub.text = DemoModeHelper.str(context, R.string.service_exp_bonus_switch_sub)
                            tvExpSwitchSub.setTextColor(mutedColor)
                        }
                    } else {
                        tvExpSwitchSub.text = DemoModeHelper.str(context, R.string.service_exp_bonus_switch_sub)
                        tvExpSwitchSub.setTextColor(mutedColor)
                    }
                }
            } else {
                tvServiceLiveBox.visibility = View.GONE
                expBonusSwitchCard.visibility = View.GONE
            }
            tvBonusAutoHint.visibility = if (selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO && svcStart == null) {
                tvBonusAutoHint.text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_auto_need_service)
                View.VISIBLE
            } else {
                View.GONE
            }
            refreshBonusCardSummary()
            updateLivePreviews()
        }
        refreshServiceUiRef = ::updateServiceUi

        var syncingServiceFields = false
        fun applyDurationInputsToStartDate() {
            val rawY = etSvcYears.text?.toString().orEmpty().trim()
            val rawM = etSvcMonths.text?.toString().orEmpty().trim()
            if (rawY.isEmpty() && rawM.isEmpty()) {
                selectedServiceStartDate = null
                updateServiceUi()
                return
            }
            val yVal = rawY.toIntOrNull()?.coerceIn(0, 60) ?: 0
            val mVal = rawM.toIntOrNull()?.coerceIn(0, 11) ?: 0
            val wasNull = selectedServiceStartDate == null
            selectedServiceStartDate = ShiftAllowanceHelper.computeServiceStartFromDurationPure(
                serviceDurationRefDate,
                yVal,
                mVal
            )
            if (wasNull && selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                selectedBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO
                refreshBonusChipsRef?.invoke()
            } else {
                updateServiceUi()
            }
        }

        btnSvcModeStart.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            serviceInputMode = 0
            updateServiceUi()
        }
        btnSvcModeDuration.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            serviceInputMode = 1
            selectedServiceStartDate?.let { sd ->
                val dInfo = ShiftAllowanceHelper.computeServiceDurationPure(sd, serviceDurationRefDate)
                syncingServiceFields = true
                try {
                    etSvcYears.setText(dInfo.years.toString())
                    etSvcMonths.setText(dInfo.months.toString())
                } finally {
                    syncingServiceFields = false
                }
            }
            updateServiceUi()
        }
        btnPickServiceStart.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val initD = selectedServiceStartDate ?: LocalDate.now().minusYears(3)
            UiStyleHelper.createDatePickerDialog(
                context,
                UiStyleHelper.pickerDialogTheme(context),
                { _, y, m0, day ->
                    val wasNull = selectedServiceStartDate == null
                    selectedServiceStartDate = LocalDate.of(y, m0 + 1, day)
                    if (wasNull && selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                        selectedBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO
                        refreshBonusChipsRef?.invoke()
                    } else {
                        updateServiceUi()
                    }
                },
                initD.year,
                initD.monthValue - 1,
                initD.dayOfMonth
            ).show()
        }
        btnSvcRefDate.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val initD = serviceDurationRefDate
            UiStyleHelper.createDatePickerDialog(
                context,
                UiStyleHelper.pickerDialogTheme(context),
                { _, y, m0, day ->
                    serviceDurationRefDate = LocalDate.of(y, m0 + 1, day)
                    applyDurationInputsToStartDate()
                },
                initD.year,
                initD.monthValue - 1,
                initD.dayOfMonth
            ).show()
        }
        etSvcYears.doAfterTextChanged { if (serviceInputMode == 1 && !syncingServiceFields) applyDurationInputsToStartDate() }
        etSvcMonths.doAfterTextChanged { if (serviceInputMode == 1 && !syncingServiceFields) applyDurationInputsToStartDate() }
        btnClearService.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedServiceStartDate = null
            autoExpBonusState = false
            swAutoExpBonus.isChecked = false
            syncingServiceFields = true
            try {
                etSvcYears.setText("")
                etSvcMonths.setText("")
            } finally {
                syncingServiceFields = false
            }
            if (selectedBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO) {
                selectedBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_NONE
                refreshBonusChipsRef?.invoke()
            } else {
                updateServiceUi()
            }
        }
        swAutoExpBonus.setOnCheckedChangeListener { _, isChecked ->
            autoExpBonusState = isChecked
            updateServiceUi()
        }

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
            val nextBonusMonthVis = if (selectedBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                View.VISIBLE
            } else {
                View.GONE
            }
            if (bonusMonthSection.visibility != nextBonusMonthVis) {
                UiStyleHelper.beginSmoothLayoutTransition(bonusBody, 150L)
                bonusMonthSection.visibility = nextBonusMonthVis
            }
            updateServiceUi()
        }
        refreshBonusChipsRef = ::updateBonusChipStyles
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
            refreshBonusCardSummary()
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
        bonusBody.addView(bonusRow1)
        bonusBody.addView(bonusRow2)
        bonusBody.addView(tvBonusAutoHint)
        bonusBody.addView(bonusMonthSection)
        bonusBody.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            }
        )
        contentContainer.addView(
            bonusCard.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        // =====================================================================
        // KORTTI 5: TYÖSUHDE-EDUT (luontoisedut & kuukausivähennykset)
        // =====================================================================
        val benefitsCard = createCollapsibleCard(
            titleText = DemoModeHelper.str(context, R.string.salary_card_benefits_title),
            initialExpanded = false
        )
        val benefitsBody = benefitsCard.body
        val benefitsListHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tvBenefitsEmpty = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.benefits_empty_hint)
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setLineSpacing(0f, 1.2f)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
        }

        fun formatBenefitKindShort(kind: String): String = when (kind) {
            ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION -> DemoModeHelper.str(context, R.string.benefit_kind_tax_free_short)
            ShiftAllowanceHelper.BENEFIT_KIND_NET_DEDUCTION -> DemoModeHelper.str(context, R.string.benefit_kind_net_short)
            else -> DemoModeHelper.str(context, R.string.benefit_kind_taxable_short)
        }

        fun populateBenefitsSection() {
            benefitsListHost.removeAllViews()
            val items = ShiftAllowanceHelper.getFringeBenefits(context)
            val nowYm = YearMonth.now()
            val impactNow = ShiftAllowanceHelper.computeMonthlyBenefitsImpactPure(items, nowYm)
            if (items.isEmpty()) {
                tvBenefitsEmpty.visibility = View.VISIBLE
                benefitsCard.summaryTv.text = DemoModeHelper.str(context, R.string.benefits_summary_none)
                benefitsCard.summaryTv.setTextColor(mutedColor)
            } else {
                tvBenefitsEmpty.visibility = View.GONE
                val sumParts = ArrayList<String>(3)
                sumParts.add(
                    if (items.size == 1) {
                        DemoModeHelper.str(context, R.string.benefits_summary_chip_one)
                    } else {
                        DemoModeHelper.str(context, R.string.benefits_summary_chip_many, items.size)
                    }
                )
                val moShort = DemoModeHelper.str(context, R.string.unit_month_short)
                if (impactNow.taxFreeDeductionEuros > 0.0) {
                    sumParts.add("−${ShiftAllowanceHelper.formatEuros(impactNow.taxFreeDeductionEuros, en)}/$moShort")
                }
                if (impactNow.taxableOnTopEuros > 0.0) {
                    sumParts.add("+${ShiftAllowanceHelper.formatEuros(impactNow.taxableOnTopEuros, en)}/$moShort")
                }
                if (impactNow.netDeductionEuros > 0.0) {
                    sumParts.add(
                        DemoModeHelper.str(
                            context,
                            R.string.benefits_summary_net_short,
                            ShiftAllowanceHelper.formatEuros(impactNow.netDeductionEuros, en),
                            moShort
                        )
                    )
                }
                benefitsCard.summaryTv.text = sumParts.joinToString(" • ")
                benefitsCard.summaryTv.setTextColor(primaryColor)

                val fmtD = ShiftDomainUtils.FMT_DATE_SINGLE
                for (ben in items) {
                    val isActiveNow = ShiftAllowanceHelper.isBenefitActiveInMonthPure(ben, nowYm)
                    val rangeStr = if (ben.endDate != null) {
                        "${ben.startDate.format(fmtD)}–${ben.endDate.format(fmtD)}"
                    } else {
                        DemoModeHelper.str(context, R.string.benefit_ongoing_from, ben.startDate.format(fmtD))
                    }
                    val signPrefix = when (ben.kind) {
                        ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION,
                        ShiftAllowanceHelper.BENEFIT_KIND_NET_DEDUCTION -> "−"
                        else -> "+"
                    }
                    val amtStr = "$signPrefix${ShiftAllowanceHelper.formatEuros(ben.monthlyAmount, en)}/$moShort"
                    val r = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.rippleHairlineBg(context, surfaceBg, 9f)
                        setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7))
                        alpha = if (isActiveNow) 1f else 0.72f
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showFringeBenefitDialog(context, existing = ben) { savedBen ->
                                ShiftAllowanceHelper.upsertFringeBenefit(context, savedBen)
                                mutatedLive = true
                                populateBenefitsSection()
                            }
                        }
                    }
                    val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    col.addView(
                        TextView(context).apply {
                            text = "${ben.name} • $amtStr"
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                            setTypeface(typeface, Typeface.BOLD)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    col.addView(
                        TextView(context).apply {
                            text = "${formatBenefitKindShort(ben.kind)} • $rangeStr"
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
                    r.addView(
                        createDeleteChip {
                            UiStyleHelper.showConfirmBottomSheet(
                                context = context,
                                header = DemoModeHelper.str(context, R.string.benefit_delete_confirm_title),
                                message = DemoModeHelper.str(context, R.string.benefit_delete_confirm_body, "${ben.name} ($amtStr)"),
                                positiveLabel = DemoModeHelper.str(context, R.string.allowance_salary_clear),
                                style = UiStyleHelper.ConfirmStyle.DANGER,
                                onPositive = {
                                    ShiftAllowanceHelper.deleteFringeBenefit(context, ben.id)
                                    mutatedLive = true
                                    populateBenefitsSection()
                                }
                            )
                        }
                    )
                    benefitsListHost.addView(
                        r,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiStyleHelper.dp(context, 6)
                        }
                    )
                }
            }
            benefitsCard.summaryTv.visibility = View.VISIBLE
        }

        val btnAddBenefit = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.benefits_add_btn)
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, iBg, 9f, strokeHex = iBd)
            minHeight = 0
            minimumHeight = UiStyleHelper.dp(context, 36)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showFringeBenefitDialog(context, existing = null) { savedBen ->
                    ShiftAllowanceHelper.upsertFringeBenefit(context, savedBen)
                    mutatedLive = true
                    populateBenefitsSection()
                }
            }
        }
        benefitsBody.addView(tvBenefitsEmpty)
        benefitsBody.addView(benefitsListHost)
        benefitsBody.addView(btnAddBenefit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 36)))
        populateBenefitsSection()
        contentContainer.addView(
            benefitsCard.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )

        root.addView(
            scrollWrap,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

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

            editAmount.hint = if (isMonthly) "2850" else "17${decSep}50"
            val nextMonthlyVis = if (isMonthly) View.VISIBLE else View.GONE
            val nextBonusCardVis = if (enabledState && isMonthly) View.VISIBLE else View.GONE
            if (divisorSection.visibility != nextMonthlyVis || bonusCard.card.visibility != nextBonusCardVis) {
                UiStyleHelper.beginSmoothLayoutTransition(contentContainer, 165L)
            }
            divisorSection.visibility = nextMonthlyVis
            bonusCard.card.visibility = nextBonusCardVis
            populateWorkHistorySection()
            populateOverridesSection()
            updateLivePreviews()
            refreshServiceUiRef?.invoke()
        }
        refreshModeUiRef = ::updateModeUi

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

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = UiStyleHelper.dp(context, 72),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }
        )
        var savedAndClosed = false
        dialog.setOnDismissListener {
            if (mutatedLive && !savedAndClosed) {
                onSaved()
            }
        }

        // Kiinteä alapalkki: Poista | Tallenna + Sulje
        root.addView(
            View(context).apply { setBackgroundColor(hairlineColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = UiStyleHelper.dp(context, 6)
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        var btnClearRef: Button? = null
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
            btnClearRef = btnClear
            actionRow.addView(btnClear, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        }
        fun updateMasterEnabledUi(animate: Boolean) {
            val euroVis = if (enabledState) View.VISIBLE else View.GONE
            val bonusVis = if (enabledState && selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) View.VISIBLE else View.GONE
            if (animate) {
                UiStyleHelper.beginSmoothLayoutTransition(root, 175L)
            }
            baseCard.visibility = euroVis
            taxCard.card.visibility = euroVis
            paydayCard.card.visibility = euroVis
            bonusCard.card.visibility = bonusVis
            benefitsCard.card.visibility = euroVis
            btnClearRef?.visibility = euroVis
        }
        refreshMasterVisRef = ::updateMasterEnabledUi
        updateMasterEnabledUi(animate = false)
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                fun saveTesProfileOnly() {
                    ShiftAllowanceHelper.saveTesSettings(
                        context = context,
                        profileKey = selectedTesProfile,
                        customRules = if (selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_CUSTOM) readCurrentCustomRulesDraft() else null
                    )
                }
                if (!enabledState) {
                    saveTesProfileOnly()
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, false)
                    savedAndClosed = true
                    dialog.dismiss()
                    onSaved()
                    return@setOnClickListener
                }
                val rawAmt = editAmount.text?.toString().orEmpty().trim()
                if (rawAmt.isEmpty()) {
                    saveTesProfileOnly()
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
                val rawIncomeLimitInput = editIncomeLimit.text?.toString().orEmpty().trim()
                val parsedIncomeLimit: Double? = if (parsedTaxPct == null || rawIncomeLimitInput.isEmpty()) {
                    null
                } else {
                    val lim = ShiftDomainUtils.parsePositiveDecimal(rawIncomeLimitInput)
                    if (lim == null || lim > ShiftAllowanceHelper.MAX_TAX_INCOME_LIMIT_EUROS) {
                        Toast.makeText(context, DemoModeHelper.str(context, R.string.salary_tax_income_limit_invalid), Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    lim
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
                val taxValueChanged = parsedTaxPct != null && (
                    initialTaxPct == null || abs(parsedTaxPct - (initialTaxPct ?: 0.0)) >= 0.005
                )

                fun finalizeAllSaves(
                    salaryChoice: Pair<Boolean, LocalDate>?,
                    taxChoice: Pair<LocalDate, Boolean>?
                ) {
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(context, true)
                    if (salaryChoice != null) {
                        val (applyToOlder, effectiveFrom) = salaryChoice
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
                    } else if (initialVal <= 0.0) {
                        ShiftAllowanceHelper.saveSalarySettings(
                            context = context,
                            mode = selectedMode,
                            value = parsed,
                            monthlyDivisor = div,
                            applyToOlder = true
                        )
                    }
                    ShiftAllowanceHelper.saveTesSettings(
                        context = context,
                        profileKey = selectedTesProfile,
                        customRules = if (selectedTesProfile == ShiftAllowanceHelper.TES_PROFILE_CUSTOM) readCurrentCustomRulesDraft() else null
                    )
                    ShiftAllowanceHelper.saveDefaultWorkTimePercent(context, effectiveWorkPctSave)
                    ShiftAllowanceHelper.saveServiceSettings(
                        context = context,
                        serviceStartDate = selectedServiceStartDate,
                        autoExperienceBonus = selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && autoExpBonusState
                    )
                    ShiftAllowanceHelper.saveHolidayBonusMode(context, effectiveBonusMode)
                    ShiftAllowanceHelper.saveHolidayBonusMonth(context, selectedBonusMonth)
                    ShiftAllowanceHelper.savePaydaySettings(context, selectedPaydayDay, selectedPayoutRule)
                    if (taxChoice != null) {
                        ShiftAllowanceHelper.saveTaxSettings(
                            context = context,
                            taxPercent = parsedTaxPct,
                            includeStatutory = includeStatutoryState,
                            statutoryPercent = parsedStatPct,
                            unionFeePercent = parsedUnionPct,
                            unionFeeMode = unionFeeModeState,
                            effectiveFrom = taxChoice.first,
                            replaceYear = taxChoice.second
                        )
                    } else if (parsedTaxPct == null) {
                        ShiftAllowanceHelper.saveTaxSettings(
                            context = context,
                            taxPercent = null,
                            includeStatutory = includeStatutoryState,
                            statutoryPercent = parsedStatPct,
                            unionFeePercent = parsedUnionPct,
                            unionFeeMode = unionFeeModeState,
                            effectiveFrom = LocalDate.of(LocalDate.now().year, 1, 1),
                            replaceYear = true
                        )
                    } else {
                        val curYearEntries = ShiftAllowanceHelper.getTaxHistory(context)
                            .filter { e -> e.effectiveFrom.year == LocalDate.now().year }
                        val keepFrom = curYearEntries.lastOrNull()?.effectiveFrom
                            ?: LocalDate.of(LocalDate.now().year, 1, 1)
                        ShiftAllowanceHelper.saveTaxSettings(
                            context = context,
                            taxPercent = parsedTaxPct,
                            includeStatutory = includeStatutoryState,
                            statutoryPercent = parsedStatPct,
                            unionFeePercent = parsedUnionPct,
                            unionFeeMode = unionFeeModeState,
                            effectiveFrom = keepFrom,
                            replaceYear = curYearEntries.size <= 1
                        )
                    }
                    val targetLimitYear = taxChoice?.first?.year ?: LocalDate.now().year
                    if (targetLimitYear > LocalDate.now().year) {
                        if (parsedIncomeLimit != initialIncomeLimit) {
                            ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, parsedIncomeLimit, targetLimitYear)
                        }
                    } else {
                        ShiftAllowanceHelper.saveTaxIncomeLimitEuros(
                            context,
                            if (parsedTaxPct != null) parsedIncomeLimit else null,
                            targetLimitYear
                        )
                    }
                    onSaved()
                }

                val flushLiveChangesIfCancelled: () -> Unit = {
                    if (mutatedLive) onSaved()
                }
                fun continueWithTaxStep(salaryChoice: Pair<Boolean, LocalDate>?) {
                    if (taxValueChanged && parsedTaxPct != null) {
                        showTaxEffectiveDateDialog(
                            context = context,
                            newTaxPercent = parsedTaxPct,
                            hadPreviousTax = initialTaxPct != null,
                            onCancel = flushLiveChangesIfCancelled
                        ) { taxFrom, replaceYr ->
                            finalizeAllSaves(salaryChoice, taxFrom to replaceYr)
                        }
                    } else {
                        finalizeAllSaves(salaryChoice, null)
                    }
                }

                savedAndClosed = true
                dialog.dismiss()
                if (changedExisting) {
                    val currentHistoryNow = ShiftAllowanceHelper.getSalaryHistory(context)
                    val currentEffectiveNow = ShiftAllowanceHelper.getCurrentEffectiveSalary(context)
                    val unitStr = if (selectedMode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                        "/h"
                    } else {
                        "/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                    }
                    val formattedNewSalary = "${ShiftAllowanceHelper.formatEuros(parsed, en)}$unitStr"
                    showSalaryScopeConfirmDialog(
                        context = context,
                        newSalaryLabel = formattedNewSalary,
                        currentStepStart = currentEffectiveNow?.effectiveFrom,
                        hasMultiStepHistory = currentHistoryNow.size > 1,
                        onCancel = flushLiveChangesIfCancelled
                    ) { applyToOlder, effectiveFrom ->
                        continueWithTaxStep(applyToOlder to effectiveFrom)
                    }
                } else {
                    continueWithTaxStep(null)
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
        if (expandTaxCard && enabledState) {
            scroll.post {
                scroll.smoothScrollTo(0, taxCard.card.top)
            }
        }
    }

    private fun showSalaryHistoryEntryDialog(
        context: Context,
        existing: SalaryHistoryEntry?,
        defaultMode: String,
        defaultDivisor: Int,
        defaultFromDate: LocalDate,
        pickerInitialDate: LocalDate = defaultFromDate,
        epochOnlyCurrentEntry: SalaryHistoryEntry?,
        onSave: (entry: SalaryHistoryEntry, movedCurrentStart: LocalDate?, addAnother: Boolean) -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)

        var modeState = existing?.mode ?: defaultMode
        var pickedFromDate = defaultFromDate
        val today = LocalDate.now()
        var movedCurrentDate: LocalDate? = epochOnlyCurrentEntry?.let {
            val cand = LocalDate.of(today.year, 1, 1)
            if (cand.isAfter(pickedFromDate)) cand else pickedFromDate.plusYears(1).coerceAtMost(today)
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (existing != null) R.string.salary_history_edit_title else R.string.salary_history_add_title
                )
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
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
        root.addView(modeRow)

        val editAmt = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
            if (existing != null && existing.value > 0.0) {
                setText(ShiftDomainUtils.formatDecimal(existing.value, en, 2).replace(" ", ""))
            }
        }
        root.addView(
            editAmt,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        val initEntryDiv = existing?.monthlyDivisor ?: defaultDivisor
        var entryDivExpanded = initEntryDiv != ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
        val divContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val divToggleBtn = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.END
            background = UiStyleHelper.rippleTransparentBg(context, 6f)
            setPadding(UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
        }
        val divRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (entryDivExpanded) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
        }
        divRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        val editDiv = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initEntryDiv.toString())
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, altBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
        }
        fun refreshEntryDivToggle() {
            val curDiv = (editDiv.text?.toString().orEmpty().trim().toIntOrNull()
                ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
            divToggleBtn.text = DemoModeHelper.str(
                context,
                R.string.salary_divisor_toggle_chip,
                curDiv,
                if (entryDivExpanded) "▴" else "▾"
            )
        }
        refreshEntryDivToggle()
        divToggleBtn.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            entryDivExpanded = !entryDivExpanded
            UiStyleHelper.beginSmoothLayoutTransition(divContainer, 145L)
            divRow.visibility = if (entryDivExpanded) View.VISIBLE else View.GONE
            refreshEntryDivToggle()
        }
        editDiv.doAfterTextChanged { refreshEntryDivToggle() }
        divRow.addView(editDiv, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 78), LinearLayout.LayoutParams.WRAP_CONTENT))
        divContainer.addView(divToggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        divContainer.addView(divRow)
        root.addView(divContainer)

        fun refreshModeButtons() {
            val isMo = modeState == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            btnMonthly.background = if (isMo) UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            btnMonthly.setTextColor(if (isMo) infoFgColor else secondaryColor)
            btnHourly.background = if (!isMo) UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd) else UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            btnHourly.setTextColor(if (!isMo) infoFgColor else secondaryColor)
            editAmt.hint = if (isMo) "2850" else "17${ShiftDomainUtils.decimalSeparator(en)}50"
            val nextDivVis = if (isMo) View.VISIBLE else View.GONE
            if (divContainer.visibility != nextDivVis) {
                UiStyleHelper.beginSmoothLayoutTransition(root, 150L)
                divContainer.visibility = nextDivVis
            }
        }
        btnMonthly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            modeState = ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            refreshModeButtons()
        }
        btnHourly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            modeState = ShiftAllowanceHelper.SALARY_MODE_HOURLY
            refreshModeButtons()
        }
        refreshModeButtons()

        var btnMovedCurrent: Button? = null
        fun refreshMovedCurrentLabel() {
            val mc = movedCurrentDate
            if (epochOnlyCurrentEntry != null && mc != null) {
                btnMovedCurrent?.text = DemoModeHelper.str(
                    context,
                    R.string.salary_history_move_current_btn,
                    mc.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                )
            }
        }

        fun formatFromDateButtonLabel(d: LocalDate): String = if (d == EPOCH_DATE) {
            DemoModeHelper.str(context, R.string.salary_history_initial_label)
        } else {
            DemoModeHelper.str(context, R.string.salary_history_from_date, d.format(ShiftDomainUtils.FMT_DATE_SINGLE))
        }

        val btnFromDate = Button(context).apply {
            isAllCaps = false
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            UiStyleHelper.applyTabularNums(this)
            text = formatFromDateButtonLabel(pickedFromDate)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val seedDate = if (pickedFromDate == EPOCH_DATE) {
                    if (pickerInitialDate == EPOCH_DATE) LocalDate.of(today.year, 1, 1) else pickerInitialDate
                } else {
                    pickedFromDate
                }
                UiStyleHelper.createDatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        pickedFromDate = LocalDate.of(y, m + 1, d)
                        text = formatFromDateButtonLabel(pickedFromDate)
                        val curMove = movedCurrentDate
                        if (epochOnlyCurrentEntry != null && curMove != null && !curMove.isAfter(pickedFromDate)) {
                            movedCurrentDate = pickedFromDate.plusMonths(1).coerceAtMost(today)
                            refreshMovedCurrentLabel()
                        }
                    },
                    seedDate.year,
                    seedDate.monthValue - 1,
                    seedDate.dayOfMonth
                ).show()
            }
        }
        root.addView(
            btnFromDate,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        if (epochOnlyCurrentEntry != null && movedCurrentDate != null) {
            val curAmtStr = if (epochOnlyCurrentEntry.mode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                "${ShiftAllowanceHelper.formatEuros(epochOnlyCurrentEntry.value, en)}/h"
            } else {
                "${ShiftAllowanceHelper.formatEuros(epochOnlyCurrentEntry.value, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
            }
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.salary_history_move_current_note, curAmtStr)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
                }
            )
            btnMovedCurrent = Button(context).apply {
                isAllCaps = false
                setTextColor(infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val curVal = movedCurrentDate ?: LocalDate.of(today.year, 1, 1)
                    UiStyleHelper.createDatePickerDialog(
                        context,
                        UiStyleHelper.pickerDialogTheme(context),
                        { _, y, m, d ->
                            movedCurrentDate = LocalDate.of(y, m + 1, d)
                            refreshMovedCurrentLabel()
                        },
                        curVal.year,
                        curVal.monthValue - 1,
                        curVal.dayOfMonth
                    ).show()
                }
            }
            refreshMovedCurrentLabel()
            btnMovedCurrent?.let { moveBtn ->
                root.addView(
                    moveBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                        bottomMargin = UiStyleHelper.dp(context, 8)
                    }
                )
            }
        }

        val entryDialog = UiStyleHelper.createBottomSheetDialog(context, root)
        fun submitSalaryHistoryEntry(addAnother: Boolean) {
            val parsed = ShiftDomainUtils.parsePositiveDecimal(editAmt.text?.toString())
            if (parsed == null) {
                Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_salary_invalid), Toast.LENGTH_SHORT).show()
                return
            }
            val div = (editDiv.text?.toString()?.trim()?.toIntOrNull()
                ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
            val safeMoved = movedCurrentDate?.takeIf { epochOnlyCurrentEntry != null && it.isAfter(pickedFromDate) }
            entryDialog.dismiss()
            onSave(
                SalaryHistoryEntry(
                    effectiveFrom = pickedFromDate,
                    mode = modeState,
                    value = parsed,
                    monthlyDivisor = div
                ),
                safeMoved,
                addAnother
            )
        }
        val btnSaveEntry = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                submitSalaryHistoryEntry(addAnother = false)
            }
        }
        root.addView(btnSaveEntry, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        if (existing == null) {
            val btnSaveAndAdd = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_history_save_and_add_another)
                isAllCaps = false
                setTextColor(infoFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    submitSalaryHistoryEntry(addAnother = true)
                }
            }
            root.addView(
                btnSaveAndAdd,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                    topMargin = UiStyleHelper.dp(context, 6)
                }
            )
        }
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, entryDialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        entryDialog.show()
    }

    private fun showTaxEffectiveDateDialog(
        context: Context,
        newTaxPercent: Double,
        hadPreviousTax: Boolean,
        onCancel: (() -> Unit)? = null,
        onPicked: (effectiveFrom: LocalDate, replaceYear: Boolean) -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val today = LocalDate.now()
        val allowNextYear = ShiftAllowanceHelper.canEnterNextYearTaxCard(today)
        val yearStart = LocalDate.of(today.year, 1, 1)
        val nextYearStart = LocalDate.of(today.year + 1, 1, 1)
        val yearEnd = LocalDate.of(ShiftAllowanceHelper.maxAllowedTaxCardYear(today), 12, 31)
        val monthStart = today.withDayOfMonth(1)
        val pctStr = ShiftDomainUtils.formatDecimal(newTaxPercent, en, 1)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_scope_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_scope_body, pctStr, today.year)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 14))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val taxDialog = UiStyleHelper.createBottomSheetDialog(context, root)
        var pickedTaxChoice = false
        taxDialog.setOnDismissListener {
            if (!pickedTaxChoice) onCancel?.invoke()
        }

        val btnYearStart = Button(context).apply {
            text = DemoModeHelper.str(
                context,
                R.string.salary_tax_scope_year_start,
                yearStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            )
            isAllCaps = false
            setTextColor(if (!hadPreviousTax || monthStart == yearStart) UiStyleHelper.onAccentColor() else secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = if (!hadPreviousTax || monthStart == yearStart) {
                UiStyleHelper.primaryButtonBg(context, 12f)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            }
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                pickedTaxChoice = true
                taxDialog.dismiss()
                onPicked(yearStart, true)
            }
        }
        root.addView(
            btnYearStart,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        if (monthStart.isAfter(yearStart)) {
            val btnMonthStart = Button(context).apply {
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_tax_scope_month_start,
                    monthStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                )
                isAllCaps = false
                setTextColor(if (hadPreviousTax) UiStyleHelper.onAccentColor() else secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = if (hadPreviousTax) {
                    UiStyleHelper.primaryButtonBg(context, 12f)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                }
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    pickedTaxChoice = true
                    taxDialog.dismiss()
                    onPicked(monthStart, false)
                }
            }
            root.addView(
                btnMonthStart,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
        }

        if (allowNextYear) {
            val btnNextYearStart = Button(context).apply {
                text = DemoModeHelper.str(
                    context,
                    R.string.salary_tax_scope_next_year_start,
                    nextYearStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                )
                isAllCaps = false
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    pickedTaxChoice = true
                    taxDialog.dismiss()
                    onPicked(nextYearStart, true)
                }
            }
            root.addView(
                btnNextYearStart,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)).apply {
                    bottomMargin = UiStyleHelper.dp(context, 8)
                }
            )
        }

        val btnPickCustom = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.salary_tax_scope_pick_date)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                pickedTaxChoice = true
                taxDialog.dismiss()
                val zone = ZoneId.systemDefault()
                var pickedFromPicker = false
                val picker = UiStyleHelper.createDatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        pickedFromPicker = true
                        val picked = LocalDate.of(y, m + 1, d)
                        onPicked(picked, picked == yearStart || picked == nextYearStart)
                    },
                    monthStart.year,
                    monthStart.monthValue - 1,
                    monthStart.dayOfMonth
                )
                picker.setOnDismissListener {
                    if (!pickedFromPicker) onCancel?.invoke()
                }
                picker.datePicker.minDate = yearStart.atStartOfDay(zone).toInstant().toEpochMilli()
                picker.datePicker.maxDate = yearEnd.atTime(23, 59).atZone(zone).toInstant().toEpochMilli()
                picker.setTitle(DemoModeHelper.str(context, R.string.salary_tax_scope_title))
                picker.show()
            }
        }
        root.addView(btnPickCustom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44)))
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, taxDialog, labelRes = R.string.ui_10cb154e),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 6)
            }
        )
        taxDialog.show()
    }

    private fun showTaxHistoryEntryDialog(
        context: Context,
        existing: TaxHistoryEntry?,
        defaultDate: LocalDate,
        onSave: (TaxHistoryEntry, Double?) -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val today = LocalDate.now()
        var pickedDate = existing?.effectiveFrom ?: defaultDate
        var lastLimitYearLoaded = pickedDate.year

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (existing != null) R.string.salary_tax_history_edit_title else R.string.salary_tax_history_add_title
                )
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        val editPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.salary_tax_input_hint)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
            if (existing != null) {
                setText(ShiftDomainUtils.formatDecimal(existing.taxPercent, en, 1).replace(" ", ""))
            }
        }
        root.addView(
            editPct,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 8)
            }
        )

        val validityHintTv = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            UiStyleHelper.applyTabularNums(this)
        }
        val limitRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 8))
        }
        val editEntryLimit = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "36000"
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.END
            background = UiStyleHelper.hairlineBg(context, altBg, 9f)
            setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 6))
            UiStyleHelper.applyTabularNums(this)
            ShiftAllowanceHelper.getTaxIncomeLimitEuros(context, pickedDate.year)?.let { lim ->
                setText(Math.round(lim).toString())
            }
        }
        limitRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_tax_income_limit_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) }
        )
        limitRow.addView(editEntryLimit, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 92), LinearLayout.LayoutParams.WRAP_CONTENT))
        limitRow.addView(
            TextView(context).apply {
                text = "€"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(UiStyleHelper.dp(context, 6), 0, UiStyleHelper.dp(context, 2), 0)
            }
        )

        fun updateValidityHint() {
            val endOfYr = LocalDate.of(pickedDate.year, 12, 31)
            validityHintTv.text = DemoModeHelper.str(
                context,
                R.string.salary_tax_history_validity_note,
                pickedDate.format(ShiftDomainUtils.FMT_DATE_SINGLE),
                endOfYr.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            )
            val showLimit = pickedDate.year >= today.year
            limitRow.visibility = if (showLimit) View.VISIBLE else View.GONE
            if (showLimit && pickedDate.year != lastLimitYearLoaded) {
                lastLimitYearLoaded = pickedDate.year
                val existingLim = ShiftAllowanceHelper.getTaxIncomeLimitEuros(context, pickedDate.year)
                editEntryLimit.setText(existingLim?.let { Math.round(it).toString() }.orEmpty())
            }
        }
        updateValidityHint()

        val btnDate = Button(context).apply {
            isAllCaps = false
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            UiStyleHelper.applyTabularNums(this)
            text = DemoModeHelper.str(
                context,
                R.string.salary_history_from_date,
                pickedDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            )
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                UiStyleHelper.createDatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        pickedDate = LocalDate.of(y, m + 1, d)
                        text = DemoModeHelper.str(
                            context,
                            R.string.salary_history_from_date,
                            pickedDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                        )
                        updateValidityHint()
                    },
                    pickedDate.year,
                    pickedDate.monthValue - 1,
                    pickedDate.dayOfMonth
                ).apply {
                    val zone = ZoneId.systemDefault()
                    val maxEnd = LocalDate.of(ShiftAllowanceHelper.maxAllowedTaxCardYear(LocalDate.now()), 12, 31)
                    datePicker.maxDate = maxEnd.atTime(23, 59).atZone(zone).toInstant().toEpochMilli()
                }.show()
            }
        }
        root.addView(
            btnDate,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)).apply {
                bottomMargin = UiStyleHelper.dp(context, 6)
            }
        )
        root.addView(validityHintTv)
        root.addView(limitRow)

        val d = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val v = ShiftDomainUtils.parsePositiveDecimal(editPct.text?.toString())
                if (v == null || v > ShiftAllowanceHelper.MAX_TAX_PERCENT) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.salary_tax_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val rawLim = editEntryLimit.text?.toString().orEmpty().trim()
                val parsedLim: Double? = if (pickedDate.year < today.year || rawLim.isEmpty()) {
                    null
                } else {
                    val lim = ShiftDomainUtils.parsePositiveDecimal(rawLim)
                    if (lim == null || lim > ShiftAllowanceHelper.MAX_TAX_INCOME_LIMIT_EUROS) {
                        Toast.makeText(context, DemoModeHelper.str(context, R.string.salary_tax_income_limit_invalid), Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    lim
                }
                d.dismiss()
                onSave(TaxHistoryEntry(pickedDate, v), parsedLim)
            }
        }
        root.addView(btnSave, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, d),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        d.show()
    }

    private fun showSalaryScopeConfirmDialog(
        context: Context,
        newSalaryLabel: String,
        currentStepStart: LocalDate?,
        hasMultiStepHistory: Boolean,
        onCancel: (() -> Unit)? = null,
        onChoose: (applyToOlder: Boolean, effectiveFrom: LocalDate) -> Unit
    ) {
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val defaultStart = LocalDate.now().withDayOfMonth(1)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 8))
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
                text = DemoModeHelper.str(context, R.string.allowance_salary_scope_body, newSalaryLabel)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 14))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val confirmDialog = UiStyleHelper.createBottomSheetDialog(context, root)
        var salaryScopeChosen = false
        confirmDialog.setOnDismissListener {
            if (!salaryScopeChosen) onCancel?.invoke()
        }

        val btnPickDate = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_scope_pick_date)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                salaryScopeChosen = true
                confirmDialog.dismiss()
                var pickedSalaryDate = false
                val picker = UiStyleHelper.createDatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        pickedSalaryDate = true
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
                picker.setOnDismissListener {
                    if (!pickedSalaryDate) onCancel?.invoke()
                }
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

        val updateOnlyCurrentStep = currentStepStart != null && (currentStepStart != EPOCH_DATE || hasMultiStepHistory)
        val secondaryBtnLabel = if (updateOnlyCurrentStep && currentStepStart != null) {
            val stepLabel = if (currentStepStart == EPOCH_DATE) {
                DemoModeHelper.str(context, R.string.salary_history_initial_label)
            } else {
                currentStepStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            }
            DemoModeHelper.str(context, R.string.allowance_salary_scope_update_current, stepLabel)
        } else {
            DemoModeHelper.str(context, R.string.allowance_salary_scope_update_older)
        }
        val btnSecondary = Button(context).apply {
            text = secondaryBtnLabel
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                salaryScopeChosen = true
                confirmDialog.dismiss()
                if (updateOnlyCurrentStep && currentStepStart != null) {
                    onChoose(false, currentStepStart)
                } else {
                    onChoose(true, defaultStart)
                }
            }
        }
        root.addView(
            btnSecondary,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 44))
        )
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, confirmDialog, labelRes = R.string.ui_10cb154e),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        confirmDialog.show()
    }

    private fun showFringeBenefitDialog(
        context: Context,
        existing: FringeBenefitEntry?,
        onSave: (FringeBenefitEntry) -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(iFg)
        val fmtD = ShiftDomainUtils.FMT_DATE_SINGLE

        var selectedKind = existing?.kind ?: ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION
        var startDate = existing?.startDate ?: LocalDate.now().withDayOfMonth(1)
        var endDate: LocalDate? = existing?.endDate

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (existing != null) R.string.benefit_dialog_edit_title else R.string.benefit_dialog_add_title
                )
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        val editName = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.benefit_name_hint)
            setText(existing?.name.orEmpty())
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9))
        }
        val editAmt = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "100"
            if (existing != null) {
                setText(ShiftDomainUtils.formatDecimal(existing.monthlyAmount, en, 2).replace(" ", ""))
            }
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 9))
            UiStyleHelper.applyTabularNums(this)
        }

        val kindRows = ArrayList<Triple<String, LinearLayout, Pair<TextView, TextView>>>()
        fun refreshKindStyles() {
            for ((k, box, tvs) in kindRows) {
                val active = k == selectedKind
                box.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                }
                tvs.first.setTextColor(if (active) infoFgColor else primaryColor)
                tvs.second.setTextColor(if (active) infoFgColor else mutedColor)
            }
        }

        // Pikavalinnat (näytetään uutta lisättäessä)
        if (existing == null) {
            val presets = listOf(
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_bike), "100", ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION),
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_phone), "20", ShiftAllowanceHelper.BENEFIT_KIND_TAXABLE_ON_TOP),
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_ev), "30", ShiftAllowanceHelper.BENEFIT_KIND_TAXABLE_ON_TOP),
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_transit), "65", ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION),
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_car), "", ShiftAllowanceHelper.BENEFIT_KIND_TAXABLE_ON_TOP),
                Triple(DemoModeHelper.str(context, R.string.benefit_preset_lunch), "", ShiftAllowanceHelper.BENEFIT_KIND_NET_DEDUCTION)
            )
            for (rowIdx in 0 until 2) {
                val pRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
                }
                for (colIdx in 0 until 3) {
                    val (pName, pAmt, pKind) = presets[rowIdx * 3 + colIdx]
                    val chip = Button(context).apply {
                        text = pName
                        isAllCaps = false
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                        setTextColor(secondaryColor)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 8f)
                        minHeight = 0
                        minimumHeight = UiStyleHelper.dp(context, 30)
                        setPadding(UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2), UiStyleHelper.dp(context, 5), UiStyleHelper.dp(context, 2))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            editName.setText(pName)
                            if (pAmt.isNotEmpty()) editAmt.setText(pAmt)
                            selectedKind = pKind
                            refreshKindStyles()
                        }
                    }
                    pRow.addView(
                        chip,
                        LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 30), 1f).apply {
                            if (colIdx < 2) marginEnd = UiStyleHelper.dp(context, 5)
                        }
                    )
                }
                root.addView(pRow)
            }
        }

        val nameAmtRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 8))
        }
        nameAmtRow.addView(editName, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.55f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        nameAmtRow.addView(editAmt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f))
        nameAmtRow.addView(
            TextView(context).apply {
                text = "€/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(UiStyleHelper.dp(context, 6), 0, 0, 0)
            }
        )
        root.addView(nameAmtRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val kindDefs = listOf(
            Triple(ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION, R.string.benefit_kind_tax_free_title, R.string.benefit_kind_tax_free_sub),
            Triple(ShiftAllowanceHelper.BENEFIT_KIND_TAXABLE_ON_TOP, R.string.benefit_kind_taxable_title, R.string.benefit_kind_taxable_sub),
            Triple(ShiftAllowanceHelper.BENEFIT_KIND_NET_DEDUCTION, R.string.benefit_kind_net_title, R.string.benefit_kind_net_sub)
        )
        for ((kKey, tRes, sRes) in kindDefs) {
            val kBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedKind = kKey
                    refreshKindStyles()
                }
            }
            val tvT = TextView(context).apply {
                text = DemoModeHelper.str(context, tRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTypeface(typeface, Typeface.BOLD)
            }
            val tvS = TextView(context).apply {
                text = DemoModeHelper.str(context, sRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 1), 0, 0)
            }
            kBox.addView(tvT)
            kBox.addView(tvS)
            kindRows.add(Triple(kKey, kBox, tvT to tvS))
            root.addView(
                kBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 5)
                }
            )
        }
        refreshKindStyles()

        val datesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 10))
        }
        val btnStart = Button(context).apply {
            isAllCaps = false
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
            UiStyleHelper.applyTabularNums(this)
        }
        val btnEnd = Button(context).apply {
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
            UiStyleHelper.applyTabularNums(this)
        }
        val btnClearEnd = TextView(context).apply {
            text = "×"
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 9f)
        }
        fun refreshDateBtns() {
            btnStart.text = DemoModeHelper.str(context, R.string.benefit_start_btn, startDate.format(fmtD))
            val e = endDate
            btnEnd.text = if (e != null) {
                DemoModeHelper.str(context, R.string.benefit_end_btn, e.format(fmtD))
            } else {
                DemoModeHelper.str(context, R.string.benefit_end_ongoing)
            }
            btnEnd.setTextColor(if (e != null) primaryColor else mutedColor)
            btnClearEnd.visibility = if (e != null) View.VISIBLE else View.GONE
        }
        refreshDateBtns()
        btnStart.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            UiStyleHelper.createDatePickerDialog(
                context,
                UiStyleHelper.pickerDialogTheme(context),
                { _, y, m, d ->
                    startDate = LocalDate.of(y, m + 1, d)
                    val curEnd = endDate
                    if (curEnd != null && curEnd.isBefore(startDate)) {
                        endDate = null
                    }
                    refreshDateBtns()
                },
                startDate.year,
                startDate.monthValue - 1,
                startDate.dayOfMonth
            ).show()
        }
        btnEnd.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val initE = endDate ?: startDate.plusYears(3).minusDays(1)
            UiStyleHelper.createDatePickerDialog(
                context,
                UiStyleHelper.pickerDialogTheme(context),
                { _, y, m, d ->
                    val picked = LocalDate.of(y, m + 1, d)
                    if (picked.isBefore(startDate)) {
                        Toast.makeText(context, DemoModeHelper.str(context, R.string.benefit_end_before_start), Toast.LENGTH_SHORT).show()
                    } else {
                        endDate = picked
                        refreshDateBtns()
                    }
                },
                initE.year,
                initE.monthValue - 1,
                initE.dayOfMonth
            ).show()
        }
        btnClearEnd.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            endDate = null
            refreshDateBtns()
        }
        datesRow.addView(btnStart, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        datesRow.addView(btnEnd, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f))
        datesRow.addView(btnClearEnd, LinearLayout.LayoutParams(UiStyleHelper.dp(context, 34), UiStyleHelper.dp(context, 38)).apply { marginStart = UiStyleHelper.dp(context, 5) })
        root.addView(datesRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val benDialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnSaveBen = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val name = editName.text?.toString().orEmpty().trim()
                val amt = ShiftDomainUtils.parsePositiveDecimal(editAmt.text?.toString())
                if (name.isEmpty() || amt == null || amt > ShiftAllowanceHelper.MAX_BENEFIT_MONTHLY_EUROS) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.benefit_invalid_input), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val id = existing?.id ?: "ben_${System.currentTimeMillis()}"
                benDialog.dismiss()
                onSave(
                    FringeBenefitEntry(
                        id = id,
                        name = name.take(48),
                        kind = selectedKind,
                        monthlyAmount = amt,
                        startDate = startDate,
                        endDate = endDate
                    )
                )
            }
        }
        root.addView(btnSaveBen, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, benDialog),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        benDialog.show()
    }

    private fun showCustomIntDialog(
        context: Context,
        titleRes: Int,
        hintRes: Int,
        invalidRes: Int,
        initialValue: Int,
        minVal: Int,
        maxVal: Int,
        onPicked: (Int) -> Unit
    ) {
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 8))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, titleRes)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 6))
            }
        )
        val editVal = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = DemoModeHelper.str(context, hintRes)
            setText(initialValue.coerceIn(minVal, maxVal).toString())
            setSelection(text.length)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(
            editVal,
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
                val v = editVal.text?.toString().orEmpty().trim().toIntOrNull()
                if (v == null || v !in minVal..maxVal) {
                    Toast.makeText(context, DemoModeHelper.str(context, invalidRes), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                onPicked(v)
            }
        }
        root.addView(btnSet, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 42)))
        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog, labelRes = R.string.ui_10cb154e),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40)).apply {
                topMargin = UiStyleHelper.dp(context, 4)
            }
        )
        dialog.show()
    }

    internal fun showCustomPaydayDayDialog(
        context: Context,
        currentDay: Int,
        onPicked: (Int) -> Unit
    ) = showCustomIntDialog(
        context = context,
        titleRes = R.string.payday_custom_title,
        hintRes = R.string.payday_custom_hint,
        invalidRes = R.string.payday_custom_invalid,
        initialValue = currentDay,
        minVal = 1,
        maxVal = 31,
        onPicked = onPicked
    )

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
                val picker = UiStyleHelper.createDatePickerDialog(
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
    ) = showCustomIntDialog(
        context = context,
        titleRes = R.string.allowance_work_pct_custom_title,
        hintRes = R.string.allowance_work_pct_custom_hint,
        invalidRes = R.string.allowance_work_pct_invalid,
        initialValue = currentPercent,
        minVal = ShiftAllowanceHelper.MIN_WORK_TIME_PERCENT,
        maxVal = ShiftAllowanceHelper.MAX_WORK_TIME_PERCENT,
        onPicked = onPicked
    )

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
