package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.graphics.Typeface
import android.os.PowerManager
import android.text.InputType
import android.text.TextUtils
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import androidx.core.widget.doAfterTextChanged

internal data class SettingsConnectionTabResult(
    val initialThemeMode: String,
    val getSelectedThemeMode: () -> String,
    val initialAppLanguage: String,
    val getSelectedAppLanguage: () -> String,
    val savedServerUrlPref: String,
    val savedOrgPref: String,
    val editOrg: EditText,
    val editUser: EditText,
    val editPass: EditText,
    val tvTestStatus: TextView,
    val powerManager: PowerManager,
    val batteryOptValueTv: TextView,
    val batteryOptSubTv: TextView,
    val btnManageBulletins: Button,
    val updateBulletinsButtonLabel: (List<BulletinItem>?) -> Unit,
    val syncAuthAccountState: (username: String, hasPassword: Boolean, isBlocked: Boolean) -> Unit,
    val pastFetchCard: View,
    val cancelPastFetchJob: () -> Unit,
    val cancelTestCredentialsJob: () -> Unit
)

/**
 * Asetusten Osio 1: Yleiset (teema, kieli), Numeron-yhteys, kirjautumistesti,
 * tietojen poisto, taustatila ja tiedotteiden hallintalinkki.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal object SettingsConnectionTabBuilder {

    fun build(
        context: Context,
        secConn: LinearLayout,
        ui: SettingsUiKit,
        prefs: SharedPreferences,
        en: Boolean,
        anyBackgroundEnabled: Boolean,
        isDialogDismissedProvider: () -> Boolean,
        existingPasswordProvider: () -> String,
        onWipeDismissAndSave: () -> Unit,
        onSalaryChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null
    ): SettingsConnectionTabResult {
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themeNegBg, themeNegBd, themeNegFg) = ui.negativeColors

        val themeCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_a877dc2f))
        val initialThemeMode = UiStyleHelper.getThemeMode(context)
        var selectedThemeMode = initialThemeMode
        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_a82be9d0)))
        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(ui.themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = context.dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),
            UiStyleHelper.THEME_LIGHT to DemoModeHelper.str(context, R.string.ui_be48c6d8),
            UiStyleHelper.THEME_DARK to DemoModeHelper.str(context, R.string.ui_7a977434),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        fun refreshThemeModeBtns(animate: Boolean = true) {
            val idx = themeModeChoices.indexOfFirst { it.first == selectedThemeMode }.coerceAtLeast(0)
            themeSegBar.selectIndex(idx, animate = animate)
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = context.dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedThemeMode != modeKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedThemeMode = modeKey
                        refreshThemeModeBtns(animate = true)
                    }
                }
            }
            themeSegBar.addSegmentButton(b, heightDp = 34)
        }
        refreshThemeModeBtns(animate = false)
        themeCard.addView(themeSegBar)

        val initialAppLanguage = DemoModeHelper.getAppLanguage(context)
        var selectedAppLanguage = initialAppLanguage
        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.settings_app_language_label)))
        val langSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(ui.themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = context.dp(2)
            }
        }
        val langModeChoices = listOf(
            DemoModeHelper.LANG_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),
            DemoModeHelper.LANG_FI to DemoModeHelper.str(context, R.string.settings_lang_fi),
            DemoModeHelper.LANG_EN to DemoModeHelper.str(context, R.string.settings_lang_en)
        )
        fun refreshLangModeBtns(animate: Boolean = true) {
            val idx = langModeChoices.indexOfFirst { it.first == selectedAppLanguage }.coerceAtLeast(0)
            langSegBar.selectIndex(idx, animate = animate)
        }
        for ((langKey, langLabel) in langModeChoices) {
            val b = Button(context).apply {
                text = langLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = context.dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedAppLanguage != langKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedAppLanguage = langKey
                        refreshLangModeBtns(animate = true)
                    }
                }
            }
            langSegBar.addSegmentButton(b, heightDp = 34)
        }
        refreshLangModeBtns(animate = false)
        themeCard.addView(langSegBar)

        val authCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_8c4a5c47))

        val savedServerUrlPref = (prefs.getString(PrefKeys.SERVER_URL, "") ?: "").trim()
        val savedOrgPref = (prefs.getString(PrefKeys.ORG_RAW_INPUT, "") ?: "").trim()
            .ifEmpty { savedServerUrlPref }
        val hasSavedRealOrg = !DemoModeHelper.isDemoEnabled(context) &&
            savedOrgPref.isNotEmpty() &&
            !UrlNormalizer.isDemoInput(savedOrgPref)
        val hasFailedAuthOnOpen = !prefs.getString(PrefKeys.FAILED_AUTH_FINGERPRINT, "").isNullOrEmpty()
        val startAuthCollapsed = hasSavedRealOrg && !hasFailedAuthOnOpen
        var isAuthExpanded = !startAuthCollapsed
        var authBlockedFlag = hasFailedAuthOnOpen

        val authStatusDot = View(context).apply {
            background = UiStyleHelper.ovalBg(
                if (authBlockedFlag) ui.negTextColor
                else UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
            )
        }
        val tvAuthSummaryMain = TextView(context).apply {
            text = savedOrgPref
            setTextColor(ui.primaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            UiStyleHelper.applyTabularNums(this)
        }
        val tvAuthSummarySub = TextView(context).apply {
            text = UrlNormalizer.normalizeOrgUrl(savedOrgPref).ifEmpty { savedOrgPref }
            setTextColor(if (authBlockedFlag) ui.negTextColor else ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.dp(1), 0, 0)
        }
        val authSummaryTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvAuthSummaryMain)
            addView(tvAuthSummarySub)
        }
        val tvAuthToggleLabel = TextView(context).apply {
            text = DemoModeHelper.str(
                context,
                if (isAuthExpanded) R.string.ui_44ffe2dc else R.string.ui_01d2493b
            )
            setTextColor(ui.secondaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        val ivAuthToggleChevron = ImageView(context).apply {
            setImageDrawable(
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, ui.themeTextSecondary, 16)
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            rotation = if (isAuthExpanded) 180f else 0f
        }
        val authToggleChip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, ui.themeBtnHex, 99f, strokeHex = null)
            setPadding(context.dp(10), context.dp(5), context.dp(8), context.dp(5))
            addView(tvAuthToggleLabel)
            addView(
                ivAuthToggleChevron,
                LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply { marginStart = context.dp(4) }
            )
        }
        val authSummaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(
                context = context,
                fillHex = ui.themeCardAltHex,
                radiusDp = 12f,
                strokeHex = ui.themeBorderHex
            )
            setPadding(context.dp(12), context.dp(10), context.dp(10), context.dp(10))
            visibility = if (hasSavedRealOrg) View.VISIBLE else View.GONE
            addView(
                authStatusDot,
                LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(10) }
            )
            addView(
                authSummaryTextCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8)
                }
            )
            addView(authToggleChip)
        }
        authCard.addView(authSummaryRow)

        val authFormContainer = ui.createCollapsibleContainer(initialVisible = isAuthExpanded).apply {
            if (hasSavedRealOrg) {
                setPadding(0, context.dp(4), 0, 0)
            }
        }
        authCard.addView(authFormContainer)

        fun setAuthExpanded(expand: Boolean, animate: Boolean) {
            isAuthExpanded = expand
            tvAuthToggleLabel.text = DemoModeHelper.str(
                context,
                if (expand) R.string.ui_44ffe2dc else R.string.ui_01d2493b
            )
            if (animate && UiStyleHelper.areAnimationsEnabled(context)) {
                ivAuthToggleChevron.animate().cancel()
                ivAuthToggleChevron.animate()
                    .rotation(if (expand) 180f else 0f)
                    .setDuration(190L)
                    .start()
            } else {
                ivAuthToggleChevron.animate().cancel()
                ivAuthToggleChevron.rotation = if (expand) 180f else 0f
            }
            if (animate) {
                ui.animateCollapsibleSection(authFormContainer, expand)
            } else {
                val lp = authFormContainer.layoutParams
                if (lp != null) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    authFormContainer.layoutParams = lp
                }
                authFormContainer.alpha = 1f
                authFormContainer.visibility = if (expand) View.VISIBLE else View.GONE
            }
        }
        authSummaryRow.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            setAuthExpanded(!isAuthExpanded, animate = true)
        }

        authFormContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_454a3710)))
        val editOrg = EditText(context).apply {
            hint = "demo"
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            ui.styleEditText(this)
        }
        authFormContainer.addView(
            ui.createOrgPickerButton(editOrg),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(8)
            }
        )
        authFormContainer.addView(editOrg)
        val tvOrgPreview = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(2))
            visibility = View.GONE
        }
        fun updateOrgPreview() = ui.updateOrgUrlPreview(editOrg.text.toString(), tvOrgPreview)
        updateOrgPreview()
        editOrg.doAfterTextChanged {
            updateOrgPreview()
        }
        authFormContainer.addView(tvOrgPreview)

        authFormContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))
        val editUser = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
        }
        authFormContainer.addView(editUser)

        authFormContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))
        var passwordVisible = false
        val editPass = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f8d223a3)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
            setPadding(context.dp(12), context.dp(10), context.dp(46), context.dp(10))
        }
        val btnTogglePass = ImageButton(context).apply {
            background = UiStyleHelper.rippleTransparentBg(context, 99f)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_visibility, ui.themeTextMuted, 20))
            contentDescription = DemoModeHelper.str(context, R.string.settings_pass_show)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val selStart = editPass.selectionStart.coerceAtLeast(0)
                val selEnd = editPass.selectionEnd.coerceAtLeast(0)
                passwordVisible = !passwordVisible
                editPass.transformationMethod = if (passwordVisible) null else PasswordTransformationMethod.getInstance()
                val iconRes = if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, ui.themeTextMuted, 20))
                contentDescription = DemoModeHelper.str(
                    context,
                    if (passwordVisible) R.string.settings_pass_hide else R.string.settings_pass_show
                )
                val len = editPass.text?.length ?: 0
                editPass.setSelection(selStart.coerceAtMost(len), selEnd.coerceAtMost(len))
            }
        }
        val passWrap = FrameLayout(context).apply {
            addView(
                editPass,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                btnTogglePass,
                FrameLayout.LayoutParams(context.dp(40), context.dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = context.dp(4)
                }
            )
        }
        authFormContainer.addView(passWrap)

        val tvTestStatus = TextView(context).apply {
            text = ""
            setTextColor(ui.mutedTextColor)
            textSize = 13f
            setPadding(0, context.dp(8), 0, context.dp(2))
        }

        var testCredentialsJob: Job? = null
        val btnTestCredentials = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_b9bc63ac)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())
                val user = editUser.text.toString().trim()
                val typedPass = editPass.text.toString()
                val pass = if (typedPass.isNotEmpty()) typedPass else existingPasswordProvider()

                if (normalizedUrl.isEmpty()) {
                    tvTestStatus.setTextColor(ui.negTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_ced5f25c)
                    return@setOnClickListener
                }
                if (user.isEmpty() || pass.isEmpty()) {
                    tvTestStatus.setTextColor(ui.negTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_4d22b341)
                    return@setOnClickListener
                }
                if (DemoModeHelper.isDemoCredentials(editOrg.text.toString(), user, pass)) {
                    tvTestStatus.setTextColor(ui.posTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_c5ed3800)
                    return@setOnClickListener
                }

                isEnabled = false
                tvTestStatus.setTextColor(ui.accentColor)
                tvTestStatus.text = DemoModeHelper.str(context, R.string.auth_testing_url, normalizedUrl)

                testCredentialsJob?.cancel()
                testCredentialsJob = SettingsSystemHelper.testCredentialsAsync(context, normalizedUrl, user, pass) { success, message ->
                    if (isDialogDismissedProvider()) return@testCredentialsAsync
                    isEnabled = true
                    tvTestStatus.setTextColor(if (success) ui.posTextColor else ui.negTextColor)
                    tvTestStatus.text = message
                }
            }
        }
        val salaryCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.settings_salary_section_title))
        val salaryStatusDot = View(context).apply {
            background = UiStyleHelper.ovalBg(
                UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
            )
        }
        val tvSalarySummaryMain = TextView(context).apply {
            setTextColor(ui.primaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            UiStyleHelper.applyTabularNums(this)
        }
        val tvSalarySummarySub = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 2
            setLineSpacing(0f, 1.18f)
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.dp(2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        val salarySummaryTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvSalarySummaryMain)
            addView(tvSalarySummarySub)
        }
        val salaryEditChip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, ui.themeBtnHex, 99f, strokeHex = null)
            setPadding(context.dp(10), context.dp(5), context.dp(8), context.dp(5))
            addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_01d2493b)
                    setTextColor(ui.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                }
            )
            addView(
                ImageView(context).apply {
                    setImageDrawable(
                        UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, ui.themeTextSecondary, 16)
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply { marginStart = context.dp(4) }
            )
        }
        val salarySummaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleHairlineBg(
                context = context,
                fillHex = ui.themeCardAltHex,
                radiusDp = 12f,
                strokeHex = ui.themeBorderHex
            )
            setPadding(context.dp(12), context.dp(10), context.dp(10), context.dp(10))
            addView(
                salaryStatusDot,
                LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(10) }
            )
            addView(
                salarySummaryTextCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8)
                }
            )
            addView(salaryEditChip)
        }

        val tvSalaryOffStatus = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        val tvSalaryHint = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_salary_section_sub)
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, context.dp(3), 0, 0)
        }
        val btnOpenSalary = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_salary_open_btn)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
        }
        val salaryOffBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvSalaryOffStatus)
            addView(tvSalaryHint)
            addView(btnOpenSalary)
        }

        fun refreshSalaryCardStatus() {
            val summary = ShiftAllowanceHelper.formatSettingsSummaryLines(context)
            if (summary.isActive) {
                tvSalarySummaryMain.text = summary.primaryLine
                if (!summary.detailLine.isNullOrBlank()) {
                    tvSalarySummarySub.text = summary.detailLine
                    tvSalarySummarySub.visibility = View.VISIBLE
                } else {
                    tvSalarySummarySub.visibility = View.GONE
                }
                salarySummaryRow.visibility = View.VISIBLE
                salaryOffBox.visibility = View.GONE
            } else {
                tvSalaryOffStatus.text = listOfNotNull(summary.primaryLine, summary.detailLine).joinToString(" • ")
                salarySummaryRow.visibility = View.GONE
                salaryOffBox.visibility = View.VISIBLE
            }
        }
        val openSalarySheet: (View) -> Unit = { v ->
            UiStyleHelper.performTickHaptic(v)
            SalarySettingsSheet.show(context) {
                refreshSalaryCardStatus()
                onSalaryChanged()
            }
        }
        salarySummaryRow.setOnClickListener(openSalarySheet)
        btnOpenSalary.setOnClickListener(openSalarySheet)
        refreshSalaryCardStatus()
        salaryCard.addView(salarySummaryRow)
        salaryCard.addView(salaryOffBox)

        val pastFetchCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.past_fetch_card_title))
        pastFetchCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.past_fetch_card_desc)
                textSize = 12f
                setTextColor(ui.mutedTextColor)
                setPadding(0, 0, 0, context.dp(8))
            }
        )
        val todayForPast = java.time.LocalDate.now()
        var selectedPastFromDate = ShiftSyncCoordinator.defaultPastHistoryFromDate(todayForPast)
        val pastDateFmt = ShiftDomainUtils.FMT_DATE_SINGLE

        var earliestFetchedDate: java.time.LocalDate? = null
        var userPickedCustomPastDate = false
        var lastPastFetchState = ShiftSyncCoordinator.PastFetchUiState()

        val pastFetchStatusTv = TextView(context).apply {
            text = ""
            textSize = 12.5f
            setTextColor(ui.mutedTextColor)
            setPadding(0, 0, 0, context.dp(8))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }

        val pastFetchBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPickPastFrom = Button(context).apply {
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                UiStyleHelper.createDatePickerDialog(
                    context,
                    UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        selectedPastFromDate = java.time.LocalDate.of(y, m + 1, d)
                        userPickedCustomPastDate = true
                        text = DemoModeHelper.str(context, R.string.past_fetch_from_btn, selectedPastFromDate.format(pastDateFmt))
                        if (lastPastFetchState.status == ShiftSyncCoordinator.PastFetchStatus.IDLE) {
                            earliestFetchedDate?.let { ed ->
                                pastFetchStatusTv.visibility = View.VISIBLE
                                pastFetchStatusTv.setTextColor(ui.mutedTextColor)
                                pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_fetched_until, ed.format(pastDateFmt))
                            }
                        }
                    },
                    selectedPastFromDate.year,
                    selectedPastFromDate.monthValue - 1,
                    selectedPastFromDate.dayOfMonth
                ).apply {
                    datePicker.minDate = ShiftSyncCoordinator.MIN_PAST_FETCH_DATE
                        .atStartOfDay(java.time.ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            }
        }
        btnPickPastFrom.text = DemoModeHelper.str(context, R.string.past_fetch_from_btn, selectedPastFromDate.format(pastDateFmt))

        val btnRunPastFetch = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }

        fun styleRunPastFetchColors(bgHex: String, strokeHex: String, textHex: String) {
            btnRunPastFetch.background = UiStyleHelper.rippleHairlineBg(context, bgHex, 12f, strokeHex = strokeHex)
            btnRunPastFetch.setTextColor(UiStyleHelper.parseColorCached(textHex))
        }

        fun formatFetchedUntilLine(): String? =
            earliestFetchedDate?.let { d ->
                DemoModeHelper.str(context, R.string.past_fetch_fetched_until, d.format(pastDateFmt))
            }

        fun updatePastFromButtonLabel() {
            val fetched = earliestFetchedDate
            btnPickPastFrom.text = if (!userPickedCustomPastDate && fetched != null) {
                DemoModeHelper.str(context, R.string.past_fetch_fetched_until, fetched.format(pastDateFmt))
            } else {
                DemoModeHelper.str(context, R.string.past_fetch_from_btn, selectedPastFromDate.format(pastDateFmt))
            }
        }

        fun applyPastFetchUiState(state: ShiftSyncCoordinator.PastFetchUiState) {
            if (isDialogDismissedProvider()) return
            lastPastFetchState = state
            updatePastFromButtonLabel()
            val fetchedLine = formatFetchedUntilLine()
            when (state.status) {
                ShiftSyncCoordinator.PastFetchStatus.IDLE -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    styleRunPastFetchColors(themeInfoBg, themeInfoBd, themeInfoFg)
                    if (fetchedLine != null && userPickedCustomPastDate) {
                        pastFetchStatusTv.visibility = View.VISIBLE
                        pastFetchStatusTv.setTextColor(ui.mutedTextColor)
                        pastFetchStatusTv.text = fetchedLine
                    } else {
                        pastFetchStatusTv.visibility = View.GONE
                    }
                }
                ShiftSyncCoordinator.PastFetchStatus.RUNNING -> {
                    btnPickPastFrom.isEnabled = false
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_cancel_btn)
                    styleRunPastFetchColors(themeNegBg, themeNegBd, themeNegFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.accentColor)
                    pastFetchStatusTv.text = if (state.phaseComments) {
                        if (state.total > 0) {
                            DemoModeHelper.str(context, R.string.past_fetch_progress_comments_count, state.done, state.total)
                        } else {
                            DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                        }
                    } else if (state.isFullHistoryScan) {
                        DemoModeHelper.str(context, R.string.past_fetch_progress_months_open, state.done)
                    } else {
                        DemoModeHelper.str(context, R.string.past_fetch_progress_months, state.done, state.total)
                    }
                }
                ShiftSyncCoordinator.PastFetchStatus.DONE -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    styleRunPastFetchColors(themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.posTextColor)
                    val doneText = when {
                        state.stoppedEarlyEmpty && state.commentDatesCount > 0 -> DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done_no_older_comments,
                            state.done,
                            state.commentDatesCount
                        )
                        state.stoppedEarlyEmpty -> DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done_no_older,
                            state.done
                        )
                        state.commentDatesCount > 0 -> DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done_with_comments,
                            state.done,
                            state.total,
                            state.commentDatesCount
                        )
                        else -> DemoModeHelper.str(
                            context,
                            R.string.past_fetch_done,
                            state.done,
                            state.total
                        )
                    }
                    pastFetchStatusTv.text = if (fetchedLine != null) "$doneText\n$fetchedLine" else doneText
                }
                ShiftSyncCoordinator.PastFetchStatus.CANCELLED -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    styleRunPastFetchColors(themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.mutedTextColor)
                    val cancelText = DemoModeHelper.str(context, R.string.past_fetch_cancelled)
                    pastFetchStatusTv.text = if (fetchedLine != null) "$cancelText\n$fetchedLine" else cancelText
                }
                ShiftSyncCoordinator.PastFetchStatus.FAILED -> {
                    btnPickPastFrom.isEnabled = true
                    btnRunPastFetch.text = DemoModeHelper.str(context, R.string.past_fetch_run_btn)
                    styleRunPastFetchColors(themeInfoBg, themeInfoBd, themeInfoFg)
                    pastFetchStatusTv.visibility = View.VISIBLE
                    pastFetchStatusTv.setTextColor(ui.negTextColor)
                    pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_failed)
                }
            }
        }

        fun refreshEarliestFetchedAsync() {
            val appCtxPast = context.applicationContext
            AppCoroutines.launchIo {
                val earliest = ShiftSyncCoordinator.getEarliestFetchedDate(appCtxPast)
                withContext(Dispatchers.Main) {
                    if (isDialogDismissedProvider()) return@withContext
                    earliestFetchedDate = earliest
                    if (!userPickedCustomPastDate && earliest != null) {
                        selectedPastFromDate = earliest
                    }
                    applyPastFetchUiState(lastPastFetchState)
                }
            }
        }

        val pastFetchUiListener: (ShiftSyncCoordinator.PastFetchUiState) -> Unit = { st ->
            pastFetchStatusTv.post {
                applyPastFetchUiState(st)
                if (st.status == ShiftSyncCoordinator.PastFetchStatus.DONE) {
                    userPickedCustomPastDate = false
                    refreshEarliestFetchedAsync()
                } else if (st.status == ShiftSyncCoordinator.PastFetchStatus.CANCELLED) {
                    refreshEarliestFetchedAsync()
                }
            }
        }
        ShiftSyncCoordinator.addPastFetchListener(pastFetchUiListener)
        refreshEarliestFetchedAsync()

        btnRunPastFetch.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            if (ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                ShiftSyncCoordinator.cancelPastHistoryFetch()
                return@setOnClickListener
            }

            val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())
            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val savedUrlNow = UrlNormalizer.getSavedBaseUrl(context)
            val isDemoNow = DemoModeHelper.isDemoEnabled(context)
            val unsavedCredsChange = isDemoNow ||
                normalizedUrl.isEmpty() ||
                normalizedUrl != savedUrlNow ||
                typedPass.isNotEmpty() ||
                typedUser.isEmpty()

            if (unsavedCredsChange) {
                pastFetchStatusTv.visibility = View.VISIBLE
                pastFetchStatusTv.setTextColor(ui.negTextColor)
                pastFetchStatusTv.text = DemoModeHelper.str(context, R.string.past_fetch_save_first)
                return@setOnClickListener
            }

            ShiftSyncCoordinator.startPastHistoryFetch(
                context = context.applicationContext,
                baseUrl = savedUrlNow,
                fromDate = selectedPastFromDate
            )
        }

        pastFetchBtnRow.addView(
            btnPickPastFrom,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
        )
        pastFetchBtnRow.addView(
            btnRunPastFetch,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        pastFetchCard.addView(pastFetchStatusTv)
        pastFetchCard.addView(pastFetchBtnRow)

        fun updatePastFetchVisibility() {
            val u = editUser.text.toString().trim()
            val p = editPass.text.toString()
            val o = editOrg.text.toString().trim()
            val hasCreds = u.isNotEmpty() || p.isNotEmpty() || existingPasswordProvider().isNotEmpty()
            val isDemoCreds = o.isEmpty() || UrlNormalizer.isDemoInput(o) || DemoModeHelper.isDemoCredentials(o, u, p)
            val nextPastVis = if (hasCreds && !isDemoCreds) View.VISIBLE else View.GONE
            if (pastFetchCard.visibility != nextPastVis) {
                UiStyleHelper.beginSmoothLayoutTransition(secConn, 155L)
                pastFetchCard.visibility = nextPastVis
            }
        }
        updatePastFetchVisibility()
        editOrg.doAfterTextChanged { updatePastFetchVisibility() }
        editUser.doAfterTextChanged { updatePastFetchVisibility() }
        editPass.doAfterTextChanged { updatePastFetchVisibility() }

        authFormContainer.addView(btnTestCredentials)
        authFormContainer.addView(tvTestStatus)
        authFormContainer.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_36fc19d3)
            textSize = 11f
            setTextColor(ui.mutedTextColor)
            setPadding(0, context.dp(8), 0, context.dp(4))
        })
        authFormContainer.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_81489e67)
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ui.accentColor)
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, context.dp(4), 0, context.dp(2))
            setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }
        })

        fun updateAuthSummaryTexts(usernameOverride: String? = null, isBlocked: Boolean = authBlockedFlag) {
            val rawOrg = editOrg.text.toString().trim().ifEmpty { savedOrgPref }
            val userText = (usernameOverride ?: editUser.text.toString()).trim()
            val normUrl = UrlNormalizer.normalizeOrgUrl(rawOrg)
            tvAuthSummaryMain.text = when {
                rawOrg.isNotEmpty() && userText.isNotEmpty() -> "$rawOrg • $userText"
                rawOrg.isNotEmpty() -> rawOrg
                userText.isNotEmpty() -> userText
                else -> DemoModeHelper.str(context, R.string.settings_org_preview_demo)
            }
            if (isBlocked) {
                tvAuthSummarySub.text = DemoModeHelper.str(context, R.string.ui_c93a358a)
                tvAuthSummarySub.setTextColor(ui.negTextColor)
                authStatusDot.background = UiStyleHelper.ovalBg(ui.negTextColor)
            } else {
                tvAuthSummarySub.text = normUrl.ifEmpty { rawOrg }
                tvAuthSummarySub.setTextColor(ui.mutedTextColor)
                authStatusDot.background = UiStyleHelper.ovalBg(
                    UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
                )
            }
        }
        editOrg.doAfterTextChanged { updateAuthSummaryTexts() }
        editUser.doAfterTextChanged { updateAuthSummaryTexts() }

        val syncAuthAccountState: (String, Boolean, Boolean) -> Unit = { username, hasPassword, isBlocked ->
            authBlockedFlag = isBlocked
            updateAuthSummaryTexts(usernameOverride = username, isBlocked = isBlocked)
            if (isBlocked || username.isBlank() || !hasPassword) {
                setAuthExpanded(true, animate = false)
            }
        }

        val btnDeleteAllData = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_3613bee8)
            ui.styleButton(this, themeNegBg, themeNegBd, themeNegFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ui.showConfirmSheet(
                    header = DemoModeHelper.str(context, R.string.ui_a3b7d606),
                    message = DemoModeHelper.str(context, R.string.ui_faed1df2),
                    positiveLabel = DemoModeHelper.str(context, R.string.ui_aa38971c),
                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),
                    positiveDanger = true,
                    onPositive = {
                        val appCtx = context.applicationContext
                        val wipeLangEn = DemoModeHelper.isEnglish(context)
                        AppCoroutines.launchIo {
                            val savedUserTag = try {
                                CalendarSyncHelper.getUserTag(appCtx)
                            } catch (_: Exception) {
                                ""
                            }
                            val (targetCalId, futureCount) = try {
                                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                val cnt = if (calId != null) {
                                    CalendarSyncHelper.countFutureSyncedEvents(
                                        appCtx,
                                        calId,
                                        userTagOverride = savedUserTag
                                    )
                                } else {
                                    0
                                }
                                calId to cnt
                            } catch (_: Exception) {
                                null to 0
                            }
                            SettingsSystemHelper.wipeLocalAppData(appCtx)
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    onWipeDismissAndSave()
                                    val msg = DemoModeHelper.strByLang(
                                        appCtx,
                                        wipeLangEn,
                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local
                                    )
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    ui.showConfirmSheet(
                                        header = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_e707b642),
                                        message = DemoModeHelper.strByLang(context, wipeLangEn, R.string.settings_wipe_cal_confirm_msg, futureCount),
                                        positiveLabel = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_66f0683e),
                                        negativeLabel = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_26417e4f),
                                        positiveDanger = true,
                                        onPositive = {
                                            AppCoroutines.launchIo {
                                                try {
                                                    CalendarSyncHelper.deleteFutureSyncedEvents(
                                                        appCtx,
                                                        targetCalId,
                                                        userTagOverride = savedUserTag
                                                    )
                                                } catch (_: Exception) {
                                                }
                                                withContext(Dispatchers.Main) {
                                                    finishWipe(deletedCalEvents = true)
                                                }
                                            }
                                        },
                                        onNegative = { finishWipe(deletedCalEvents = false) }
                                    )
                                } else {
                                    finishWipe(deletedCalEvents = false)
                                }
                            }
                        }
                    },
                    onNegative = {}
                )
            }
        }


        val statusCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_bbffaf25))
        val lastSyncMs = prefs.getLong(PrefKeys.LAST_CALENDAR_SYNC_MS, 0L)

        ui.addStatusRow(
            statusCard,
            DemoModeHelper.str(context, R.string.ui_be44ee05),
            SettingsSystemHelper.formatTimestamp(lastSyncMs, DemoModeHelper.str(context, R.string.ui_361a56d7), en)
        )
        val (nextSyncValueTv, _) = ui.addStatusRow(
            statusCard,
            DemoModeHelper.str(context, R.string.ui_2a325f71),
            if (!anyBackgroundEnabled) {
                DemoModeHelper.str(context, R.string.ui_c59b3898)
            } else {
                SettingsSystemHelper.formatTimestamp(
                    prefs.getLong(PrefKeys.NEXT_CALENDAR_SYNC_MS, 0L),
                    DemoModeHelper.str(context, R.string.ui_892328a9),
                    en
                )
            }
        )
        if (anyBackgroundEnabled) {
            try {
                val future = WorkManager.getInstance(context).getWorkInfosForUniqueWork("NumeronVuorovahtiSync")
                future.addListener({
                    if (isDialogDismissedProvider()) return@addListener
                    try {
                        val infos = future.get()
                        val nextRun = infos.firstOrNull { !it.state.isFinished }?.nextScheduleTimeMillis ?: 0L
                        if (nextRun > System.currentTimeMillis() && nextRun < Long.MAX_VALUE) {
                            nextSyncValueTv.text = SettingsSystemHelper.formatTimestamp(
                                nextRun,
                                DemoModeHelper.str(context, R.string.ui_892328a9),
                                en
                            )
                        }
                    } catch (_: Exception) {
                    }
                }, ContextCompat.getMainExecutor(context))
            } catch (_: Exception) {
            }
        }
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val (batteryOptValueTv, batteryOptSubTv) = ui.addStatusRow(
            statusCard,
            DemoModeHelper.str(context, R.string.ui_785b54a2),
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener {
            SettingsSystemHelper.openBatteryOptimizationSettings(context)
        }

        val bulletinsSettingsCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.bulletins_section_title))
        bulletinsSettingsCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_desc)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, context.dp(10))
            }
        )
        val btnManageBulletins = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.bulletins_open_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        bulletinsSettingsCard.addView(btnManageBulletins)

        val updateBulletinsButtonLabel: (List<BulletinItem>?) -> Unit = { items ->
            val list = items.orEmpty()
            val hidden = NativeBulletinsSheet.countHiddenBulletins(context, list)
            btnManageBulletins.text = when {
                hidden > 0 -> DemoModeHelper.str(context, R.string.bulletins_btn_with_hidden, list.size, hidden)
                list.isNotEmpty() -> DemoModeHelper.str(context, R.string.bulletins_btn_with_count, list.size)
                else -> DemoModeHelper.str(context, R.string.bulletins_open_btn)
            }
        }

        val backupCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.backup_section_title))
        backupCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_section_desc)
            textSize = 12.5f
            setTextColor(ui.secondaryTextColor)
            setPadding(0, 0, 0, ui.dp(8))
        })
        val btnExportBackup = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_btn_export)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                SettingsBackupManager.exportAndShareBackup(context)
            }
        }
        backupCard.addView(btnExportBackup)
        if (onImportBackup != null) {
            val btnImportBackup = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.backup_btn_import)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    onImportBackup.invoke()
                }
            }
            backupCard.addView(btnImportBackup)
        }

        val widgetCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.settings_widgets_card_title))
        widgetCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_widgets_card_sub)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, context.dp(8))
            }
        )
        widgetCard.addView(
            Button(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_widget_pin_shift_btn)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    SettingsSystemHelper.requestPinWidget(context, ShiftWidgetProvider::class.java)
                }
            }
        )
        widgetCard.addView(
            Button(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_widget_pin_week_btn)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    SettingsSystemHelper.requestPinWidget(context, ShiftWeekStripWidgetProvider::class.java)
                }
            }
        )

        secConn.removeAllViews()
        secConn.addView(authCard)
        secConn.addView(salaryCard)
        secConn.addView(themeCard)
        secConn.addView(widgetCard)
        secConn.addView(pastFetchCard)
        secConn.addView(bulletinsSettingsCard)
        secConn.addView(statusCard)
        secConn.addView(backupCard)
        secConn.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(4)
                bottomMargin = context.dp(12)
            }
        )

        return SettingsConnectionTabResult(
            initialThemeMode = initialThemeMode,
            getSelectedThemeMode = { selectedThemeMode },
            initialAppLanguage = initialAppLanguage,
            getSelectedAppLanguage = { selectedAppLanguage },
            savedServerUrlPref = savedServerUrlPref,
            savedOrgPref = savedOrgPref,
            editOrg = editOrg,
            editUser = editUser,
            editPass = editPass,
            tvTestStatus = tvTestStatus,
            powerManager = powerManager,
            batteryOptValueTv = batteryOptValueTv,
            batteryOptSubTv = batteryOptSubTv,
            btnManageBulletins = btnManageBulletins,
            updateBulletinsButtonLabel = updateBulletinsButtonLabel,
            syncAuthAccountState = syncAuthAccountState,
            pastFetchCard = pastFetchCard,
            cancelPastFetchJob = { ShiftSyncCoordinator.removePastFetchListener(pastFetchUiListener) },
            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }
        )
    }
}
