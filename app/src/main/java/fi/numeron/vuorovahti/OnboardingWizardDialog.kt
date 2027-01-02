package fi.numeron.vuorovahti

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * Vaiheittainen käyttöönottoapuri Numeron Vuorovahdille:
 * - Vaihe 0: Tervetuloa (teema, kieli, aloita käyttöönotto / kokeile demotilassa / palauta varmuuskopio)
 * - Vaihe 1: Numeron-yhteys & kirjautumistesti
 * - Vaihe 2: Vuorohistorian haku taustalla (valinnainen, käynnistyy taustalle heti)
 * - Vaihe 3: Kalenterisynkronointi, jaksot, arkipyhät & kotiyksikkö
 * - Vaihe 4: Ilmoitukset, muistutukset & turvavahti
 * - Vaihe 5: Palkka- ja lisäarvio (täysin valinnainen, helppo ohittaa)
 * - Vaihe 6: Yhteenveto & ohjeistus mistä asetukset löytyvät jatkossa
 */
internal object OnboardingWizardDialog {

    private const val STEP_WELCOME = 0
    private const val STEP_AUTH = 1
    private const val STEP_HISTORY = 2
    private const val STEP_CALENDAR = 3
    private const val STEP_NOTIFS = 4
    private const val STEP_SALARY = 5
    private const val STEP_FINISH = 6
    private const val TOTAL_SETUP_STEPS = 6

    private const val HIST_CHOICE_YEAR_START = 0
    private const val HIST_CHOICE_12_MONTHS = 1
    private const val HIST_CHOICE_CUSTOM = 2
    private const val HIST_CHOICE_SKIP = 3
    private const val HIST_CHOICE_ALL = 4

    private const val REQ_CODE_WIZARD_PERMS = 108

    fun shouldShowOnLaunch(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        if (prefs.getBoolean(PrefKeys.ONBOARDING_COMPLETED, false)) return false
        val hasRealOrg = UrlNormalizer.getSavedBaseUrl(context).isNotEmpty()
        val alreadyDismissedDemoWelcome = !DemoModeHelper.shouldShowDemoWelcome(context)
        if (hasRealOrg || alreadyDismissedDemoWelcome) {
            prefs.edit().putBoolean(PrefKeys.ONBOARDING_COMPLETED, true).apply()
            return false
        }
        return true
    }

    fun markCompleted(context: Context) {
        context.numeronPrefs()
            .edit()
            .putBoolean(PrefKeys.ONBOARDING_COMPLETED, true)
            .apply()
        DemoModeHelper.markDemoWelcomeDismissed(context)
    }

    fun show(
        context: Context,
        startStep: Int = STEP_WELCOME,
        restoredFromBackup: Boolean = false,
        onImportBackup: (() -> Unit)? = null,
        onFinished: (startedRealUse: Boolean) -> Unit,
        skipEnterAnimation: Boolean = false,
        onWindowReady: (() -> Unit)? = null
    ) {
        val prefs = context.numeronPrefs()
        val ui = SettingsUiKit(context)
        val en = DemoModeHelper.isEnglish(context)
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themePosBg, themePosBd, themePosFg) = UiStyleHelper.positiveColors(context)
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors
        val infoFgColor = UiStyleHelper.parseColorCached(themeInfoFg)
        val posFgColor = UiStyleHelper.parseColorCached(themePosFg)

        val dialogScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var isDialogDismissed = false
        var completedWizard = false
        var currentStep = startStep.coerceIn(STEP_WELCOME, STEP_FINISH)
        var testCredsJob: Job? = null
        var quickUnitPrefetchJob: Job? = null
        var requestsPrefetchJob: Job? = null
        var lastLoadedHomeUnits: List<String> = emptyList()
        var triggerHomeUnitPrefetch: () -> Unit = {}
        var triggerRequestsPrefetch: () -> Unit = {}
        var credentialsSavedReal = !DemoModeHelper.isDemoEnabled(context) &&
            UrlNormalizer.getSavedBaseUrl(context).isNotEmpty()
        var existingSavedUser = ""
        var existingSavedPass = ""
        var lastSavedAuthTriple: Triple<String, String, String>? = null
        var lastVerifiedAuthTriple: Triple<String, String, String>? = null
        var demoExitCleanupInFlight = false
        var pendingAfterDemoExit: (() -> Unit)? = null
        var pastFetchStartedInWizard = ShiftSyncCoordinator.isPastHistoryFetchRunning()

        // =====================================================================
        // PÄÄRUNKO: Yläpalkki (vaiheilmaisin) + Vieritettävä sisältö + Alapalkki
        // =====================================================================
        val rootContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bgColor)
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bgColor)
        }
        val headerTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvStepCounter = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.06f
            UiStyleHelper.applyTabularNums(this)
        }
        val btnHeaderSkip = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_skip_step)
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 8f)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(6), ui.dp(4))
        }
        headerTopRow.addView(tvStepCounter, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerTopRow.addView(btnHeaderSkip)
        headerBar.addView(headerTopRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Etenemisviiva vaiheille 1..6
        val progressTrack = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ui.borderColor)
                cornerRadius = ui.dp(99).toFloat()
            }
        }
        val progressFill = View(context).apply {
            background = GradientDrawable().apply {
                setColor(ui.accentColor)
                cornerRadius = ui.dp(99).toFloat()
            }
        }
        progressTrack.addView(progressFill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
        headerBar.addView(
            progressTrack,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(4)).apply {
                topMargin = ui.dp(10)
            }
        )
        rootContainer.addView(headerBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val scrollView = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val stepHost = FrameLayout(context).apply {
            setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(24))
        }
        scrollView.addView(stepHost, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rootContainer.addView(scrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val footerDivider = View(context).apply { setBackgroundColor(ui.borderColor) }
        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ui.bgColor)
        }
        val btnBack = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_btn_back)
            isAllCaps = false
            setTextColor(ui.secondaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 12f, strokeHex = ui.themeBorderHex)
            setPadding(ui.dp(18), ui.dp(11), ui.dp(18), ui.dp(11))
        }
        val btnNext = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_btn_next)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setPadding(ui.dp(20), ui.dp(11), ui.dp(20), ui.dp(11))
            UiStyleHelper.attachPressScale(this)
        }
        footerBar.addView(
            btnBack,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(10)
            }
        )
        footerBar.addView(btnNext, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rootContainer.addView(footerDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        rootContainer.addView(footerBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        fun makeStepContainer(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        fun addStepHero(parent: LinearLayout, titleRes: Int, subtitleRes: Int) {
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, titleRes)
                    setTextColor(ui.primaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(6))
                }
            )
            parent.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, subtitleRes)
                    setTextColor(ui.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setLineSpacing(0f, 1.25f)
                    setPadding(ui.dp(2), 0, ui.dp(2), ui.dp(14))
                }
            )
        }

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun hideSoftKeyboard() {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
            val token = dialog.currentFocus?.windowToken ?: rootContainer.windowToken
            if (token != null) {
                imm.hideSoftInputFromWindow(token, 0)
            }
            dialog.currentFocus?.clearFocus()
            rootContainer.requestFocus()
        }

        // =====================================================================
        // VAIHE 0: TERVETULOA (Teema, Kieli, Aloita / Demo / Varmuuskopio)
        // =====================================================================
        val step0 = makeStepContainer()
        val heroCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = ui.themeCardHex,
                radiusDp = 18f,
                accentHex = ui.themeAccent,
                strong = true
            )
            setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(22))
        }
        val iconFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(UiStyleHelper.parseColorCached(themeInfoBg))
                setStroke(ui.dp(1), UiStyleHelper.parseColorCached(themeInfoBd))
                cornerRadius = ui.dp(18).toFloat()
            }
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
        }
        iconFrame.addView(
            ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            FrameLayout.LayoutParams(ui.dp(56), ui.dp(56))
        )
        heroCard.addView(
            iconFrame,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(14)
            }
        )
        heroCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_welcome_title)
                setTextColor(ui.primaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
            }
        )
        heroCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_welcome_sub)
                setTextColor(ui.secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.3f)
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(8), 0, 0)
            }
        )
        heroCard.addView(
            View(context).apply { setBackgroundColor(ui.borderColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = ui.dp(12)
                bottomMargin = ui.dp(10)
            }
        )
        heroCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_5a9bf8c6)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setLineSpacing(0f, 1.25f)
                gravity = Gravity.CENTER
            }
        )
        step0.addView(
            heroCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
                bottomMargin = ui.dp(12)
            }
        )

        val lookCard = ui.createSectionCard(step0, DemoModeHelper.str(context, R.string.onb_welcome_look_title))
        var selectedThemeMode = UiStyleHelper.getThemeMode(context)
        lookCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_a82be9d0)))
        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(ui.themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(2)
            }
        }
        val themeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),
            UiStyleHelper.THEME_LIGHT to DemoModeHelper.str(context, R.string.ui_be48c6d8),
            UiStyleHelper.THEME_DARK to DemoModeHelper.str(context, R.string.ui_7a977434),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        fun reopenWithFreshThemeOrLang() {
            if (isDialogDismissed) return
            isDialogDismissed = true
            hideSoftKeyboard()
            dialog.window?.setWindowAnimations(0)
            show(
                context = context,
                startStep = STEP_WELCOME,
                onImportBackup = onImportBackup,
                onFinished = onFinished,
                skipEnterAnimation = true,
                onWindowReady = {
                    try {
                        dialog.window?.setWindowAnimations(0)
                        dialog.dismiss()
                    } catch (_: Exception) {
                    }
                }
            )
        }
        themeChoices.forEachIndexed { idx, (modeKey, label) ->
            val b = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = ui.dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedThemeMode != modeKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedThemeMode = modeKey
                        UiStyleHelper.setThemeMode(context.applicationContext, modeKey)
                        reopenWithFreshThemeOrLang()
                    }
                }
            }
            themeSegBar.addSegmentButton(b, heightDp = 34)
            if (modeKey == selectedThemeMode) {
                themeSegBar.selectIndex(idx, animate = false)
            }
        }
        lookCard.addView(themeSegBar)

        var selectedLang = DemoModeHelper.getAppLanguage(context)
        lookCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.settings_app_language_label)))
        val langSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(ui.themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val langChoices = listOf(
            DemoModeHelper.LANG_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),
            DemoModeHelper.LANG_FI to DemoModeHelper.str(context, R.string.settings_lang_fi),
            DemoModeHelper.LANG_EN to DemoModeHelper.str(context, R.string.settings_lang_en)
        )
        langChoices.forEachIndexed { idx, (langKey, label) ->
            val b = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = ui.dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedLang != langKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedLang = langKey
                        DemoModeHelper.setAppLanguage(context.applicationContext, langKey)
                        reopenWithFreshThemeOrLang()
                    }
                }
            }
            langSegBar.addSegmentButton(b, heightDp = 34)
            if (langKey == selectedLang) {
                langSegBar.selectIndex(idx, animate = false)
            }
        }
        lookCard.addView(langSegBar)

        lateinit var goToStep: (Int, Int) -> Unit

        val btnStartSetup = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_btn_start_setup)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 14f)
            setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13))
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                goToStep(STEP_AUTH, +1)
            }
        }
        step0.addView(
            btnStartSetup,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
                bottomMargin = ui.dp(10)
            }
        )

        val btnTryDemo = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_btn_try_demo)
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 14f, strokeHex = themeInfoBd)
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                markCompleted(context)
                DemoModeHelper.ensureDemoSessionInitialized(context)
                isDialogDismissed = true
                dialog.dismiss()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.onb_demo_started_toast),
                    Toast.LENGTH_LONG
                ).show()
                onFinished(false)
            }
        }
        step0.addView(
            btnTryDemo,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(6)
            }
        )

        if (onImportBackup != null) {
            val btnRestoreBackup = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_btn_restore_backup)
                isAllCaps = false
                setTextColor(ui.accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleTransparentBg(context, 12f)
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    isDialogDismissed = true
                    dialog.dismiss()
                    onImportBackup.invoke()
                }
            }
            step0.addView(
                btnRestoreBackup,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
        }

        // =====================================================================
        // VAIHE 1: NUMERON-YHTEYS JA TUNNUKSET
        // =====================================================================
        val step1 = makeStepContainer()
        addStepHero(step1, R.string.onb_step1_title, R.string.onb_step1_sub)

        if (restoredFromBackup) {
            step1.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.onb_auth_backup_restored_info)
                    setTextColor(infoFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setLineSpacing(ui.dp(2).toFloat(), 1.0f)
                    background = UiStyleHelper.hairlineBg(context, themeInfoBg, 12f, themeInfoBd)
                    setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = ui.dp(12)
                }
            )
        }

        val authCard = ui.createSectionCard(step1, DemoModeHelper.str(context, R.string.ui_8c4a5c47))
        val savedOrgPref = prefs.getString(PrefKeys.ORG_RAW_INPUT, "").orEmpty().trim()
            .ifEmpty { prefs.getString(PrefKeys.SERVER_URL, "").orEmpty().trim() }
            .let { if (UrlNormalizer.isDemoInput(it)) "" else it }

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_454a3710)))
        val editOrg = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.onb_org_hint)
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(
            ui.createOrgPickerButton(editOrg),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            }
        )
        authCard.addView(editOrg)

        val tvOrgPreview = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(2))
            visibility = View.GONE
        }
        fun updateOrgPreview() = ui.updateOrgUrlPreview(editOrg.text.toString(), tvOrgPreview)
        updateOrgPreview()
        editOrg.doAfterTextChanged { updateOrgPreview() }
        authCard.addView(tvOrgPreview)

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))
        val editUser = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
        }
        authCard.addView(editUser)

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))
        var passwordVisible = false
        val editPass = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f8d223a3)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(46), ui.dp(10))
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
            addView(editPass, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            addView(
                btnTogglePass,
                FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = ui.dp(4)
                }
            )
        }
        authCard.addView(passWrap)

        val tvTestStatus = TextView(context).apply {
            text = ""
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(2))
            visibility = View.GONE
        }

        fun persistCredentialsNow(): Boolean {
            val rawOrg = editOrg.text.toString().trim()
            val normUrl = UrlNormalizer.normalizeOrgUrl(rawOrg)
            val user = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val effectivePass = if (typedPass.isNotEmpty()) typedPass else existingSavedPass
            if (rawOrg.isEmpty() || normUrl.isEmpty() || UrlNormalizer.isDemoInput(rawOrg) || user.isEmpty() || effectivePass.isEmpty()) {
                return false
            }
            val authTriple = Triple(normUrl, user, effectivePass)
            if (credentialsSavedReal && lastSavedAuthTriple == authTriple) {
                return true
            }
            val appCtx = context.applicationContext
            val wasDemo = DemoModeHelper.isDemoEnabled(appCtx)
            SecureCredentialManager.saveCredentials(appCtx, user, effectivePass)
            BackgroundAuthHelper.clearSessionCache(appCtx)
            existingSavedUser = user
            existingSavedPass = effectivePass
            lastSavedAuthTriple = authTriple
            prefs.edit()
                .putString(PrefKeys.ORG_RAW_INPUT, rawOrg)
                .putString(PrefKeys.SERVER_URL, normUrl)
                .putBoolean(PrefKeys.DEMO_MODE, false)
                .apply()
            if (wasDemo) {
                demoExitCleanupInFlight = true
                DemoModeHelper.clearDemoDataOnExit(appCtx) {
                    demoExitCleanupInFlight = false
                    val pending = pendingAfterDemoExit
                    pendingAfterDemoExit = null
                    if (pending != null) {
                        pending.invoke()
                    } else if (!isDialogDismissed && currentStep >= STEP_CALENDAR) {
                        triggerHomeUnitPrefetch()
                        triggerRequestsPrefetch()
                    }
                }
            }
            credentialsSavedReal = true
            return true
        }

        triggerRequestsPrefetch = {
            if (credentialsSavedReal && !demoExitCleanupInFlight && requestsPrefetchJob?.isActive != true) {
                val appCtx = context.applicationContext
                val epoch = SessionCookieStore.sessionEpoch
                requestsPrefetchJob = AppCoroutines.launchIo {
                    if (DemoModeHelper.isDemoEnabled(appCtx) || SessionCookieStore.sessionEpoch != epoch) {
                        return@launchIo
                    }
                    try {
                        NumeronRequestsApi.fetchRequests(appCtx, "active")
                    } catch (_: Throwable) {
                    }
                    if (DemoModeHelper.isDemoEnabled(appCtx) || SessionCookieStore.sessionEpoch != epoch) {
                        return@launchIo
                    }
                    try {
                        NumeronRequestsApi.prefetchNewRequestFormTemplate(appCtx)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        authCard.addView(tvTestStatus)

        authCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_36fc19d3)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, ui.dp(10), 0, ui.dp(4))
            }
        )
        authCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_81489e67)
                setTextColor(ui.accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                setPadding(0, ui.dp(2), 0, ui.dp(2))
                setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }
            }
        )

        // =====================================================================
        // VAIHE 2: VUOROHISTORIAN HAKU TAUSTALLA
        // =====================================================================
        val step2 = makeStepContainer()
        addStepHero(step2, R.string.onb_step2_title, R.string.onb_step2_sub)

        val todayDate = LocalDate.now()
        val defaultThreeYearStartDate = ShiftSyncCoordinator.defaultPastHistoryFromDate(todayDate)
        val twelveMonthsAgoDate = todayDate.minusMonths(12).withDayOfMonth(1)
        var customPastDate = todayDate.minusYears(4).withDayOfYear(1)
        var selectedHistChoice = HIST_CHOICE_YEAR_START

        val histNoCredsCard = ui.createSectionCard(step2, DemoModeHelper.str(context, R.string.onb_hist_nocreds_title))
        histNoCredsCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_hist_nocreds_body)
                setTextColor(ui.secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(0f, 1.25f)
            }
        )
        val btnBackToAuth = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_hist_back_to_auth)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                goToStep(STEP_AUTH, -1)
            }
        }
        histNoCredsCard.addView(btnBackToAuth)

        val histOptionsCard = ui.createSectionCard(step2, DemoModeHelper.str(context, R.string.onb_hist_card_title))
        val histRows = ArrayList<Triple<Int, LinearLayout, TextView>>()
        lateinit var tvCustomDateSub: TextView

        fun resolveSelectedHistoryFromDate(): LocalDate? = when (selectedHistChoice) {
            HIST_CHOICE_YEAR_START -> defaultThreeYearStartDate
            HIST_CHOICE_ALL -> ShiftSyncCoordinator.MIN_PAST_FETCH_DATE
            HIST_CHOICE_12_MONTHS -> twelveMonthsAgoDate
            HIST_CHOICE_CUSTOM -> customPastDate
            else -> null
        }

        fun refreshHistChoiceStyles() {
            for ((choiceId, row, titleTv) in histRows) {
                val active = choiceId == selectedHistChoice
                row.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = ui.themeBorderHex)
                }
                titleTv.setTextColor(if (active) infoFgColor else ui.primaryTextColor)
            }
        }

        fun addHistOption(choiceId: Int, title: String, subtitle: String): TextView {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            }
            val titleTv = TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
            val subTv = TextView(context).apply {
                text = subtitle
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, ui.dp(2), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
            row.addView(titleTv)
            row.addView(subTv)
            histOptionsCard.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = ui.dp(8)
                }
            )
            histRows.add(Triple(choiceId, row, titleTv))
            return subTv
        }

        addHistOption(
            HIST_CHOICE_YEAR_START,
            DemoModeHelper.str(context, R.string.onb_hist_opt_year_title),
            DemoModeHelper.str(context, R.string.onb_hist_opt_from_date, defaultThreeYearStartDate.format(ShiftDomainUtils.FMT_DATE_SINGLE))
        )
        addHistOption(
            HIST_CHOICE_ALL,
            DemoModeHelper.str(context, R.string.onb_hist_opt_all_title),
            DemoModeHelper.str(context, R.string.onb_hist_opt_all_sub)
        )
        addHistOption(
            HIST_CHOICE_12_MONTHS,
            DemoModeHelper.str(context, R.string.onb_hist_opt_12m_title),
            DemoModeHelper.str(context, R.string.onb_hist_opt_from_date, twelveMonthsAgoDate.format(ShiftDomainUtils.FMT_DATE_SINGLE))
        )
        tvCustomDateSub = addHistOption(
            HIST_CHOICE_CUSTOM,
            DemoModeHelper.str(context, R.string.onb_hist_opt_custom_title),
            DemoModeHelper.str(context, R.string.onb_hist_opt_from_date, customPastDate.format(ShiftDomainUtils.FMT_DATE_SINGLE))
        )
        addHistOption(
            HIST_CHOICE_SKIP,
            DemoModeHelper.str(context, R.string.onb_hist_opt_skip_title),
            DemoModeHelper.str(context, R.string.onb_hist_opt_skip_sub)
        )
        refreshHistChoiceStyles()

        val tvWizardPastStatus = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(4))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        histOptionsCard.addView(tvWizardPastStatus)

        histOptionsCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_hist_bg_note)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(ui.dp(2), ui.dp(2), ui.dp(2), 0)
            }
        )

        fun triggerBackgroundHistoryFetchIfChosen() {
            if (!credentialsSavedReal || ShiftSyncCoordinator.isPastHistoryFetchRunning()) return
            val fromDate = resolveSelectedHistoryFromDate() ?: return
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isEmpty()) return
            val appCtx = context.applicationContext
            val launchFetch = {
                if (!ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                    quickUnitPrefetchJob?.cancel()
                    quickUnitPrefetchJob = null
                    requestsPrefetchJob?.cancel()
                    requestsPrefetchJob = null
                    ShiftSyncCoordinator.startPastHistoryFetch(
                        context = appCtx,
                        baseUrl = baseUrl,
                        fromDate = fromDate
                    )
                    if (completedWizard) {
                        ShiftSyncCoordinator.requestSyncAfterPastFetch(appCtx)
                    }
                }
            }
            pastFetchStartedInWizard = true
            if (demoExitCleanupInFlight) {
                pendingAfterDemoExit = launchFetch
            } else {
                launchFetch()
            }
        }

        // =====================================================================
        // VAIHE 3: KALENTERI, TYÖJAKSOT JA KOROSTUKSET
        // =====================================================================
        val step3 = makeStepContainer()
        addStepHero(step3, R.string.onb_step3_title, R.string.onb_step3_sub)

        val calCard = ui.createSectionCard(step3, DemoModeHelper.str(context, R.string.ui_63a55a53))
        val initSyncCal = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
        val calDetailsContainer = ui.createCollapsibleContainer(initSyncCal)
        var refreshCalPermUi: () -> Unit = {}
        val switchSyncCal = ui.createToggleRow(
            parent = calCard,
            title = DemoModeHelper.str(context, R.string.ui_1d9f2dec),
            subtitle = DemoModeHelper.str(context, R.string.ui_790e5d4c),
            initialChecked = initSyncCal
        ) { enabled ->
            ui.animateCollapsibleSection(calDetailsContainer, enabled)
            refreshCalPermUi()
        }

        var availableCalendars: List<CalendarOption> = emptyList()
        var selectedCalendarOpt: CalendarOption? = null
        val calChevron = UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18)
        lateinit var btnCalPicker: Button

        fun updateCalPickerLabel(opt: CalendarOption?) {
            if (opt != null) {
                btnCalPicker.text = opt.toString()
                btnCalPicker.setTextColor(ui.primaryTextColor)
                btnCalPicker.setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 10), null, calChevron, null)
            } else {
                btnCalPicker.setCompoundDrawables(null, null, calChevron, null)
            }
        }

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_d00a352c)))
        btnCalPicker = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = ui.themeBorderHex)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10))
            compoundDrawablePadding = ui.dp(8)
            setCompoundDrawables(null, null, calChevron, null)
            isEnabled = false
            setOnClickListener {
                if (availableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(6))
                }
                sheetRoot.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)
                        setTextColor(ui.accentColor)
                        textSize = 11.5f
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, ui.dp(10))
                    }
                )
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = ui.themeAccent)
                for (opt in availableCalendars) {
                    val active = opt.id == selectedCalendarOpt?.id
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
                        setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
                        compoundDrawablePadding = ui.dp(10)
                        setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 11), null, null, null)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            selectedCalendarOpt = opt
                            updateCalPickerLabel(opt)
                            calSheet.dismiss()
                        }
                    }
                    sheetRoot.addView(
                        optBtn,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = ui.dp(8)
                        }
                    )
                }
                calSheet.show()
            }
        }
        calDetailsContainer.addView(btnCalPicker, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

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
                        REQ_CODE_WIZARD_PERMS
                    )
                }
            }
        }
        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))
        val editUserTag = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f834a166)
            setText(prefs.getString(PrefKeys.CALENDAR_USER_TAG, "").orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            ui.styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)
        calCard.addView(calDetailsContainer)

        val switchConflictCheck = ui.createToggleRow(
            parent = calCard,
            title = DemoModeHelper.str(context, R.string.settings_conflict_toggle_title),
            subtitle = DemoModeHelper.str(context, R.string.settings_conflict_toggle_sub),
            initialChecked = prefs.getBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, false)
        ) {
            refreshCalPermUi()
        }
        calCard.addView(btnGrantCalPerm)

        val displayCard = ui.createSectionCard(step3, DemoModeHelper.str(context, R.string.ui_5715babd))
        val initPeriods = prefs.getBoolean(PrefKeys.SHOW_SHIFT_PERIODS, true)
        val periodBalContainer = ui.createCollapsibleContainer(initPeriods)
        val switchPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initPeriods
        ) { enabled ->
            ui.animateCollapsibleSection(periodBalContainer, enabled)
        }
        val switchPeriodBalance = ui.createToggleRow(
            parent = periodBalContainer,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        )
        displayCard.addView(periodBalContainer)

        val switchHolidays = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_d0b8aa4d),
            subtitle = DemoModeHelper.str(context, R.string.ui_3dfb1972),
            initialChecked = prefs.getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)
        )

        val initHighlightOther = prefs.getBoolean(PrefKeys.HIGHLIGHT_OTHER_LOCATION_SHIFTS, false)
        val homeUnitContainer = ui.createCollapsibleContainer(initHighlightOther)
        val switchHighlightOther = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_8339744f),
            subtitle = DemoModeHelper.str(context, R.string.ui_617d1ac6),
            initialChecked = initHighlightOther
        ) { enabled ->
            ui.animateCollapsibleSection(homeUnitContainer, enabled)
        }
        homeUnitContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c31d1f3f)))
        val initRealHomeUnit = prefs.getString(PrefKeys.HOME_UNIT_NAME, "").orEmpty().trim().let { saved ->
            val demoFi = DemoModeHelper.strByLang(context, false, R.string.ui_121a8b54)
            val demoEn = DemoModeHelper.strByLang(context, true, R.string.ui_121a8b54)
            if (saved.equals(demoFi, ignoreCase = true) || saved.equals(demoEn, ignoreCase = true)) "" else saved
        }
        val editHomeUnit = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_3bf6949d)
            setText(initRealHomeUnit)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            ui.styleEditText(this)
        }
        homeUnitContainer.addView(editHomeUnit)

        val homeUnitChipsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, ui.dp(6), 0, ui.dp(2))
        }
        val tvHomeUnitChipsHint = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(ui.dp(2), 0, 0, ui.dp(5))
        }
        homeUnitChipsBox.addView(tvHomeUnitChipsHint)
        val homeUnitChipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val homeUnitChipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(ui.dp(20))
            addView(homeUnitChipsRow)
        }
        homeUnitChipsBox.addView(homeUnitChipsScroll)
        val homeUnitChipButtons = ArrayList<Pair<String, Button>>()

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
                btn.setTextColor(if (active) infoFgColor else ui.secondaryTextColor)
                btn.setTypeface(btn.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun applyHomeUnitChips(units: List<String>, loading: Boolean) {
            homeUnitChipsRow.removeAllViews()
            homeUnitChipButtons.clear()
            if (units.isEmpty()) {
                if (loading) {
                    tvHomeUnitChipsHint.text = DemoModeHelper.str(context, R.string.onb_home_unit_chips_loading)
                    homeUnitChipsScroll.visibility = View.GONE
                    homeUnitChipsBox.visibility = View.VISIBLE
                } else {
                    homeUnitChipsBox.visibility = View.GONE
                }
                return
            }
            lastLoadedHomeUnits = units
            tvHomeUnitChipsHint.text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)
            homeUnitChipsScroll.visibility = View.VISIBLE
            for (uName in units) {
                val chipBtn = Button(context).apply {
                    text = uName
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = ui.dp(30)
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
                    ).apply { marginEnd = ui.dp(6) }
                )
            }
            refreshHomeUnitChipsState()
            homeUnitChipsBox.visibility = View.VISIBLE
        }

        editHomeUnit.doAfterTextChanged { refreshHomeUnitChipsState() }
        homeUnitContainer.addView(homeUnitChipsBox)
        displayCard.addView(homeUnitContainer)

        fun reloadHomeUnitSuggestions() {
            val appCtx = context.applicationContext
            val fetchBusy = quickUnitPrefetchJob?.isActive == true || ShiftSyncCoordinator.isPastHistoryFetchRunning() || demoExitCleanupInFlight
            if (lastLoadedHomeUnits.isEmpty() && fetchBusy) {
                applyHomeUnitChips(emptyList(), loading = true)
            }
            dialogScope.launch {
                val suggestedUnits = withContext(Dispatchers.IO) {
                    val locations = ArrayList<String>()
                    if (credentialsSavedReal && !DemoModeHelper.isDemoEnabled(appCtx) && !demoExitCleanupInFlight) {
                        val srcShifts = ShiftDomainUtils.loadCachedOrDemoWorkShifts(appCtx)
                        for (sh in srcShifts) {
                            if (!sh.isAllDayLeave && sh.location.isNotBlank()) {
                                locations.add(sh.location)
                            }
                        }
                        if (!DemoModeHelper.isDemoEnabled(appCtx)) {
                            val curYm = YearMonth.now()
                            val checkMonths = listOf(
                                curYm.plusMonths(1),
                                curYm,
                                curYm.minusMonths(1),
                                curYm.minusMonths(2),
                                curYm.minusMonths(3)
                            )
                            for (ym in checkMonths) {
                                val mc = NumeronCacheStore.loadMonthDisplayCache(appCtx, ym.year, ym.monthValue) ?: continue
                                for (day in mc.days.values) {
                                    for (sh in day.shifts) {
                                        if (sh.location.isNotBlank()) {
                                            locations.add(sh.location)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ShiftDomainUtils.extractSuggestedUnitTokens(locations, maxCount = 12)
                }
                if (isDialogDismissed) return@launch
                val stillBusy = quickUnitPrefetchJob?.isActive == true || ShiftSyncCoordinator.isPastHistoryFetchRunning() || demoExitCleanupInFlight
                applyHomeUnitChips(suggestedUnits, loading = suggestedUnits.isEmpty() && stillBusy)
            }
        }

        fun prefetchHomeUnitSuggestionsNow() {
            if (!credentialsSavedReal || isDialogDismissed || demoExitCleanupInFlight) return
            if (quickUnitPrefetchJob?.isActive == true || ShiftSyncCoordinator.isPastHistoryFetchRunning()) return
            if (lastLoadedHomeUnits.isNotEmpty()) return
            val appCtx = context.applicationContext
            quickUnitPrefetchJob = dialogScope.launch {
                val fetchedNew = withContext(Dispatchers.IO) {
                    val curYm = YearMonth.now()
                    val existingCur = NumeronCacheStore.loadMonthDisplayCache(appCtx, curYm.year, curYm.monthValue)
                    val existingHasLoc = existingCur?.days?.values?.any { d -> d.shifts.any { it.location.isNotBlank() } } == true
                    if (existingHasLoc) return@withContext false
                    var savedAny = false
                    for (ym in listOf(curYm, curYm.minusMonths(1))) {
                        val html = try {
                            NumeronApiClient.fetchMonthCalendarHtml(appCtx, ym.year, ym.monthValue)
                        } catch (_: Throwable) {
                            null
                        }
                        if (!html.isNullOrBlank()) {
                            val md = NumeronParser.parseMonthForDisplay(html)
                            if (md != null) {
                                NumeronCacheStore.saveMonthDisplayCache(appCtx, md)
                                savedAny = true
                                if (md.days.values.any { d -> d.shifts.any { it.location.isNotBlank() } }) {
                                    break
                                }
                            }
                        }
                    }
                    savedAny
                }
                if (!isDialogDismissed && (fetchedNew || currentStep == STEP_CALENDAR)) {
                    reloadHomeUnitSuggestions()
                }
            }
        }
        triggerHomeUnitPrefetch = ::prefetchHomeUnitSuggestionsNow

        fun updateCalPermButtonVisibility() {
            val hasRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val hasWrite = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val needsPerm = (switchSyncCal.isChecked && (!hasRead || !hasWrite)) ||
                (switchConflictCheck.isChecked && !hasRead)
            btnGrantCalPerm.visibility = if (needsPerm) View.VISIBLE else View.GONE
        }
        refreshCalPermUi = ::updateCalPermButtonVisibility

        fun reloadWritableCalendars() {
            val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            updateCalPermButtonVisibility()
            if (!hasCalPerm) {
                availableCalendars = emptyList()
                selectedCalendarOpt = null
                updateCalPickerLabel(null)
                btnCalPicker.text = DemoModeHelper.str(context, R.string.ui_11e1e7e6)
                btnCalPicker.setTextColor(ui.mutedTextColor)
                btnCalPicker.isEnabled = false
                return
            }
            val appCtx = context.applicationContext
            dialogScope.launch {
                val cals = withContext(Dispatchers.IO) { SettingsSystemHelper.getAvailableCalendars(appCtx) }
                if (isDialogDismissed) return@launch
                availableCalendars = cals
                if (cals.isNotEmpty()) {
                    val savedId = selectedCalendarOpt?.id ?: prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                    val chosen = cals.firstOrNull { it.id == savedId } ?: cals.first()
                    selectedCalendarOpt = chosen
                    updateCalPickerLabel(chosen)
                    btnCalPicker.isEnabled = true
                } else {
                    selectedCalendarOpt = null
                    updateCalPickerLabel(null)
                    btnCalPicker.text = DemoModeHelper.str(context, R.string.ui_b8387ecb)
                    btnCalPicker.setTextColor(ui.mutedTextColor)
                    btnCalPicker.isEnabled = false
                }
            }
        }

        // =====================================================================
        // VAIHE 4: ILMOITUKSET JA MUISTUTUKSET
        // =====================================================================
        val step4 = makeStepContainer()
        addStepHero(step4, R.string.onb_step4_title, R.string.onb_step4_sub)

        val notifCard = ui.createSectionCard(step4, DemoModeHelper.str(context, R.string.ui_9de8ef69))
        val initReminders = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
        val initGuard = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
        val initTrackReqs = prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true)
        val initNotifyChanges = prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true)

        lateinit var refreshNotifPermCard: () -> Unit

        val remContainer = ui.createCollapsibleContainer(initReminders)
        val switchReminders = ui.createToggleRow(
            parent = notifCard,
            title = DemoModeHelper.str(context, R.string.ui_fb1acf52),
            subtitle = DemoModeHelper.str(context, R.string.ui_f92cc78b),
            initialChecked = initReminders
        ) { enabled ->
            ui.animateCollapsibleSection(remContainer, enabled)
            refreshNotifPermCard()
        }
        val remPicker = ui.createMinutesPickerControl(
            parent = remContainer,
            title = DemoModeHelper.str(context, R.string.ui_1ec9e937),
            initialMinutes = prefs.getInt(PrefKeys.REMINDER_MINUTES, 15).coerceIn(1, 240),
            presets = listOf(10, 15, 30, 45, 60),
            allowCustom = true,
            minVal = 1,
            maxVal = 240
        )
        notifCard.addView(remContainer)

        val guardContainer = ui.createCollapsibleContainer(initGuard)
        val switchGuard = ui.createToggleRow(
            parent = notifCard,
            title = DemoModeHelper.str(context, R.string.ui_f4190378),
            subtitle = DemoModeHelper.str(context, R.string.ui_e5c4f8d9),
            initialChecked = initGuard
        ) { enabled ->
            ui.animateCollapsibleSection(guardContainer, enabled)
            refreshNotifPermCard()
        }
        val guardPicker = ui.createMinutesPickerControl(
            parent = guardContainer,
            title = DemoModeHelper.str(context, R.string.ui_5e7f8755),
            initialMinutes = prefs.getInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, 15).coerceIn(5, 60),
            presets = listOf(10, 15, 20, 30),
            allowCustom = false,
            minVal = 5,
            maxVal = 60
        )
        notifCard.addView(guardContainer)

        val switchTrackReqs = ui.createToggleRow(
            parent = notifCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initTrackReqs
        ) { refreshNotifPermCard() }

        val switchNotifyChanges = ui.createToggleRow(
            parent = notifCard,
            title = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_title),
            subtitle = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_sub),
            initialChecked = initNotifyChanges
        ) { refreshNotifPermCard() }

        val notifPermBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, themeWarnBg, 12f, ui.themeWarnIcon)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            visibility = View.GONE
        }
        val tvNotifPermText = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_notif_perm_needed)
            setTextColor(UiStyleHelper.parseColorCached(themeWarnFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val btnGrantNotifPerm = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.demo_welcome_allow_notif)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val hostAct = context as? Activity
                if (hostAct != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ActivityCompat.requestPermissions(
                        hostAct,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        REQ_CODE_WIZARD_PERMS
                    )
                } else {
                    SettingsSystemHelper.openNotificationSettings(context)
                }
            }
        }
        notifPermBox.addView(tvNotifPermText)
        notifPermBox.addView(btnGrantNotifPerm)
        step4.addView(
            notifPermBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(10)
            }
        )

        val tvNotifGrantedBadge = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.onb_notif_perm_ok)
            setTextColor(posFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, themePosBg, 10f, themePosBd)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            visibility = View.GONE
        }
        step4.addView(
            tvNotifGrantedBadge,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(10)
            }
        )

        refreshNotifPermCard = {
            val anyNotifWanted = switchReminders.isChecked ||
                switchGuard.isChecked ||
                switchTrackReqs.isChecked ||
                switchNotifyChanges.isChecked
            val canPost = ShiftReminderReceiver.canPostNotifications(context)
            if (!anyNotifWanted) {
                notifPermBox.visibility = View.GONE
                tvNotifGrantedBadge.visibility = View.GONE
            } else if (!canPost) {
                notifPermBox.visibility = View.VISIBLE
                tvNotifGrantedBadge.visibility = View.GONE
            } else {
                notifPermBox.visibility = View.GONE
                tvNotifGrantedBadge.visibility = View.VISIBLE
            }
        }
        refreshNotifPermCard()

        // =====================================================================
        // VAIHE 5: PALKKA- JA LISÄARVIO (Täysin valinnainen)
        // =====================================================================
        val step5 = makeStepContainer()
        addStepHero(step5, R.string.onb_step5_title, R.string.onb_step5_sub)

        val salaryCard = ui.createSectionCard(step5, DemoModeHelper.str(context, R.string.settings_salary_section_title))
        val existingRealSalary = if (!DemoModeHelper.isDemoEnabled(context)) {
            ShiftAllowanceHelper.getCurrentEffectiveSalary(context)
        } else {
            null
        }
        val initSalaryOn = existingRealSalary != null && ShiftAllowanceHelper.isSalaryEstimatesEnabled(context)
        var salMode = existingRealSalary?.mode ?: ShiftAllowanceHelper.SALARY_MODE_MONTHLY
        var salWorkPct = if (!DemoModeHelper.isDemoEnabled(context)) ShiftAllowanceHelper.getDefaultWorkTimePercent(context) else ShiftAllowanceHelper.DEFAULT_WORK_TIME_PERCENT
        var salBonusMode = if (!DemoModeHelper.isDemoEnabled(context)) ShiftAllowanceHelper.getHolidayBonusMode(context) else ShiftAllowanceHelper.HOLIDAY_BONUS_NONE
        var salBonusMonth = if (!DemoModeHelper.isDemoEnabled(context)) ShiftAllowanceHelper.getHolidayBonusMonth(context) else ShiftAllowanceHelper.DEFAULT_HOLIDAY_BONUS_MONTH
        var salPaydayDay = if (!DemoModeHelper.isDemoEnabled(context)) ShiftAllowanceHelper.getPaydayDay(context) else ShiftAllowanceHelper.PAYDAY_OFF
        val isDemoAtOpen = DemoModeHelper.isDemoEnabled(context)
        val existingServiceStart = if (!isDemoAtOpen) ShiftAllowanceHelper.getServiceStartDate(context) else null
        val existingAutoExp = if (!isDemoAtOpen) ShiftAllowanceHelper.isAutoExperienceBonusEnabled(context) else false
        val activeTesProfile = if (!isDemoAtOpen) ShiftAllowanceHelper.getTesProfile(context) else ShiftAllowanceHelper.TES_PROFILE_SOTE
        val initLegacyBonusMode = salBonusMode
        var salPrivateSector = salBonusMode == ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50
        var salAutoExpBonus = existingAutoExp && !salPrivateSector
        var salExpYearsModified = false
        var salPrivateTouched = false
        var salAutoExpTouched = false
        var resolveSalExpState: () -> Pair<LocalDate?, Double> = { null to 0.0 }
        var refreshSalExpUiRef: (() -> Unit)? = null
        val initSalPayoutRule = if (!isDemoAtOpen) ShiftAllowanceHelper.getPayoutRule(context) else ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY
        val initSalTaxPct = if (!isDemoAtOpen) ShiftAllowanceHelper.getTaxPercent(context) else null
        var salIncludeStatutory = if (!isDemoAtOpen) ShiftAllowanceHelper.isIncludeStatutoryDeductions(context) else true
        val initSalStatutoryPct = if (!isDemoAtOpen) ShiftAllowanceHelper.getStatutoryDeductionsPercent(context) else ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
        var salUnionMode = if (!isDemoAtOpen) ShiftAllowanceHelper.getUnionFeeMode(context) else ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT
        val initSalUnionVal = if (!isDemoAtOpen) ShiftAllowanceHelper.getUnionFeeRawValue(context) else 0.0

        val salaryFieldsContainer = ui.createCollapsibleContainer(initSalaryOn)
        val switchSalaryOn = ui.createToggleRow(
            parent = salaryCard,
            title = DemoModeHelper.str(context, R.string.salary_master_toggle_title),
            subtitle = DemoModeHelper.str(context, R.string.onb_salary_toggle_sub),
            initialChecked = initSalaryOn
        ) { enabled ->
            ui.animateCollapsibleSection(salaryFieldsContainer, enabled)
        }

        val salModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ui.dp(10), 0, ui.dp(8))
        }
        val btnSalMonthly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_monthly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnSalHourly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_hourly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        salModeRow.addView(btnSalMonthly, LinearLayout.LayoutParams(0, ui.dp(38), 1f).apply { marginEnd = ui.dp(6) })
        salModeRow.addView(btnSalHourly, LinearLayout.LayoutParams(0, ui.dp(38), 1f))
        salaryFieldsContainer.addView(salModeRow)

        val lblSalAmount = ui.createLabel(DemoModeHelper.str(context, R.string.allowance_salary_amount_monthly))
        salaryFieldsContainer.addView(lblSalAmount)
        val editSalAmount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            ui.styleEditText(this)
            if (existingRealSalary != null && existingRealSalary.value > 0.0) {
                val sep = ShiftDomainUtils.decimalSeparator(en)
                setText(String.format(Locale.US, "%.2f", existingRealSalary.value).replace(".", sep))
            }
        }
        salaryFieldsContainer.addView(editSalAmount)

        val monthlyOnlyBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val monthlyAdvBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val initSalDiv = existingRealSalary?.monthlyDivisor ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
        var salDivExpanded = initSalDiv != ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR

        val salDivSummaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 6f)
            setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(4))
        }
        val tvSalHourlyPreview = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        val tvSalHourlyExpPreview = TextView(context).apply {
            setTextColor(posFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, ui.dp(2), 0, 0)
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        val salDivLeftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvSalHourlyPreview)
            addView(tvSalHourlyExpPreview)
        }
        val tvSalDivToggle = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(ui.dp(6), ui.dp(2), ui.dp(2), ui.dp(2))
            UiStyleHelper.applyTabularNums(this)
        }
        salDivSummaryRow.addView(
            salDivLeftCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) }
        )
        salDivSummaryRow.addView(tvSalDivToggle)
        monthlyAdvBox.addView(salDivSummaryRow)

        val salDivEditBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (salDivExpanded) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, ui.dp(4))
        }
        salDivEditBox.addView(ui.createLabel(DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)))
        val editSalDivisor = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initSalDiv.toString())
            ui.styleEditText(this)
        }
        salDivEditBox.addView(editSalDivisor)
        salDivEditBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_hint)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(ui.dp(2), ui.dp(3), 0, 0)
            }
        )
        monthlyAdvBox.addView(salDivEditBox)

        monthlyOnlyBox.addView(ui.createLabel(DemoModeHelper.str(context, R.string.allowance_work_pct_label)))
        val wpPresets = listOf(100, 80, 75, 60, 50)
        val wpRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, ui.dp(4))
        }
        val wpBtns = ArrayList<Pair<Int, Button>>()
        val tvWpPreview = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(ui.dp(2), 0, 0, ui.dp(4))
            UiStyleHelper.applyTabularNums(this)
        }
        fun refreshSalaryPreviews() {
            val isMonthly = salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            val (_, effExpPct) = resolveSalExpState()
            val expBonusActive = isMonthly && !salPrivateSector && salAutoExpBonus && effExpPct > 0.0
            lblSalAmount.text = DemoModeHelper.str(
                context,
                when {
                    !isMonthly -> R.string.allowance_salary_amount_hourly
                    expBonusActive -> R.string.allowance_salary_amount_monthly_base
                    else -> R.string.allowance_salary_amount_monthly
                }
            )
            val amt = ShiftDomainUtils.parsePositiveDecimal(editSalAmount.text?.toString())
            val div = (editSalDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
            tvSalDivToggle.text = DemoModeHelper.str(
                context,
                R.string.salary_divisor_toggle_chip,
                div,
                if (salDivExpanded) "▴" else "▾"
            )
            if (amt != null && div > 0) {
                tvSalHourlyPreview.text = DemoModeHelper.str(
                    context,
                    R.string.salary_divisor_hourly_preview,
                    ShiftAllowanceHelper.formatEuros(amt / div.toDouble(), en)
                )
                if (expBonusActive) {
                    val boostedHourly = (amt * (1.0 + effExpPct / 100.0)) / div.toDouble()
                    tvSalHourlyExpPreview.text = DemoModeHelper.str(
                        context,
                        R.string.salary_divisor_hourly_exp_preview,
                        Math.round(effExpPct).toInt(),
                        ShiftAllowanceHelper.formatEuros(boostedHourly, en)
                    )
                    tvSalHourlyExpPreview.visibility = View.VISIBLE
                } else {
                    tvSalHourlyExpPreview.visibility = View.GONE
                }
            } else {
                tvSalHourlyPreview.text = ""
                tvSalHourlyExpPreview.visibility = View.GONE
            }
            tvWpPreview.text = when {
                amt != null && expBonusActive -> {
                    val payable = amt * (1.0 + effExpPct / 100.0) * (salWorkPct / 100.0)
                    DemoModeHelper.str(
                        context,
                        R.string.allowance_work_pct_preview_with_exp,
                        salWorkPct,
                        Math.round(effExpPct).toInt(),
                        ShiftAllowanceHelper.formatEuros(payable, en)
                    )
                }
                salWorkPct < 100 && amt != null -> {
                    DemoModeHelper.str(
                        context,
                        R.string.allowance_work_pct_preview_part,
                        salWorkPct,
                        ShiftAllowanceHelper.formatEuros(amt * (salWorkPct / 100.0), en)
                    )
                }
                else -> DemoModeHelper.str(context, R.string.allowance_work_pct_preview_full)
            }
        }
        fun refreshWpChips() {
            for ((pct, b) in wpBtns) {
                val active = pct == salWorkPct
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 9f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 9f)
                }
                b.setTextColor(if (active) infoFgColor else ui.secondaryTextColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            refreshSalaryPreviews()
        }
        wpPresets.forEachIndexed { idx, pct ->
            val b = Button(context).apply {
                text = "$pct %"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = ui.dp(34)
                maxLines = 1
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    salWorkPct = pct
                    refreshWpChips()
                }
            }
            wpBtns.add(pct to b)
            wpRow.addView(
                b,
                LinearLayout.LayoutParams(0, ui.dp(34), 1f).apply {
                    if (idx < wpPresets.lastIndex) marginEnd = ui.dp(5)
                }
            )
        }
        monthlyOnlyBox.addView(wpRow)
        monthlyOnlyBox.addView(tvWpPreview)

        monthlyAdvBox.addView(ui.createLabel(DemoModeHelper.str(context, R.string.onb_salary_experience_label)))
        val expInputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(4))
        }
        val editSalExpYears = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = DemoModeHelper.str(context, R.string.onb_salary_exp_years_hint)
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
            if (existingServiceStart != null) {
                val initYrs = ShiftAllowanceHelper.computeServiceDurationPure(existingServiceStart, LocalDate.now()).years
                setText(initYrs.toString())
            }
        }
        val btnSalPrivateSector = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_holiday_bonus_priv_50)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(ui.dp(10), ui.dp(2), ui.dp(10), ui.dp(2))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = ui.dp(40)
            maxLines = 1
        }
        expInputRow.addView(
            editSalExpYears,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) }
        )
        expInputRow.addView(
            btnSalPrivateSector,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(40))
        )
        monthlyAdvBox.addView(expInputRow)

        val tvSalExpTierSummary = TextView(context).apply {
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(ui.dp(2), ui.dp(2), 0, ui.dp(4))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        monthlyAdvBox.addView(tvSalExpTierSummary)

        val expAutoCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.makeCardBg(ui.themeCardAltHex, ui.themeBorderHex, 12)
            setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
            visibility = View.GONE
        }
        val expAutoTextCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tvSalExpBonusTitle = TextView(context).apply {
            setTextColor(ui.primaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val tvSalExpBonusSub = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, ui.dp(2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        expAutoTextCol.addView(tvSalExpBonusTitle)
        expAutoTextCol.addView(tvSalExpBonusSub)
        var syncingSalExpSwitch = false
        val swSalAutoExpBonus = Switch(context).apply {
            isChecked = salAutoExpBonus
            UiStyleHelper.applySwitchTheme(context, this)
        }
        expAutoCard.addView(
            expAutoTextCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) }
        )
        expAutoCard.addView(swSalAutoExpBonus)
        expAutoCard.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            swSalAutoExpBonus.isChecked = !swSalAutoExpBonus.isChecked
        }
        monthlyAdvBox.addView(
            expAutoCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(2)
                bottomMargin = ui.dp(4)
            }
        )

        val bMonthBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun parseExpYearsInput(): Int? {
            val raw = editSalExpYears.text?.toString().orEmpty().trim()
            if (raw.isEmpty()) return null
            return raw.toIntOrNull()?.coerceIn(0, 60)
        }

        fun resolveTargetServiceStart(): LocalDate? {
            if (!salExpYearsModified) return existingServiceStart
            val yrs = parseExpYearsInput() ?: return null
            return LocalDate.now().withDayOfMonth(1).minusYears(yrs.toLong())
        }

        resolveSalExpState = {
            val svcStart = resolveTargetServiceStart()
            val supportsAutoExp = activeTesProfile == ShiftAllowanceHelper.TES_PROFILE_SOTE ||
                activeTesProfile == ShiftAllowanceHelper.TES_PROFILE_TPTES
            val pct = if (!salPrivateSector && supportsAutoExp && svcStart != null) {
                ShiftAllowanceHelper.resolveExperienceBonusPercentPure(
                    serviceStart = svcStart,
                    date = LocalDate.now(),
                    tesProfile = activeTesProfile,
                    enabled = true
                )
            } else {
                0.0
            }
            svcStart to pct
        }

        fun refreshExperienceUi() {
            btnSalPrivateSector.background = if (salPrivateSector) {
                UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 9f, strokeHex = themeInfoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 9f)
            }
            btnSalPrivateSector.setTextColor(if (salPrivateSector) infoFgColor else ui.secondaryTextColor)
            btnSalPrivateSector.setTypeface(null, if (salPrivateSector) Typeface.BOLD else Typeface.NORMAL)

            val (svcStart, expPctNow) = resolveSalExpState()
            val todayNow = LocalDate.now()
            val hasLegacyFixed = !salExpYearsModified && !salPrivateTouched &&
                initLegacyBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE &&
                initLegacyBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO &&
                initLegacyBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50

            if (salPrivateSector) {
                tvSalExpTierSummary.text = DemoModeHelper.str(context, R.string.onb_salary_exp_private_summary)
                tvSalExpTierSummary.visibility = View.VISIBLE
            } else if (svcStart != null) {
                var rule = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
                    configuredMode = ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
                    serviceStart = svcStart,
                    year = todayNow.year,
                    tesProfile = activeTesProfile
                )
                if (rule.effectiveMode == ShiftAllowanceHelper.HOLIDAY_BONUS_NONE) {
                    rule = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
                        configuredMode = ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
                        serviceStart = svcStart,
                        year = todayNow.year + 1,
                        tesProfile = activeTesProfile
                    )
                }
                val bonusPctStr = when (rule.effectiveMode) {
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 -> "4 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 -> "5 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 -> "6 %"
                    ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50 -> "50 %"
                    else -> ""
                }
                if (bonusPctStr.isNotEmpty()) {
                    val vacDays = rule.vacationDaysHint
                    tvSalExpTierSummary.text = if (vacDays != null && vacDays > 0) {
                        DemoModeHelper.str(context, R.string.onb_salary_exp_auto_summary_days, bonusPctStr, vacDays)
                    } else {
                        DemoModeHelper.str(context, R.string.onb_salary_exp_auto_summary, bonusPctStr)
                    }
                    tvSalExpTierSummary.visibility = View.VISIBLE
                } else {
                    tvSalExpTierSummary.visibility = View.GONE
                }
            } else if (hasLegacyFixed) {
                val legacyLbl = when (initLegacyBonusMode) {
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4 -> DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_4)
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5 -> DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_5)
                    ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6 -> DemoModeHelper.str(context, R.string.allowance_holiday_bonus_kt_6)
                    else -> ""
                }
                if (legacyLbl.isNotEmpty()) {
                    tvSalExpTierSummary.text = DemoModeHelper.str(context, R.string.onb_salary_exp_auto_summary, legacyLbl)
                    tvSalExpTierSummary.visibility = View.VISIBLE
                } else {
                    tvSalExpTierSummary.visibility = View.GONE
                }
            } else {
                tvSalExpTierSummary.visibility = View.GONE
            }

            val showExpBonusCard = !salPrivateSector && expPctNow > 0.0
            val nextExpCardVis = if (showExpBonusCard) View.VISIBLE else View.GONE
            if (expAutoCard.visibility != nextExpCardVis) {
                UiStyleHelper.beginSmoothLayoutTransition(monthlyAdvBox, 150L)
                expAutoCard.visibility = nextExpCardVis
            }
            if (showExpBonusCard) {
                val expPctInt = Math.round(expPctNow).toInt()
                tvSalExpBonusTitle.text = DemoModeHelper.str(context, R.string.onb_salary_exp_bonus_switch_title, expPctInt)
                val parsedAmt = ShiftDomainUtils.parsePositiveDecimal(editSalAmount.text?.toString())
                val divVal = (editSalDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                    ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
                if (salAutoExpBonus && parsedAmt != null && salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                    val boosted = parsedAmt * (1.0 + expPctNow / 100.0)
                    val boostedHourly = boosted / divVal.toDouble()
                    tvSalExpBonusSub.text = DemoModeHelper.str(
                        context,
                        R.string.service_exp_bonus_active_preview,
                        expPctInt,
                        ShiftAllowanceHelper.formatEuros(parsedAmt, en),
                        ShiftAllowanceHelper.formatEuros(boosted, en),
                        ShiftAllowanceHelper.formatEuros(boostedHourly, en)
                    )
                    tvSalExpBonusSub.setTextColor(posFgColor)
                } else {
                    tvSalExpBonusSub.text = DemoModeHelper.str(context, R.string.service_exp_bonus_switch_sub)
                    tvSalExpBonusSub.setTextColor(ui.mutedTextColor)
                }
            }

            val showBonusMonth = salPrivateSector || svcStart != null || hasLegacyFixed
            val nextBonusMonthVis = if (showBonusMonth) View.VISIBLE else View.GONE
            if (bMonthBox.visibility != nextBonusMonthVis) {
                UiStyleHelper.beginSmoothLayoutTransition(monthlyAdvBox, 150L)
                bMonthBox.visibility = nextBonusMonthVis
            }
        }
        refreshSalExpUiRef = ::refreshExperienceUi

        editSalExpYears.doAfterTextChanged {
            salExpYearsModified = true
            refreshExperienceUi()
            refreshSalaryPreviews()
        }
        btnSalPrivateSector.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            salPrivateTouched = true
            salPrivateSector = !salPrivateSector
            if (salPrivateSector && salAutoExpBonus) {
                salAutoExpBonus = false
                salAutoExpTouched = true
                syncingSalExpSwitch = true
                try {
                    swSalAutoExpBonus.isChecked = false
                } finally {
                    syncingSalExpSwitch = false
                }
            }
            refreshExperienceUi()
            refreshSalaryPreviews()
        }
        swSalAutoExpBonus.setOnCheckedChangeListener { swView, isChecked ->
            if (syncingSalExpSwitch) return@setOnCheckedChangeListener
            UiStyleHelper.performTickHaptic(swView)
            salAutoExpTouched = true
            salAutoExpBonus = isChecked
            refreshExperienceUi()
            refreshSalaryPreviews()
        }

        bMonthBox.addView(ui.createLabel(DemoModeHelper.str(context, R.string.allowance_holiday_bonus_month_label)))
        val bmRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val bmBtns = ArrayList<Pair<Int, Button>>()
        val shortMonths = DemoModeHelper.strArray(context, R.array.months_short)
        val bmPresets = listOf(6, 7, 8)
        fun refreshBonusMonthChips() {
            for ((m, b) in bmBtns) {
                val active = m == salBonusMonth
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 9f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 9f)
                }
                b.setTextColor(if (active) infoFgColor else ui.secondaryTextColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        bmPresets.forEachIndexed { idx, m ->
            val b = Button(context).apply {
                text = shortMonths.getOrElse(m - 1) { m.toString() }
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                minHeight = 0
                minimumHeight = ui.dp(34)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    salBonusMonth = m
                    refreshBonusMonthChips()
                }
            }
            bmBtns.add(m to b)
            bmRow.addView(
                b,
                LinearLayout.LayoutParams(0, ui.dp(34), 1f).apply {
                    if (idx < bmPresets.lastIndex) marginEnd = ui.dp(6)
                }
            )
        }
        bMonthBox.addView(bmRow)
        monthlyAdvBox.addView(bMonthBox)
        monthlyAdvBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_salary_experience_hint)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(4))
            }
        )
        salaryFieldsContainer.addView(monthlyOnlyBox)

        // Valinnainen veroprosentti ja lakisääteiset sivukulut nettoarvioille
        val salTaxSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(8), 0, 0)
        }
        salTaxSection.addView(
            View(context).apply { setBackgroundColor(ui.borderColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = ui.dp(4)
                bottomMargin = ui.dp(6)
            }
        )
        salTaxSection.addView(ui.createLabel(DemoModeHelper.str(context, R.string.salary_tax_section_label)))
        val taxDecSep = ShiftDomainUtils.decimalSeparator(en)
        val editSalTaxPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = DemoModeHelper.str(context, R.string.salary_tax_input_hint)
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
            if (initSalTaxPct != null) {
                setText(ShiftDomainUtils.formatDecimal(initSalTaxPct, en, 1).replace(" ", ""))
            }
        }
        salTaxSection.addView(editSalTaxPct)

        val salStatutoryBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initSalTaxPct != null) View.VISIBLE else View.GONE
            setPadding(0, ui.dp(4), 0, 0)
        }
        val editSalStatutoryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(2))
            visibility = if (salIncludeStatutory) View.VISIBLE else View.GONE
        }
        val editSalStatutoryPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "8${taxDecSep}0"
            isSingleLine = true
            gravity = Gravity.END
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
            setText(ShiftDomainUtils.formatDecimal(initSalStatutoryPct, en, 1).replace(" ", ""))
        }
        editSalStatutoryRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_statutory_pct_label)
                setTextColor(ui.secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) }
        )
        editSalStatutoryRow.addView(editSalStatutoryPct, LinearLayout.LayoutParams(ui.dp(78), LinearLayout.LayoutParams.WRAP_CONTENT))
        editSalStatutoryRow.addView(
            TextView(context).apply {
                text = "%"
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(ui.dp(6), 0, ui.dp(2), 0)
            }
        )

        val editSalUnionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(2))
        }
        val editSalUnionPct = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = if (salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) "12${taxDecSep}00" else "1${taxDecSep}2"
            isSingleLine = true
            gravity = Gravity.END
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
            if (initSalUnionVal > 0.0) {
                val decs = if (salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) 2 else 1
                setText(ShiftDomainUtils.formatDecimal(initSalUnionVal, en, decs).replace(" ", ""))
            }
        }
        lateinit var btnSalUnionMode: Button
        editSalUnionRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.salary_union_pct_label)
                setTextColor(ui.secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) }
        )
        editSalUnionRow.addView(editSalUnionPct, LinearLayout.LayoutParams(ui.dp(74), LinearLayout.LayoutParams.WRAP_CONTENT))
        btnSalUnionMode = Button(context).apply {
            text = if (salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                DemoModeHelper.str(context, R.string.salary_union_mode_fixed)
            } else {
                "%"
            }
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 9f, strokeHex = themeInfoBd)
            minWidth = 0
            minimumWidth = ui.dp(48)
            minHeight = 0
            minimumHeight = ui.dp(34)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            UiStyleHelper.applyTabularNums(this)
        }
        editSalUnionRow.addView(
            btnSalUnionMode,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(34)).apply {
                marginStart = ui.dp(6)
            }
        )

        val tvSalTaxPreview = TextView(context).apply {
            setTextColor(ui.mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(2))
            UiStyleHelper.applyTabularNums(this)
        }

        fun refreshSalTaxPreview() {
            val rawTax = editSalTaxPct.text?.toString().orEmpty().trim()
            val parsedTax = ShiftDomainUtils.parsePositiveDecimal(rawTax)
                ?.takeIf { it <= ShiftAllowanceHelper.MAX_TAX_PERCENT }
            if (parsedTax == null) {
                if (salStatutoryBox.visibility != View.GONE) {
                    UiStyleHelper.beginSmoothLayoutTransition((salStatutoryBox.parent as? ViewGroup) ?: salStatutoryBox, 150L)
                    salStatutoryBox.visibility = View.GONE
                }
                tvSalTaxPreview.text = DemoModeHelper.str(context, R.string.salary_tax_empty_hint)
                return
            }
            val nextSalStatRowVis = if (salIncludeStatutory) View.VISIBLE else View.GONE
            if (salStatutoryBox.visibility != View.VISIBLE || editSalStatutoryRow.visibility != nextSalStatRowVis) {
                UiStyleHelper.beginSmoothLayoutTransition((salStatutoryBox.parent as? ViewGroup) ?: salStatutoryBox, 150L)
            }
            salStatutoryBox.visibility = View.VISIBLE
            editSalStatutoryRow.visibility = nextSalStatRowVis
            val parsedStat = ShiftDomainUtils.parseNonNegativeDecimal(
                editSalStatutoryPct.text?.toString(),
                ShiftAllowanceHelper.MAX_STATUTORY_DEDUCTIONS_PERCENT
            ) ?: ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
            val isFixedSalUnion = salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            val maxSalUnion = if (isFixedSalUnion) {
                ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS
            } else {
                ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
            }
            val parsedUnionRaw = ShiftDomainUtils.parsePositiveDecimal(editSalUnionPct.text?.toString())
                ?.takeIf { it <= maxSalUnion }
                ?: 0.0
            tvSalTaxPreview.text = ShiftAllowanceHelper.formatTaxDeductionPreview(
                context = context,
                taxPercent = parsedTax,
                includeStatutory = salIncludeStatutory,
                statutoryPercent = parsedStat,
                unionFeeRaw = parsedUnionRaw,
                unionFeeMode = salUnionMode
            )
        }

        ui.createToggleRow(
            parent = salStatutoryBox,
            title = DemoModeHelper.str(context, R.string.salary_statutory_toggle_title),
            subtitle = DemoModeHelper.str(context, R.string.salary_statutory_toggle_sub),
            initialChecked = salIncludeStatutory
        ) { enabled ->
            salIncludeStatutory = enabled
            refreshSalTaxPreview()
        }
        salStatutoryBox.addView(editSalStatutoryRow)
        salStatutoryBox.addView(editSalUnionRow)
        salTaxSection.addView(tvSalTaxPreview)
        btnSalUnionMode.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            salUnionMode = if (salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT
            } else {
                ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            }
            val nowFixed = salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
            btnSalUnionMode.text = if (nowFixed) {
                DemoModeHelper.str(context, R.string.salary_union_mode_fixed)
            } else {
                "%"
            }
            editSalUnionPct.hint = if (nowFixed) "12${taxDecSep}00" else "1${taxDecSep}2"
            refreshSalTaxPreview()
        }
        editSalTaxPct.doAfterTextChanged { refreshSalTaxPreview() }
        editSalStatutoryPct.doAfterTextChanged { refreshSalTaxPreview() }
        editSalUnionPct.doAfterTextChanged { refreshSalTaxPreview() }
        refreshSalTaxPreview()
        salaryFieldsContainer.addView(salTaxSection)

        val salPaydaySection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(8), 0, 0)
        }
        salPaydaySection.addView(
            View(context).apply { setBackgroundColor(ui.borderColor) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = ui.dp(4)
                bottomMargin = ui.dp(6)
            }
        )
        salPaydaySection.addView(ui.createLabel(DemoModeHelper.str(context, R.string.payday_section_label)))
        val salPaydayRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ui.dp(2), 0, ui.dp(2))
        }
        val salPaydayCodes = listOf(
            ShiftAllowanceHelper.PAYDAY_OFF,
            ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY,
            ShiftAllowanceHelper.PAYDAY_MONTH_END,
            -1
        )
        val salPaydayBtns = ArrayList<Pair<Int, Button>>()
        fun refreshSalPaydayChips() {
            val isCustomDay = salPaydayDay in 1..31 && salPaydayDay != ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY
            for ((code, b) in salPaydayBtns) {
                val active = if (code == -1) isCustomDay else salPaydayDay == code
                if (code == -1) {
                    b.text = if (isCustomDay) {
                        DemoModeHelper.str(context, R.string.payday_opt_day_n, salPaydayDay)
                    } else {
                        DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
                    }
                }
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 9f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 9f)
                }
                b.setTextColor(if (active) infoFgColor else ui.secondaryTextColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        salPaydayCodes.forEachIndexed { idx, code ->
            val lbl = when (code) {
                ShiftAllowanceHelper.PAYDAY_OFF -> DemoModeHelper.str(context, R.string.payday_opt_off)
                ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY -> DemoModeHelper.str(context, R.string.payday_opt_day_n, 15)
                ShiftAllowanceHelper.PAYDAY_MONTH_END -> DemoModeHelper.str(context, R.string.payday_opt_month_end)
                else -> DemoModeHelper.str(context, R.string.allowance_work_pct_custom)
            }
            val b = Button(context).apply {
                text = lbl
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                minHeight = 0
                minimumHeight = ui.dp(34)
                maxLines = 1
                setPadding(ui.dp(3), ui.dp(2), ui.dp(3), ui.dp(2))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    if (code == -1) {
                        val cur = if (salPaydayDay in 1..31) salPaydayDay else ShiftAllowanceHelper.DEFAULT_PAYDAY_DAY
                        SalarySettingsSheet.showCustomPaydayDayDialog(context, cur) { picked ->
                            salPaydayDay = picked
                            refreshSalPaydayChips()
                        }
                    } else {
                        salPaydayDay = code
                        refreshSalPaydayChips()
                    }
                }
            }
            salPaydayBtns.add(code to b)
            salPaydayRow.addView(
                b,
                LinearLayout.LayoutParams(0, ui.dp(34), 1f).apply {
                    if (idx < salPaydayCodes.lastIndex) marginEnd = ui.dp(5)
                }
            )
        }
        salPaydaySection.addView(salPaydayRow)
        salPaydaySection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.payday_onb_hint)
                setTextColor(ui.mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(ui.dp(2), ui.dp(2), 0, ui.dp(2))
            }
        )
        refreshSalPaydayChips()
        salaryFieldsContainer.addView(salPaydaySection)

        // Tarkemmat asetukset (jakaja, lomaraha, sivukulut & AY-/kassamaksu) avattavan rivin taakse
        var salAdvancedExpanded = salBonusMode != ShiftAllowanceHelper.HOLIDAY_BONUS_NONE ||
            existingServiceStart != null ||
            initSalUnionVal > 0.0 ||
            (existingRealSalary != null && existingRealSalary.monthlyDivisor != ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR)
        val salAdvancedContainer = ui.createCollapsibleContainer(salAdvancedExpanded)
        salAdvancedContainer.addView(monthlyAdvBox)
        salAdvancedContainer.addView(salStatutoryBox)

        val btnToggleSalAdvanced = TextView(context).apply {
            setTextColor(ui.accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 10f)
            gravity = Gravity.CENTER
            setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
        }
        fun refreshSalAdvToggleLabel() {
            btnToggleSalAdvanced.text = DemoModeHelper.str(
                context,
                if (salAdvancedExpanded) R.string.onb_salary_advanced_hide else R.string.onb_salary_advanced_show
            )
        }
        refreshSalAdvToggleLabel()
        btnToggleSalAdvanced.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            salAdvancedExpanded = !salAdvancedExpanded
            refreshSalAdvToggleLabel()
            ui.animateCollapsibleSection(salAdvancedContainer, salAdvancedExpanded)
        }
        salaryFieldsContainer.addView(
            btnToggleSalAdvanced,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
                bottomMargin = ui.dp(4)
            }
        )
        salaryFieldsContainer.addView(salAdvancedContainer)
        salaryCard.addView(salaryFieldsContainer)

        fun refreshSalModeUi() {
            val isMonthly = salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            btnSalMonthly.background = if (isMonthly) UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 10f, strokeHex = themeInfoBd) else UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 10f)
            btnSalMonthly.setTextColor(if (isMonthly) infoFgColor else ui.secondaryTextColor)
            btnSalHourly.background = if (!isMonthly) UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 10f, strokeHex = themeInfoBd) else UiStyleHelper.rippleHairlineBg(context, ui.themeBtnHex, 10f)
            btnSalHourly.setTextColor(if (!isMonthly) infoFgColor else ui.secondaryTextColor)
            editSalAmount.hint = if (isMonthly) "2850" else "17${ShiftDomainUtils.decimalSeparator(en)}50"
            val nextSalMonthlyVis = if (isMonthly) View.VISIBLE else View.GONE
            if (monthlyOnlyBox.visibility != nextSalMonthlyVis || monthlyAdvBox.visibility != nextSalMonthlyVis) {
                UiStyleHelper.beginSmoothLayoutTransition(salaryFieldsContainer, 160L)
            }
            monthlyOnlyBox.visibility = nextSalMonthlyVis
            monthlyAdvBox.visibility = nextSalMonthlyVis
            refreshSalExpUiRef?.invoke()
            refreshSalaryPreviews()
        }
        btnSalMonthly.setOnClickListener { UiStyleHelper.performTickHaptic(it); salMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY; refreshSalModeUi() }
        btnSalHourly.setOnClickListener { UiStyleHelper.performTickHaptic(it); salMode = ShiftAllowanceHelper.SALARY_MODE_HOURLY; refreshSalModeUi() }
        editSalAmount.doAfterTextChanged {
            refreshSalaryPreviews()
            refreshSalExpUiRef?.invoke()
        }
        salDivSummaryRow.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            salDivExpanded = !salDivExpanded
            UiStyleHelper.beginSmoothLayoutTransition(monthlyAdvBox, 150L)
            salDivEditBox.visibility = if (salDivExpanded) View.VISIBLE else View.GONE
            refreshSalaryPreviews()
            refreshSalExpUiRef?.invoke()
        }
        editSalDivisor.doAfterTextChanged {
            refreshSalaryPreviews()
            refreshSalExpUiRef?.invoke()
        }
        refreshWpChips()
        refreshBonusMonthChips()
        refreshSalModeUi()

        // =====================================================================
        // VAIHE 6: YHTEENVETO JA OHJEISTUS ASETUSTEN LÖYTÄMISEEN
        // =====================================================================
        val step6 = makeStepContainer()
        val readyBanner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, themePosBg, 14f, themePosBd)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        }
        readyBanner.addView(
            TextView(context).apply {
                text = "✓"
                setTextColor(posFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, ui.dp(12), 0)
            }
        )
        val readyCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        readyCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_step6_title)
                setTextColor(posFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        readyCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.onb_step6_sub)
                setTextColor(ui.secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, ui.dp(2), 0, 0)
            }
        )
        readyBanner.addView(readyCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        step6.addView(
            readyBanner,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(12)
            }
        )

        val summaryCard = ui.createSectionCard(step6, DemoModeHelper.str(context, R.string.onb_summary_card_title))
        val summaryListHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        summaryCard.addView(summaryListHost)

        val guideCard = ui.createSectionCard(step6, DemoModeHelper.str(context, R.string.onb_guide_card_title))
        fun addGuideItem(iconRes: Int, titleRes: Int, bodyRes: Int) {
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, ui.dp(5), 0, ui.dp(6))
            }
            val iconWrap = FrameLayout(context).apply {
                background = UiStyleHelper.hairlineBg(context, themeInfoBg, 10f, themeInfoBd)
                setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7))
            }
            iconWrap.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, themeInfoFg, 18))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                FrameLayout.LayoutParams(ui.dp(18), ui.dp(18))
            )
            r.addView(
                iconWrap,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ui.dp(12)
                    topMargin = ui.dp(2)
                }
            )
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, titleRes)
                    setTextColor(ui.primaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                }
            )
            col.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, bodyRes)
                    setTextColor(ui.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setLineSpacing(0f, 1.25f)
                    setPadding(0, ui.dp(2), 0, 0)
                }
            )
            r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            guideCard.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        addGuideItem(R.drawable.ic_menu, R.string.onb_guide_1_title, R.string.onb_guide_1_body)
        addGuideItem(R.drawable.ic_nav_shifts, R.string.onb_guide_2_title, R.string.onb_guide_2_body)
        addGuideItem(R.drawable.ic_refresh, R.string.onb_guide_3_title, R.string.onb_guide_3_body)

        fun populateFinishSummary() {
            summaryListHost.removeAllViews()
            fun addSummaryRow(label: String, value: String, positive: Boolean) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, ui.dp(4), 0, ui.dp(4))
                }
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(ui.secondaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) }
                )
                r.addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(if (positive) posFgColor else ui.mutedTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                summaryListHost.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            val connVal = if (credentialsSavedReal) {
                val orgShow = editOrg.text.toString().trim().ifEmpty { prefs.getString(PrefKeys.ORG_RAW_INPUT, "").orEmpty() }
                if (existingSavedUser.isNotEmpty()) "$orgShow • $existingSavedUser" else orgShow
            } else {
                DemoModeHelper.str(context, R.string.settings_org_preview_demo)
            }
            addSummaryRow(DemoModeHelper.str(context, R.string.onb_sum_conn), connVal, credentialsSavedReal)

            val histVal = when {
                !credentialsSavedReal -> DemoModeHelper.str(context, R.string.onb_sum_off)
                ShiftSyncCoordinator.isPastHistoryFetchRunning() || pastFetchStartedInWizard ->
                    DemoModeHelper.str(context, R.string.onb_sum_hist_running)
                else -> DemoModeHelper.str(context, R.string.onb_sum_off)
            }
            addSummaryRow(
                DemoModeHelper.str(context, R.string.onb_sum_history),
                histVal,
                credentialsSavedReal && (ShiftSyncCoordinator.isPastHistoryFetchRunning() || pastFetchStartedInWizard)
            )

            val calVal = if (switchSyncCal.isChecked) {
                selectedCalendarOpt?.name ?: DemoModeHelper.str(context, R.string.onb_sum_on)
            } else {
                DemoModeHelper.str(context, R.string.onb_sum_off)
            }
            addSummaryRow(DemoModeHelper.str(context, R.string.onb_sum_calendar), calVal, switchSyncCal.isChecked)

            val notifEnabledCount = listOf(
                switchReminders.isChecked,
                switchGuard.isChecked,
                switchTrackReqs.isChecked,
                switchNotifyChanges.isChecked
            ).count { it }
            val notifVal = if (notifEnabledCount > 0) {
                DemoModeHelper.str(context, R.string.onb_sum_notifs_count, notifEnabledCount)
            } else {
                DemoModeHelper.str(context, R.string.onb_sum_off)
            }
            addSummaryRow(DemoModeHelper.str(context, R.string.onb_sum_notifs), notifVal, notifEnabledCount > 0)

            val parsedSalAmt = ShiftDomainUtils.parsePositiveDecimal(editSalAmount.text?.toString())
            val salActive = switchSalaryOn.isChecked && parsedSalAmt != null
            val salVal = if (salActive && parsedSalAmt != null) {
                val salParts = ArrayList<String>(3)
                if (salMode == ShiftAllowanceHelper.SALARY_MODE_HOURLY) {
                    salParts.add("${ShiftAllowanceHelper.formatEuros(parsedSalAmt, en)}/h")
                } else {
                    salParts.add("${ShiftAllowanceHelper.formatEuros(parsedSalAmt, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}")
                    if (salWorkPct < 100) salParts.add("$salWorkPct %")
                    val (_, sumExpPct) = resolveSalExpState()
                    if (!salPrivateSector && salAutoExpBonus && sumExpPct > 0.0) {
                        salParts.add("+${Math.round(sumExpPct)} %")
                    }
                }
                val parsedTaxSummary = ShiftDomainUtils.parsePositiveDecimal(editSalTaxPct.text?.toString())
                    ?.takeIf { it <= ShiftAllowanceHelper.MAX_TAX_PERCENT }
                if (parsedTaxSummary != null) {
                    val tStr = ShiftDomainUtils.formatDecimal(parsedTaxSummary, en, 1)
                    salParts.add(DemoModeHelper.str(context, R.string.salary_tax_summary_tag, tStr))
                    val isFixedSum = salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
                    val maxSumUnion = if (isFixedSum) ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS else ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
                    val parsedUnionSummary = editSalUnionPct.text?.toString().orEmpty().trim()
                        .replace(",", ".")
                        .toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it > 0.0 && it <= maxSumUnion }
                    if (parsedUnionSummary != null) {
                        if (isFixedSum) {
                            val uStr = "${ShiftAllowanceHelper.formatEuros(parsedUnionSummary, en)}/${DemoModeHelper.str(context, R.string.unit_month_short)}"
                            salParts.add(DemoModeHelper.str(context, R.string.salary_union_summary_fixed_tag, uStr))
                        } else {
                            val uStr = ShiftDomainUtils.formatDecimal(parsedUnionSummary, en, 1)
                            salParts.add(DemoModeHelper.str(context, R.string.salary_union_summary_tag, uStr))
                        }
                    }
                }
                if (salPaydayDay > ShiftAllowanceHelper.PAYDAY_OFF) {
                    salParts.add(ShiftAllowanceHelper.formatPaydayDayLabel(context, salPaydayDay))
                }
                salParts.joinToString(" • ")
            } else {
                DemoModeHelper.str(context, R.string.salary_settings_status_off)
            }
            addSummaryRow(DemoModeHelper.str(context, R.string.onb_sum_salary), salVal, salActive)
        }

        val stepViews = listOf(step0, step1, step2, step3, step4, step5, step6)
        stepViews.forEach { v ->
            stepHost.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }

        // =====================================================================
        // VAIHEEN VAIHTO & TALLENNUSLOGIIKKA
        // =====================================================================
        fun updateHistoryStepState() {
            if (credentialsSavedReal) {
                histNoCredsCard.visibility = View.GONE
                histOptionsCard.visibility = View.VISIBLE
            } else {
                histNoCredsCard.visibility = View.VISIBLE
                histOptionsCard.visibility = View.GONE
            }
        }

        val activeSteps = if (restoredFromBackup) {
            listOf(STEP_AUTH, STEP_CALENDAR, STEP_NOTIFS, STEP_FINISH)
        } else {
            listOf(STEP_AUTH, STEP_HISTORY, STEP_CALENDAR, STEP_NOTIFS, STEP_SALARY, STEP_FINISH)
        }
        fun nextActiveStep(fromStep: Int): Int {
            val idx = activeSteps.indexOf(fromStep)
            return if (idx in 0 until activeSteps.lastIndex) activeSteps[idx + 1] else STEP_FINISH
        }
        fun prevActiveStep(fromStep: Int): Int {
            val idx = activeSteps.indexOf(fromStep)
            return when {
                idx > 0 -> activeSteps[idx - 1]
                restoredFromBackup -> STEP_AUTH
                else -> STEP_WELCOME
            }
        }

        fun updateProgressBar(step: Int) {
            if (step <= STEP_WELCOME) {
                headerBar.visibility = View.GONE
                footerDivider.visibility = View.GONE
                footerBar.visibility = View.GONE
                return
            }
            headerBar.visibility = View.VISIBLE
            footerDivider.visibility = View.VISIBLE
            footerBar.visibility = View.VISIBLE
            val displayStep = (activeSteps.indexOf(step).takeIf { it >= 0 }?.plus(1)) ?: step
            val displayTotal = activeSteps.size.coerceAtLeast(1)
            tvStepCounter.text = DemoModeHelper.str(context, R.string.onb_step_progress, displayStep, displayTotal)
            btnHeaderSkip.visibility = if (step != STEP_FINISH) View.VISIBLE else View.GONE
            btnBack.visibility = if (restoredFromBackup && step == STEP_AUTH) View.INVISIBLE else View.VISIBLE
            btnNext.text = when (step) {
                STEP_FINISH -> DemoModeHelper.str(context, R.string.onb_btn_open_app)
                STEP_HISTORY -> if (credentialsSavedReal && selectedHistChoice != HIST_CHOICE_SKIP) {
                    DemoModeHelper.str(context, R.string.onb_btn_start_fetch_and_next)
                } else {
                    DemoModeHelper.str(context, R.string.onb_btn_next)
                }
                else -> DemoModeHelper.str(context, R.string.onb_btn_next)
            }
            progressTrack.post {
                val trackW = progressTrack.width
                if (trackW <= 0) return@post
                val minFillW = minOf(ui.dp(12), trackW)
                val targetW = (trackW * (displayStep.toFloat() / displayTotal.toFloat())).toInt().coerceIn(minFillW, trackW)
                val lp = progressFill.layoutParams
                if (lp != null) {
                    lp.width = targetW
                    progressFill.layoutParams = lp
                }
            }
        }

        histRows.forEach { (choiceId, row, _) ->
            row.setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedHistChoice = choiceId
                refreshHistChoiceStyles()
                if (choiceId == HIST_CHOICE_CUSTOM) {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) {
                        return@setOnClickListener
                    }
                    UiStyleHelper.createDatePickerDialog(
                        context,
                        UiStyleHelper.pickerDialogTheme(context),
                        { _, y, m, d ->
                            customPastDate = LocalDate.of(y, m + 1, d)
                            tvCustomDateSub.text = DemoModeHelper.str(
                                context,
                                R.string.onb_hist_opt_from_date,
                                customPastDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                            )
                        },
                        customPastDate.year,
                        customPastDate.monthValue - 1,
                        customPastDate.dayOfMonth
                    ).apply {
                        datePicker.minDate = ShiftSyncCoordinator.MIN_PAST_FETCH_DATE
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli()
                        datePicker.maxDate = System.currentTimeMillis()
                    }.show()
                }
                if (currentStep == STEP_HISTORY) {
                    updateProgressBar(STEP_HISTORY)
                }
            }
        }

        goToStep = { targetStep, direction ->
            hideSoftKeyboard()
            val clamped = targetStep.coerceIn(STEP_WELCOME, STEP_FINISH)
            if (clamped != STEP_AUTH) {
                testCredsJob?.cancel()
                testCredsJob = null
                btnNext.isEnabled = true
            }
            currentStep = clamped
            if (clamped == STEP_HISTORY) updateHistoryStepState()
            if (clamped == STEP_CALENDAR) {
                reloadWritableCalendars()
                reloadHomeUnitSuggestions()
                triggerHomeUnitPrefetch()
            }
            if (clamped == STEP_NOTIFS) refreshNotifPermCard()
            if (clamped == STEP_FINISH) populateFinishSummary()

            val animOn = UiStyleHelper.areAnimationsEnabled(context)
            stepViews.forEachIndexed { idx, v ->
                v.animate().cancel()
                if (idx == clamped) {
                    v.visibility = View.VISIBLE
                    if (direction != 0 && animOn) {
                        v.translationX = ui.dp(28).toFloat() * direction
                        v.alpha = 0.25f
                        v.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(170L)
                            .start()
                    } else {
                        v.translationX = 0f
                        v.alpha = 1f
                    }
                } else {
                    v.visibility = View.GONE
                    v.translationX = 0f
                    v.alpha = 1f
                }
            }
            updateProgressBar(clamped)
            scrollView.scrollTo(0, 0)
        }

        fun commitAllSettingsAndFinish() {
            val appCtx = context.applicationContext
            prefs.edit()
                .putBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, switchSyncCal.isChecked)
                .putBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, switchConflictCheck.isChecked)
                .putString(PrefKeys.CALENDAR_USER_TAG, editUserTag.text.toString().trim())
                .putBoolean(PrefKeys.SHOW_SHIFT_PERIODS, switchPeriods.isChecked)
                .putBoolean(PeriodBalanceManager.PREF_ENABLED, switchPeriodBalance.isChecked)
                .putBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, switchHolidays.isChecked)
                .putBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, switchReminders.isChecked)
                .putInt(PrefKeys.REMINDER_MINUTES, remPicker.getValue())
                .putBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, switchGuard.isChecked)
                .putInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, guardPicker.getValue())
                .putBoolean(PrefKeys.TRACK_REQUESTS, switchTrackReqs.isChecked)
                .putBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, switchNotifyChanges.isChecked)
                .also { ed ->
                    selectedCalendarOpt?.let { ed.putLong(PrefKeys.CALENDAR_ID, it.id) }
                }
                .putBoolean(PrefKeys.ONBOARDING_COMPLETED, true)
                .apply()

            DemoModeHelper.saveHighlightOtherLocationSetting(
                appCtx,
                switchHighlightOther.isChecked,
                editHomeUnit.text.toString().trim()
            )

            if (restoredFromBackup) {
                // Varmuuskopiosta palautetut palkka- ja lisäasetukset säilytetään koskemattomina
            } else if (switchSalaryOn.isChecked) {
                val parsedAmt = ShiftDomainUtils.parsePositiveDecimal(editSalAmount.text?.toString())
                if (parsedAmt != null) {
                    val div = (editSalDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                        ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
                    val salaryChanged = existingRealSalary == null ||
                        salMode != existingRealSalary.mode ||
                        abs(parsedAmt - existingRealSalary.value) >= 0.005 ||
                        (salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY && div != existingRealSalary.monthlyDivisor)
                    if (salaryChanged) {
                        val existingHist = ShiftAllowanceHelper.getSalaryHistory(appCtx)
                        if (existingHist.size > 1 && existingRealSalary != null) {
                            ShiftAllowanceHelper.upsertSalaryHistoryEntry(
                                context = appCtx,
                                entry = SalaryHistoryEntry(
                                    effectiveFrom = existingRealSalary.effectiveFrom,
                                    mode = salMode,
                                    value = parsedAmt,
                                    monthlyDivisor = div.coerceIn(100, 220)
                                )
                            )
                            ShiftAllowanceHelper.setSalaryEstimatesEnabled(appCtx, true)
                        } else {
                            ShiftAllowanceHelper.saveSalarySettings(
                                context = appCtx,
                                mode = salMode,
                                value = parsedAmt,
                                monthlyDivisor = div,
                                applyToOlder = true
                            )
                        }
                    } else {
                        ShiftAllowanceHelper.setSalaryEstimatesEnabled(appCtx, true)
                    }
                    val targetWorkPct = if (salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                        salWorkPct
                    } else {
                        ShiftAllowanceHelper.DEFAULT_WORK_TIME_PERCENT
                    }
                    if (targetWorkPct != ShiftAllowanceHelper.getDefaultWorkTimePercent(appCtx)) {
                        ShiftAllowanceHelper.saveDefaultWorkTimePercent(appCtx, targetWorkPct)
                    }
                    if (salMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                        val (targetSvcStart, targetExpPct) = resolveSalExpState()
                        val targetAutoExp = !salPrivateSector && targetSvcStart != null && salAutoExpBonus && targetExpPct > 0.0
                        if (salExpYearsModified || salAutoExpTouched || (salPrivateSector && existingAutoExp)) {
                            ShiftAllowanceHelper.saveServiceSettings(
                                context = appCtx,
                                serviceStartDate = targetSvcStart,
                                autoExperienceBonus = targetAutoExp
                            )
                        }
                        val targetBonusMode = when {
                            salPrivateSector -> ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50
                            targetSvcStart != null -> ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO
                            !salExpYearsModified && !salPrivateTouched -> initLegacyBonusMode
                            else -> ShiftAllowanceHelper.HOLIDAY_BONUS_NONE
                        }
                        ShiftAllowanceHelper.saveHolidayBonusMode(appCtx, targetBonusMode)
                    } else {
                        ShiftAllowanceHelper.saveHolidayBonusMode(appCtx, ShiftAllowanceHelper.HOLIDAY_BONUS_NONE)
                    }
                    ShiftAllowanceHelper.saveHolidayBonusMonth(appCtx, salBonusMonth)
                    val curPaydayDay = ShiftAllowanceHelper.getPaydayDay(appCtx)
                    val curPayoutRule = ShiftAllowanceHelper.getPayoutRule(appCtx)
                    if (salPaydayDay != curPaydayDay || initSalPayoutRule != curPayoutRule) {
                        ShiftAllowanceHelper.savePaydaySettings(appCtx, salPaydayDay, initSalPayoutRule)
                    }
                    val rawSalTax = editSalTaxPct.text?.toString().orEmpty().trim()
                    val parsedSalTax = if (rawSalTax.isEmpty()) {
                        null
                    } else {
                        ShiftDomainUtils.parsePositiveDecimal(rawSalTax)
                            ?.takeIf { it <= ShiftAllowanceHelper.MAX_TAX_PERCENT }
                    }
                    val parsedSalStat = editSalStatutoryPct.text?.toString().orEmpty().trim()
                        .replace(",", ".")
                        .toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.coerceIn(0.0, ShiftAllowanceHelper.MAX_STATUTORY_DEDUCTIONS_PERCENT)
                        ?: ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT
                    val maxSaveUnion = if (salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED) {
                        ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS
                    } else {
                        ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
                    }
                    val parsedSalUnion = if (parsedSalTax == null) {
                        0.0
                    } else {
                        editSalUnionPct.text?.toString().orEmpty().trim()
                            .replace(",", ".")
                            .toDoubleOrNull()
                            ?.takeIf { it.isFinite() && it > 0.0 && it <= maxSaveUnion }
                            ?: 0.0
                    }
                    val curTax = ShiftAllowanceHelper.getTaxPercent(appCtx)
                    val curIncStat = ShiftAllowanceHelper.isIncludeStatutoryDeductions(appCtx)
                    val curStat = ShiftAllowanceHelper.getStatutoryDeductionsPercent(appCtx)
                    val curUnion = ShiftAllowanceHelper.getUnionFeeRawValue(appCtx)
                    val curUnionMode = ShiftAllowanceHelper.getUnionFeeMode(appCtx)
                    val taxChanged = ((parsedSalTax == null) != (curTax == null)) ||
                        (parsedSalTax != null && curTax != null && abs(parsedSalTax - curTax) >= 0.005) ||
                        salIncludeStatutory != curIncStat ||
                        abs(parsedSalStat - curStat) >= 0.005 ||
                        abs(parsedSalUnion - curUnion) >= 0.005 ||
                        salUnionMode != curUnionMode
                    if (taxChanged) {
                        val todayYr = LocalDate.now().year
                        val curYrTaxEntries = ShiftAllowanceHelper.getTaxHistory(appCtx)
                            .filter { e -> e.effectiveFrom.year == todayYr }
                        val keepFrom = if (curYrTaxEntries.isNotEmpty()) {
                            curYrTaxEntries.last().effectiveFrom
                        } else {
                            LocalDate.of(todayYr, 1, 1)
                        }
                        val replaceYr = curYrTaxEntries.size <= 1
                        ShiftAllowanceHelper.saveTaxSettings(
                            context = appCtx,
                            taxPercent = parsedSalTax,
                            includeStatutory = salIncludeStatutory,
                            statutoryPercent = parsedSalStat,
                            unionFeePercent = parsedSalUnion,
                            unionFeeMode = salUnionMode,
                            effectiveFrom = keepFrom,
                            replaceYear = replaceYr
                        )
                    }
                } else {
                    ShiftAllowanceHelper.setSalaryEstimatesEnabled(appCtx, false)
                }
            } else {
                ShiftAllowanceHelper.setSalaryEstimatesEnabled(appCtx, false)
            }

            DemoModeHelper.markDemoWelcomeDismissed(appCtx)

            if (credentialsSavedReal &&
                !ShiftSyncCoordinator.isPastHistoryFetchRunning() &&
                demoExitCleanupInFlight &&
                pendingAfterDemoExit == null
            ) {
                pendingAfterDemoExit = {
                    if (!ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                        ShiftReminderReceiver.triggerImmediateSync(appCtx)
                    }
                }
            }

            AppCoroutines.launchIo {
                if (switchConflictCheck.isChecked &&
                    CalendarSyncHelper.getConflictCalendarIds(appCtx).isEmpty() &&
                    ContextCompat.checkSelfPermission(appCtx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                ) {
                    val readable = SettingsSystemHelper.getReadableCalendars(appCtx)
                    if (readable.isNotEmpty()) {
                        val targetId = selectedCalendarOpt?.id ?: prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                        val fallback = readable.firstOrNull { it.id == targetId } ?: readable.first()
                        CalendarSyncHelper.saveConflictCalendarIds(appCtx, setOf(fallback.id))
                    }
                }
                ShiftNotificationHelper.refreshChannelNames(appCtx)
                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx, forceReplace = true)
                if (credentialsSavedReal && !demoExitCleanupInFlight) {
                    if (ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                        ShiftSyncCoordinator.requestSyncAfterPastFetch(appCtx)
                    } else {
                        ShiftReminderReceiver.triggerImmediateSync(appCtx)
                    }
                }
                ShiftWidgetProvider.updateAllWidgets(appCtx)
                QuickStampTileService.requestTileUpdate(appCtx)
            }

            hideSoftKeyboard()
            completedWizard = true
            isDialogDismissed = true
            dialog.dismiss()
            onFinished(credentialsSavedReal)
        }

        btnBack.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            if (currentStep > STEP_WELCOME && !(restoredFromBackup && currentStep == STEP_AUTH)) {
                goToStep(prevActiveStep(currentStep), -1)
            }
        }

        btnHeaderSkip.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            if (currentStep < STEP_FINISH) {
                goToStep(nextActiveStep(currentStep), +1)
            }
        }

        btnNext.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            when (currentStep) {
                STEP_AUTH -> {
                    hideSoftKeyboard()
                    val rawOrg = editOrg.text.toString().trim()
                    val normUrl = UrlNormalizer.normalizeOrgUrl(rawOrg)
                    val user = editUser.text.toString().trim()
                    val typedPass = editPass.text.toString()
                    val effectivePass = if (typedPass.isNotEmpty()) typedPass else existingSavedPass
                    val hasAnyInput = rawOrg.isNotEmpty() || user.isNotEmpty() || typedPass.isNotEmpty()
                    if (!hasAnyInput) {
                        goToStep(nextActiveStep(STEP_AUTH), +1)
                        return@setOnClickListener
                    }
                    if (normUrl.isEmpty() || UrlNormalizer.isDemoInput(rawOrg)) {
                        tvTestStatus.visibility = View.VISIBLE
                        tvTestStatus.setTextColor(ui.negTextColor)
                        tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_ced5f25c)
                        return@setOnClickListener
                    }
                    if (user.isEmpty() || effectivePass.isEmpty()) {
                        tvTestStatus.visibility = View.VISIBLE
                        tvTestStatus.setTextColor(ui.negTextColor)
                        tvTestStatus.text = DemoModeHelper.str(context, R.string.onb_auth_incomplete_warn)
                        return@setOnClickListener
                    }
                    val authTriple = Triple(normUrl, user, effectivePass)
                    if (credentialsSavedReal && lastVerifiedAuthTriple == authTriple) {
                        if (restoredFromBackup) triggerRequestsPrefetch()
                        goToStep(nextActiveStep(STEP_AUTH), +1)
                        return@setOnClickListener
                    }
                    btnNext.isEnabled = false
                    btnNext.text = DemoModeHelper.str(context, R.string.onb_btn_testing)
                    tvTestStatus.visibility = View.VISIBLE
                    tvTestStatus.setTextColor(ui.accentColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.auth_testing_url, normUrl)
                    testCredsJob?.cancel()
                    testCredsJob = SettingsSystemHelper.testCredentialsAsync(context, normUrl, user, effectivePass) { success, msg ->
                        if (isDialogDismissed) return@testCredentialsAsync
                        btnNext.isEnabled = true
                        btnNext.text = DemoModeHelper.str(context, R.string.onb_btn_next)
                        tvTestStatus.visibility = View.VISIBLE
                        tvTestStatus.setTextColor(if (success) ui.posTextColor else ui.negTextColor)
                        tvTestStatus.text = msg
                        if (success) {
                            lastVerifiedAuthTriple = authTriple
                            persistCredentialsNow()
                            if (currentStep == STEP_AUTH) {
                                if (restoredFromBackup) triggerRequestsPrefetch()
                                goToStep(nextActiveStep(STEP_AUTH), +1)
                            }
                        }
                    }
                }
                STEP_HISTORY -> {
                    if (selectedHistChoice == HIST_CHOICE_SKIP) {
                        triggerRequestsPrefetch()
                    } else {
                        triggerBackgroundHistoryFetchIfChosen()
                    }
                    goToStep(STEP_CALENDAR, +1)
                }
                STEP_SALARY -> {
                    if (switchSalaryOn.isChecked) {
                        val rawAmt = editSalAmount.text?.toString().orEmpty().trim()
                        if (rawAmt.isNotEmpty() && ShiftDomainUtils.parsePositiveDecimal(rawAmt) == null) {
                            Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_salary_invalid), Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        val rawTax = editSalTaxPct.text?.toString().orEmpty().trim()
                        if (rawTax.isNotEmpty()) {
                            val parsedTax = ShiftDomainUtils.parsePositiveDecimal(rawTax)
                            if (parsedTax == null || parsedTax > ShiftAllowanceHelper.MAX_TAX_PERCENT) {
                                Toast.makeText(context, DemoModeHelper.str(context, R.string.salary_tax_invalid), Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            val rawUnion = editSalUnionPct.text?.toString().orEmpty().trim()
                            if (rawUnion.isNotEmpty()) {
                                val isFixedCheck = salUnionMode == ShiftAllowanceHelper.UNION_FEE_MODE_FIXED
                                val maxCheck = if (isFixedCheck) ShiftAllowanceHelper.MAX_UNION_FEE_FIXED_EUROS else ShiftAllowanceHelper.MAX_UNION_FEE_PERCENT
                                val u = rawUnion.replace(",", ".").toDoubleOrNull()
                                if (u == null || !u.isFinite() || u < 0.0 || u > maxCheck) {
                                    Toast.makeText(
                                        context,
                                        DemoModeHelper.str(
                                            context,
                                            if (isFixedCheck) R.string.salary_union_fixed_invalid else R.string.salary_union_invalid
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@setOnClickListener
                                }
                            }
                        }
                    }
                    goToStep(STEP_FINISH, +1)
                }
                STEP_FINISH -> {
                    commitAllSettingsAndFinish()
                }
                else -> {
                    goToStep(currentStep + 1, +1)
                }
            }
        }

        val pastListener: (ShiftSyncCoordinator.PastFetchUiState) -> Unit = { st ->
            tvWizardPastStatus.post {
                if (isDialogDismissed) return@post
                when (st.status) {
                    ShiftSyncCoordinator.PastFetchStatus.RUNNING -> {
                        tvWizardPastStatus.visibility = View.VISIBLE
                        tvWizardPastStatus.setTextColor(ui.accentColor)
                        tvWizardPastStatus.text = when {
                            st.phaseComments -> DemoModeHelper.str(context, R.string.past_fetch_progress_comments)
                            st.isFullHistoryScan -> DemoModeHelper.str(context, R.string.past_fetch_progress_months_open, st.done)
                            else -> DemoModeHelper.str(context, R.string.past_fetch_progress_months, st.done, st.total)
                        }
                        if (st.done >= 1 && lastLoadedHomeUnits.isEmpty()) {
                            reloadHomeUnitSuggestions()
                        }
                    }
                    ShiftSyncCoordinator.PastFetchStatus.DONE -> {
                        tvWizardPastStatus.visibility = View.VISIBLE
                        tvWizardPastStatus.setTextColor(posFgColor)
                        tvWizardPastStatus.text = if (st.stoppedEarlyEmpty) {
                            DemoModeHelper.str(context, R.string.past_fetch_done_no_older, st.done)
                        } else {
                            DemoModeHelper.str(context, R.string.past_fetch_done, st.done, st.total)
                        }
                        reloadHomeUnitSuggestions()
                    }
                    else -> {
                        tvWizardPastStatus.visibility = View.GONE
                    }
                }
                if (currentStep == STEP_FINISH) {
                    populateFinishSummary()
                }
            }
        }
        ShiftSyncCoordinator.addPastFetchListener(pastListener)

        dialogScope.launch {
            val (u, p) = withContext(Dispatchers.IO) {
                val appCtx = context.applicationContext
                (SecureCredentialManager.getUsername(appCtx).orEmpty()) to
                    (SecureCredentialManager.getPassword(appCtx).orEmpty())
            }
            if (isDialogDismissed) return@launch
            existingSavedUser = u
            existingSavedPass = p
            if (editUser.text.isNullOrEmpty() && u.isNotEmpty() && !u.equals("demo", ignoreCase = true)) {
                editUser.setText(u)
            }
            if (p.isNotEmpty() && !u.equals("demo", ignoreCase = true)) {
                editPass.hint = DemoModeHelper.str(context, R.string.ui_d8d8e64d)
                val savedUrl = UrlNormalizer.getSavedBaseUrl(context)
                if (credentialsSavedReal && savedUrl.isNotEmpty() && u.isNotEmpty()) {
                    lastVerifiedAuthTriple = Triple(savedUrl, u, p)
                    lastSavedAuthTriple = Triple(savedUrl, u, p)
                }
            }
        }

        val headerBaseH = ui.dp(18)
        val headerBaseTop = ui.dp(14)
        val headerBaseBottom = ui.dp(8)
        val footerBaseH = ui.dp(16)
        val footerBaseV = ui.dp(12)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val sysInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysInsets.bottom, imeInsets.bottom)
            headerBar.setPadding(
                headerBaseH + sysInsets.left,
                headerBaseTop + sysInsets.top,
                headerBaseH + sysInsets.right,
                headerBaseBottom
            )
            val stepTop = if (currentStep == STEP_WELCOME) sysInsets.top + ui.dp(14) else ui.dp(8)
            val stepBottom = if (currentStep == STEP_WELCOME) bottomInset + ui.dp(20) else ui.dp(24)
            stepHost.setPadding(ui.dp(18) + sysInsets.left, stepTop, ui.dp(18) + sysInsets.right, stepBottom)
            footerBar.setPadding(
                footerBaseH + sysInsets.left,
                footerBaseV,
                footerBaseH + sysInsets.right,
                footerBaseV + bottomInset
            )
            windowInsets
        }
        dialog.setContentView(rootContainer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(ui.bgColor))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = ui.isLight
                isAppearanceLightNavigationBars = ui.isLight
            }
            if (!skipEnterAnimation && UiStyleHelper.areAnimationsEnabled(context)) {
                setWindowAnimations(R.style.Animation_Vuorovahti_SettingsDialog)
            } else if (skipEnterAnimation) {
                setWindowAnimations(0)
            }
        }

        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus && !isDialogDismissed) {
                if (currentStep == STEP_CALENDAR) reloadWritableCalendars()
                if (currentStep == STEP_NOTIFS) refreshNotifPermCard()
            }
        }
        rootContainer.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        dialog.setCancelable(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (currentStep > STEP_WELCOME) {
                    goToStep(currentStep - 1, -1)
                } else {
                    isDialogDismissed = true
                    dialog.dismiss()
                    onFinished(false)
                }
                true
            } else {
                false
            }
        }

        dialog.setOnDismissListener {
            isDialogDismissed = true
            testCredsJob?.cancel()
            testCredsJob = null
            quickUnitPrefetchJob?.cancel()
            quickUnitPrefetchJob = null
            if (!completedWizard && !credentialsSavedReal) {
                requestsPrefetchJob?.cancel()
                requestsPrefetchJob = null
            }
            ShiftSyncCoordinator.removePastFetchListener(pastListener)
            ui.cancelAllAnimations()
            dialogScope.cancel()
            rootContainer.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
        }

        goToStep(currentStep, 0)
        dialog.show()
        ViewCompat.requestApplyInsets(rootContainer)
        if (onWindowReady != null) {
            rootContainer.post {
                rootContainer.post {
                    onWindowReady.invoke()
                }
            }
        }
    }
}
