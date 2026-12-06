package fi.numeron.vuorovahti

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.transition.Fade
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import android.view.KeyEvent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.text.TextUtils
import kotlinx.coroutines.SupervisorJob
import android.text.Editable
import android.text.TextWatcher
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.app.ActivityCompat

object SettingsDialogHelper {

    private const val PREFS_NAME = "NumeronPrefs"
    const val PRIVACY_POLICY_URL = "https://github.com/okejjjjjj/numeron-vuorovahti/blob/main/privacy.md"


    val SHIFT_COLOR_CHOICES = listOf(
        ShiftColorChoice("Havunvihreä", Color.rgb(22, 101, 74), "Pine Green"),
        ShiftColorChoice("Salvia", Color.rgb(62, 138, 110), "Sage"),
        ShiftColorChoice("Meren sininen", Color.rgb(32, 98, 148), "Marine Blue"),
        ShiftColorChoice("Teräksensininen", Color.rgb(58, 92, 138), "Steel Blue"),
        ShiftColorChoice("Luumu", Color.rgb(106, 58, 128), "Plum"),
        ShiftColorChoice("Kanerva", Color.rgb(138, 78, 124), "Heather"),
        ShiftColorChoice("Kupari", Color.rgb(166, 86, 46), "Copper"),
        ShiftColorChoice("Okra", Color.rgb(168, 124, 38), "Ochre"),
        ShiftColorChoice("Ruosteenpunainen", Color.rgb(156, 58, 58), "Rust Red"),
        ShiftColorChoice("Liuskekivi", Color.rgb(82, 92, 108), "Slate")
    )

    val DEFAULT_MORNING_RGB = Color.rgb(22, 101, 74)
    val DEFAULT_EVENING_RGB = Color.rgb(168, 124, 38)
    val DEFAULT_NIGHT_RGB = Color.rgb(106, 58, 128)

    fun getAvailableCalendars(context: Context): List<CalendarOption> =
        SettingsSystemHelper.getAvailableCalendars(context)

    fun showSettingsDialog(
        context: Context,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit,
        onTestNotification: (Int, Boolean?) -> Unit,
        onSaved: () -> Unit,
        onBulletinsChanged: () -> Unit = {}
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemoActive = DemoModeHelper.isDemoEnabled(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ui = SettingsUiKit(context)
        fun dp(v: Int): Int = ui.dp(v)

        val isLight = ui.isLight
        val themeBgHex = ui.themeBgHex
        val themeCardHex = ui.themeCardHex
        val themeCardAltHex = ui.themeCardAltHex
        val themeBtnHex = ui.themeBtnHex
        val themeBorderHex = ui.themeBorderHex
        val themeTextPrimary = ui.themeTextPrimary
        val themeTextSoft = ui.themeTextSoft
        val themeTextSecondary = ui.themeTextSecondary
        val themeTextMuted = ui.themeTextMuted
        val themeTextHint = ui.themeTextHint
        val themeAccent = ui.themeAccent
        val themePosText = ui.themePosText
        val themeNegText = ui.themeNegText
        val themeWarnIcon = ui.themeWarnIcon
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors
        val (themeNegBg, themeNegBd, themeNegFg) = ui.negativeColors

        val bgColor = ui.bgColor
        val cardColor = ui.cardColor
        val borderColor = ui.borderColor
        val primaryTextColor = ui.primaryTextColor
        val softTextColor = ui.softTextColor
        val secondaryTextColor = ui.secondaryTextColor
        val mutedTextColor = ui.mutedTextColor
        val hintTextColor = ui.hintTextColor
        val accentColor = ui.accentColor
        val posTextColor = ui.posTextColor
        val negTextColor = ui.negTextColor
        val warnIconColor = ui.warnIconColor

        fun makeCardBg(fillHex: String = themeCardHex, strokeHex: String = themeBorderHex, radiusDp: Int = 14): GradientDrawable =
            ui.makeCardBg(fillHex, strokeHex, radiusDp)

        val rootContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }

        // === YLÄPALKKI ===
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardColor)
            setPadding(dp(18), dp(16), dp(16), dp(12))
        }
        val headerTitleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerTitleCol.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.nav_settings)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primaryTextColor)
        })
        headerTitleCol.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_08228954)
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(1), 0, 0)
        })
        headerBar.addView(headerTitleCol)

        var dialogRef: Dialog? = null
        var testCredentialsJob: Job? = null
        var isDialogDismissed = false
        var openConfirmSheetFn: ((String, String, String, String, Boolean, () -> Unit, () -> Unit) -> Unit)? = null



        rootContainer.addView(headerBar)

        // === 4 VÄLILEHDEN SEGMENTTIPALKKI ===
        val tabBarHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cardColor)
            setPadding(dp(12), dp(2), dp(12), dp(10))
        }
        val tabBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
        }
        tabBarHost.addView(tabBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rootContainer.addView(tabBarHost)

        val divider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        // === SISÄLTÖALUE (4 OSION SÄILIÖT + VAAKAPYYHKÄISY) ===
        val contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }

        val hitLoc = IntArray(2)
        fun isInsideHorizontalControl(v: View, rawX: Float, rawY: Float): Boolean {
            if (v.visibility != View.VISIBLE) return false
            v.getLocationOnScreen(hitLoc)
            val left = hitLoc[0].toFloat()
            val top = hitLoc[1].toFloat()
            if (rawX < left || rawX > left + v.width || rawY < top || rawY > top + v.height) {
                return false
            }
            if (v is HorizontalScrollView || v is Switch || (v is EditText && v.hasFocus())) {
                return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (isInsideHorizontalControl(v.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }

        var onTabSwipe: ((Int) -> Boolean)? = null
        val swipeThresholdPx = dp(64)
        val scrollView = object : ScrollView(context) {
            private var swipeDownX = 0f
            private var swipeDownY = 0f
            private var ignoreSwipe = false

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeDownX = ev.x
                        swipeDownY = ev.y
                        ignoreSwipe = isInsideHorizontalControl(contentRoot, ev.rawX, ev.rawY)
                    }
                    MotionEvent.ACTION_UP -> {
                        val shouldCheck = !ignoreSwipe
                        ignoreSwipe = false
                        if (shouldCheck) {
                            val dx = ev.x - swipeDownX
                            val dy = ev.y - swipeDownY
                            if (abs(dx) > swipeThresholdPx && abs(dx) > abs(dy) * 1.8f) {
                                val dir = if (dx < 0f) 1 else -1
                                if (onTabSwipe?.invoke(dir) == true) {
                                    val cancelEv = MotionEvent.obtain(ev)
                                    cancelEv.action = MotionEvent.ACTION_CANCEL
                                    super.dispatchTouchEvent(cancelEv)
                                    cancelEv.recycle()
                                    return true
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        ignoreSwipe = false
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = true
        }
        scrollView.addView(contentRoot)
        rootContainer.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val secConn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val secCal = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secNotif = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secAbout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

        val tabSections = listOf(
            Triple(DemoModeHelper.str(context, R.string.ui_d501ad75), secConn, 0),
            Triple(DemoModeHelper.str(context, R.string.ui_872a78e9), secCal, 1),
            Triple(DemoModeHelper.str(context, R.string.ui_a0ce1545), secNotif, 2),
            Triple(DemoModeHelper.str(context, R.string.ui_7af4ff14), secAbout, 3)
        )
        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            activeTabIdx = idx
            if (slideDirection == 0) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0) {
                        sec.translationX = dp(28).toFloat() * slideDirection
                        sec.alpha = 0.35f
                        sec.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(150L)
                            .start()
                    } else {
                        sec.translationX = 0f
                        sec.alpha = 1f
                    }
                } else {
                    sec.visibility = View.GONE
                    sec.translationX = 0f
                    sec.alpha = 1f
                }
            }
            tabBar.selectIndex(idx, animate = animatePill)
            scrollView.scrollTo(0, 0)
        }

        onTabSwipe = { dir ->
            val nextIdx = (activeTabIdx + dir).coerceIn(0, tabSections.lastIndex)
            if (nextIdx != activeTabIdx) {
                UiStyleHelper.performTickHaptic(tabBar)
                selectSettingsTab(nextIdx, slideDirection = dir, animatePill = true)
                true
            } else {
                false
            }
        }

        tabSections.forEachIndexed { idx, (label, _, _) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (activeTabIdx != idx) {
                        UiStyleHelper.performTickHaptic(it)
                        selectSettingsTab(idx, slideDirection = 0, animatePill = true)
                    }
                }
            }
            tabBar.addSegmentButton(btn, heightDp = 34)
        }

        // Päivitysbanneri ylimmäksi (näkyy välilehdestä riippumatta jos Play-kaupassa on uudempi versio)
        val updateBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = themeWarnBg,
                radiusDp = 14f,
                accentHex = themeWarnIcon,
                strong = true
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        updateBanner.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_6f472e7e)
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(warnIconColor)
        })
        val updateBannerSubTv = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d0ee0e2c)
            textSize = 13f
            setTextColor(Color.parseColor(themeWarnFg))
            setPadding(0, dp(4), 0, dp(8))
        }
        updateBanner.addView(updateBannerSubTv)
        val btnBannerUpdate = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d626165f)
            ui.styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(2)
            setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }
        }
        updateBanner.addView(btnBannerUpdate)
        contentRoot.addView(updateBanner)

        contentRoot.addView(secConn)
        contentRoot.addView(secCal)
        contentRoot.addView(secNotif)
        contentRoot.addView(secAbout)

        val initialSyncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val initialShiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests

        // =====================================================================
        // OSIO 1: YLEISET, YHTEYS & TILA (secConn)
        // =====================================================================
        val themeCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_a877dc2f))
        val initialThemeMode = UiStyleHelper.getThemeMode(context)
        var selectedThemeMode = initialThemeMode
        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_a82be9d0)))
        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (DemoModeHelper.str(context, R.string.ui_c3f4907d)),
            UiStyleHelper.THEME_LIGHT to (DemoModeHelper.str(context, R.string.ui_be48c6d8)),
            UiStyleHelper.THEME_DARK to (DemoModeHelper.str(context, R.string.ui_7a977434)),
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
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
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
            applyTheme(themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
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
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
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

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_454a3710)))
        val savedServerUrlPref = (prefs.getString("server_url", "") ?: "").trim()
        val savedOrgPref = (prefs.getString("org_raw_input", "") ?: "").trim()
            .ifEmpty { savedServerUrlPref }
        val editOrg = EditText(context).apply {
            hint = "demo"
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(editOrg)
        val tvOrgPreview = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(4), dp(4), dp(2))
            visibility = View.GONE
        }
        fun updateOrgPreview() {
            val raw = editOrg.text.toString().trim()
            if (raw.isEmpty()) {
                tvOrgPreview.visibility = View.GONE
            } else if (UrlNormalizer.isDemoInput(raw)) {
                tvOrgPreview.text = "→ ${DemoModeHelper.str(context, R.string.settings_org_preview_demo)}"
                tvOrgPreview.setTextColor(mutedTextColor)
                tvOrgPreview.visibility = View.VISIBLE
            } else {
                val norm = UrlNormalizer.normalizeOrgUrl(raw)
                if (norm.isNotEmpty()) {
                    tvOrgPreview.text = "→ $norm"
                    tvOrgPreview.setTextColor(accentColor)
                    tvOrgPreview.visibility = View.VISIBLE
                } else {
                    tvOrgPreview.visibility = View.GONE
                }
            }
        }
        updateOrgPreview()
        editOrg.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateOrgPreview()
            }
        })
        authCard.addView(tvOrgPreview)

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))
        val editUser = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
        }
        authCard.addView(editUser)

        var asyncInitCompleted = false
        var initialSelectedCalId: Long? = null
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))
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
            setPadding(dp(12), dp(10), dp(46), dp(10))
        }
        val btnTogglePass = ImageButton(context).apply {
            background = UiStyleHelper.rippleTransparentBg(context, 99f)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_visibility, themeTextMuted, 20))
            contentDescription = DemoModeHelper.str(context, R.string.settings_pass_show)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val selStart = editPass.selectionStart.coerceAtLeast(0)
                val selEnd = editPass.selectionEnd.coerceAtLeast(0)
                passwordVisible = !passwordVisible
                editPass.transformationMethod = if (passwordVisible) null else PasswordTransformationMethod.getInstance()
                val iconRes = if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, themeTextMuted, 20))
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
                FrameLayout.LayoutParams(dp(40), dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = dp(4)
                }
            )
        }
        authCard.addView(passWrap)

        val tvTestStatus = TextView(context).apply {
            text = ""
            setTextColor(mutedTextColor)
            textSize = 13f
            setPadding(0, dp(8), 0, dp(2))
        }

        val btnTestCredentials = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_b9bc63ac)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())
                val user = editUser.text.toString().trim()
                val typedPass = editPass.text.toString()
                val pass = if (typedPass.isNotEmpty()) typedPass else existingPassword

                if (normalizedUrl.isEmpty()) {
                    tvTestStatus.setTextColor(negTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_ced5f25c)
                    return@setOnClickListener
                }
                if (user.isEmpty() || pass.isEmpty()) {
                    tvTestStatus.setTextColor(negTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_4d22b341)
                    return@setOnClickListener
                }
                if (DemoModeHelper.isDemoCredentials(editOrg.text.toString(), user, pass)) {
                    tvTestStatus.setTextColor(posTextColor)
                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_c5ed3800)
                    return@setOnClickListener
                }

                isEnabled = false
                tvTestStatus.setTextColor(accentColor)
                tvTestStatus.text = DemoModeHelper.str(context, R.string.auth_testing_url, normalizedUrl)

                testCredentialsJob?.cancel()
                testCredentialsJob = SettingsSystemHelper.testCredentialsAsync(context, normalizedUrl, user, pass) { success, message ->
                    if (isDialogDismissed) return@testCredentialsAsync
                    isEnabled = true
                    tvTestStatus.setTextColor(if (success) posTextColor else negTextColor)
                    tvTestStatus.text = message
                }
            }
        }
        authCard.addView(btnTestCredentials)
        authCard.addView(tvTestStatus)
        authCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_36fc19d3)
            textSize = 11f
            setTextColor(mutedTextColor)
            setPadding(0, dp(8), 0, dp(4))
        })
        authCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_81489e67)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(4), 0, dp(2))
            setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context, en) }
        })

        val btnDeleteAllData = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_3613bee8)
            ui.styleButton(this, themeNegBg, themeNegBd, themeNegFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                openConfirmSheetFn?.invoke(
                    DemoModeHelper.str(context, R.string.ui_a3b7d606),
                    DemoModeHelper.str(context, R.string.ui_faed1df2),
                    DemoModeHelper.str(context, R.string.ui_aa38971c),
                    DemoModeHelper.str(context, R.string.ui_10cb154e),
                    true,
                    {
                        val appCtx = context.applicationContext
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
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = DemoModeHelper.str(
                                        appCtx,
                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local
                                    )
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        DemoModeHelper.str(context, R.string.ui_e707b642),
                                        DemoModeHelper.str(context, R.string.settings_wipe_cal_confirm_msg, futureCount),
                                        DemoModeHelper.str(context, R.string.ui_66f0683e),
                                        DemoModeHelper.str(context, R.string.ui_26417e4f),
                                        true,
                                        {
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
                                        { finishWipe(deletedCalEvents = false) }
                                    )
                                } else {
                                    finishWipe(deletedCalEvents = false)
                                }
                            }
                        }
                    },
                    {}
                )
            }
        }
        authCard.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        val statusCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_bbffaf25))
        val lastSyncMs = prefs.getLong("last_calendar_sync_ms", 0L)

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
                    prefs.getLong("next_calendar_sync_ms", 0L),
                    DemoModeHelper.str(context, R.string.ui_892328a9),
                    en
                )
            }
        )
        if (anyBackgroundEnabled) {
            try {
                val future = WorkManager.getInstance(context).getWorkInfosForUniqueWork("NumeronVuorovahtiSync")
                future.addListener({
                    if (isDialogDismissed) return@addListener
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
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openBatteryOptimizationSettings(context) }

        val bulletinsSettingsCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.bulletins_section_title))
        bulletinsSettingsCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_desc)
                setTextColor(mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(10))
            }
        )
        val btnManageBulletins = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.bulletins_open_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        bulletinsSettingsCard.addView(btnManageBulletins)

        fun updateBulletinsButtonLabel(items: List<BulletinItem>?) {
            val list = items.orEmpty()
            val hidden = NativeBulletinsSheet.countHiddenBulletins(context, list)
            btnManageBulletins.text = when {
                hidden > 0 -> DemoModeHelper.str(context, R.string.bulletins_btn_with_hidden, list.size, hidden)
                list.isNotEmpty() -> DemoModeHelper.str(context, R.string.bulletins_btn_with_count, list.size)
                else -> DemoModeHelper.str(context, R.string.bulletins_open_btn)
            }
        }

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal)
        // =====================================================================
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
        val calChevronDrawable = UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18)
        lateinit var btnCalendarPicker: Button
        fun setCalendarPickerDisplay(opt: CalendarOption?) {
            if (opt != null) {
                btnCalendarPicker.text = opt.toString()
                btnCalendarPicker.setTextColor(primaryTextColor)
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
            setTextColor(mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(8)
            setCompoundDrawables(null, null, calChevronDrawable, null)
            isEnabled = false
            setOnClickListener {
                if (availableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                sheetRoot.addView(TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)
                    setTextColor(accentColor)
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                })
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                for (opt in availableCalendars) {
                    val active = opt.id == selectedCalendarOption?.id
                    val optBtn = Button(context).apply {
                        text = opt.toString()
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setTextColor(if (active) primaryTextColor else secondaryTextColor)
                        textSize = 14f
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = null)
                        }
                        setPadding(dp(14), dp(11), dp(14), dp(11))
                        compoundDrawablePadding = dp(10)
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
                        ).apply { bottomMargin = dp(8) }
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

        fun applyCalendarOptions(cals: List<CalendarOption>) {
            availableCalendars = cals
            val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            btnGrantCalPerm.visibility = if (hasCalPerm) View.GONE else View.VISIBLE
            if (cals.isNotEmpty()) {
                val targetId = selectedCalendarOption?.id ?: prefs.getLong("calendar_id", -1L)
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
                btnCalendarPicker.setTextColor(mutedTextColor)
                btnCalendarPicker.isEnabled = false
            }
        }

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))
        val editUserTag = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f834a166)
            setText(prefs.getString("calendar_user_tag", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            ui.styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)
        val tvUserTagPreview = TextView(context).apply {
            setTextColor(mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(4), dp(4), dp(2))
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
        editUserTag.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUserTagPreview()
            }
        })
        calDetailsContainer.addView(tvUserTagPreview)
        calCard.addView(calDetailsContainer)

        val calActionsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_d3ff0e17))
        val btnSync = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d56c95b7)
            ui.styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")
        }
        calActionsCard.addView(btnSync)

        val btnChanges = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_91c04807)
            ui.styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        calActionsCard.addView(btnChanges)

        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)
        val colorsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_1db049a2))
        val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)
        val localizedColors = SHIFT_COLOR_CHOICES.mapIndexed { idx, c ->
            val locName = colorNames.getOrNull(idx) ?: c.name
            c.copy(name = locName, enName = locName, isEnglish = false)
        }

        val initialMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        val initialEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        val initialNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)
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

        val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)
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
                setPadding(0, 0, 0, dp(8))
            }
            headerRow.addView(origColorsHeader, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val btnResetColors = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_colors_reset)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                setPadding(dp(8), dp(4), dp(6), dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedMorningRgb = DEFAULT_MORNING_RGB
                    selectedEveningRgb = DEFAULT_EVENING_RGB
                    selectedNightRgb = DEFAULT_NIGHT_RGB
                    setMorningDot(DEFAULT_MORNING_RGB)
                    setEveningDot(DEFAULT_EVENING_RGB)
                    setNightDot(DEFAULT_NIGHT_RGB)
                    shiftStylePicker.updatePreviewColor(DEFAULT_MORNING_RGB)
                }
            }
            headerRow.addView(btnResetColors)
            colorsCard.addView(headerRow, 0)
        }

        val displayCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_5715babd))

        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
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
            ui.styleButton(this, themeBtnHex, themeBorderHex, themeTextSecondary)
            (layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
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

        val initialShowHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val switchShowHolidays = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_d0b8aa4d),
            subtitle = DemoModeHelper.str(context, R.string.ui_3dfb1972),
            initialChecked = initialShowHolidays
        )

        val initialShortRest = prefs.getBoolean("show_short_rest_warning", true)
        val switchShortRest = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_66c21b42),
            subtitle = DemoModeHelper.str(context, R.string.ui_ca795625),
            initialChecked = initialShortRest
        )

        val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", false)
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
            setText(prefs.getString("home_unit_name", ""))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            ui.styleEditText(this)
        }
        otherDetailsContainer.addView(editHomeUnit)
        val tvHomeUnitWarn = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_home_unit_missing_warn)
            setTextColor(warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(6), dp(2), dp(2))
        }
        fun updateHomeUnitWarn() {
            val needWarn = editHomeUnit.text.toString().trim().length < 2
            tvHomeUnitWarn.visibility = if (needWarn) View.VISIBLE else View.GONE
        }
        updateHomeUnitWarn()
        editHomeUnit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateHomeUnitWarn()
            }
        })
        otherDetailsContainer.addView(tvHomeUnitWarn)
        val homeUnitChipsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, dp(2))
        }
        homeUnitChipsBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)
                setTextColor(mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), 0, 0, dp(5))
            }
        )
        val homeUnitChipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val homeUnitChipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(homeUnitChipsRow)
        }
        homeUnitChipsBox.addView(homeUnitChipsScroll)
        val homeUnitChipButtons = mutableListOf<Pair<String, Button>>()
        val homeUnitInfoFgColor = Color.parseColor(themeInfoFg)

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
                    UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 99f, strokeHex = themeBorderHex)
                }
                btn.setTextColor(if (active) homeUnitInfoFgColor else secondaryTextColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun populateHomeUnitChips(units: List<String>) {
            homeUnitChipsRow.removeAllViews()
            homeUnitChipButtons.clear()
            if (units.isEmpty()) {
                homeUnitChipsBox.visibility = View.GONE
                return
            }
            for (uName in units) {
                val chipBtn = Button(context).apply {
                    text = uName
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = dp(30)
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
                    ).apply { marginEnd = dp(6) }
                )
            }
            refreshHomeUnitChipsState()
            homeUnitChipsBox.visibility = View.VISIBLE
        }

        editHomeUnit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshHomeUnitChipsState()
            }
        })
        otherDetailsContainer.addView(homeUnitChipsBox)
        displayCard.addView(otherDetailsContainer)

        // =====================================================================
        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif)
        // =====================================================================
        val actionCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9de8ef69))

        val reminderDetailsContainer = ui.createCollapsibleContainer(initialShiftReminders)

        val livePillContainer = if (Build.VERSION.SDK_INT >= 36) {
            ui.createCollapsibleContainer(initialShiftReminders || initialGuardEnabled)
        } else {
            null
        }
        var currentRemindersOn = initialShiftReminders
        var currentGuardOn = initialGuardEnabled
        fun syncLivePillVisibility() {
            livePillContainer?.let { ui.animateCollapsibleSection(it, currentRemindersOn || currentGuardOn) }
        }

        val switchShiftReminders = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_fb1acf52),
            subtitle = DemoModeHelper.str(context, R.string.ui_f92cc78b),
            initialChecked = initialShiftReminders
        ) { enabled ->
            currentRemindersOn = enabled
            ui.animateCollapsibleSection(reminderDetailsContainer, enabled)
            syncLivePillVisibility()
        }

        val reminderSlider = ui.createMinutesSliderControl(
            parent = reminderDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_1ec9e937),
            initialMinutes = prefs.getInt("reminder_minutes", 15).coerceIn(1, 240),
            presets = listOf(5, 10, 15, 30, 45, 60),
            allowCustom = true,
            minVal = 1,
            maxVal = 240
        )
        actionCard.addView(reminderDetailsContainer)

        val guardDetailsContainer = ui.createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_f4190378),
            subtitle = DemoModeHelper.str(context, R.string.ui_e5c4f8d9),
            initialChecked = initialGuardEnabled
        ) { enabled ->
            currentGuardOn = enabled
            ui.animateCollapsibleSection(guardDetailsContainer, enabled)
            syncLivePillVisibility()
        }
        val guardSlider = ui.createMinutesSliderControl(
            parent = guardDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_5e7f8755),
            initialMinutes = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60),
            presets = listOf(5, 10, 15, 20, 30, 45, 60),
            allowCustom = false,
            minVal = 5,
            maxVal = 60
        )
        actionCard.addView(guardDetailsContainer)

        var btnLivePillPermCta: Button? = null
        fun updateLivePillPermCtaVisibility(checked: Boolean) {
            btnLivePillPermCta?.visibility = if (
                Build.VERSION.SDK_INT >= 36 &&
                checked &&
                !ShiftReminderReceiver.canPostPromotedNotifications(context)
            ) View.VISIBLE else View.GONE
        }
        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ) { checked ->
                updateLivePillPermCtaVisibility(checked)
            }.also { sw ->
                val cta = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_live_pill_perm_cta)
                    ui.styleButton(this, themeWarnBg, themeWarnIcon, themeWarnFg)
                    textSize = 12.5f
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        SettingsSystemHelper.openLiveUpdatesSettings(context)
                    }
                }
                btnLivePillPermCta = cta
                livePillContainer.addView(cta)
                updateLivePillPermCtaVisibility(sw.isChecked)
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }

        val switchTrackRequests = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initialTrackRequests
        )

        val btnTestNotif = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_fc160e5e)
            ui.styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)

        val btnTestQuickStamp = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_1b29ad65)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        actionCard.addView(btnTestQuickStamp)

        val notifStatusCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9435060a))
        val lastNotifMs = prefs.getLong("last_reminder_sent_ms", 0L)
        val lastNotifLabel = prefs.getString("last_reminder_sent_label", "") ?: ""
        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)
        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""

        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_69e2f68d),
            SettingsSystemHelper.formatTimestamp(lastNotifMs, DemoModeHelper.str(context, R.string.ui_e7e9b9dc), en),
            if (lastNotifMs > 0L) lastNotifLabel else null
        )
        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_15247d11),
            when {
                !initialShiftReminders -> DemoModeHelper.str(context, R.string.ui_9f86198f)
                nextNotifMs > System.currentTimeMillis() -> SettingsSystemHelper.formatTimestamp(nextNotifMs, "", en)
                else -> DemoModeHelper.str(context, R.string.ui_1a7f80cc)
            },
            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null
        )

        val (exactAlarmValueTv, exactAlarmSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_d2cd119a),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openExactAlarmSettings(context) }

        val (notifPermValueTv, notifPermSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_11273b07),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openNotificationSettings(context) }

        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {
            ui.addStatusRow(
                notifStatusCard,
                DemoModeHelper.str(context, R.string.ui_11fc582a),
                "",
                ""
            ).also {
                notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openLiveUpdatesSettings(context) }
            }
        } else {
            null
        }

        // =====================================================================
        // OSIO 4: TIETOJA & TUKI (secAbout) -> SettingsAboutTabBuilder.kt
        // =====================================================================
        val aboutTab = SettingsAboutTabBuilder.build(context, secAbout, ui, en)
        val billingHelper = aboutTab.billingHelper
        val versionSubTv = aboutTab.versionSubTv
        val btnUpdateApp = aboutTab.btnUpdateApp

        // === ALAPALKKI ===
        val bottomDivider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(bottomDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setBackgroundColor(cardColor)
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }

        val btnCancel = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_10cb154e)
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setTextColor(secondaryTextColor)
            isAllCaps = false
            textSize = 14f
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
        }

        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(26), dp(10), dp(26), dp(10))
            UiStyleHelper.attachPressScale(this)
        }

        footerBar.addView(btnCancel)
        footerBar.addView(btnSave)
        rootContainer.addView(footerBar)

        // Kokoruudun dialogi
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val headerBaseTop = dp(16)
        val headerBaseStart = dp(18)
        val headerBaseEnd = dp(16)
        val headerBaseBottom = dp(12)
        val footerBaseStart = dp(16)
        val footerBaseTop = dp(10)
        val footerBaseEnd = dp(16)
        val footerBaseBottom = dp(12)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val sysInsets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysInsets.bottom, imeInsets.bottom)
            headerBar.setPadding(
                headerBaseStart + sysInsets.left,
                headerBaseTop + sysInsets.top,
                headerBaseEnd + sysInsets.right,
                headerBaseBottom
            )
            footerBar.setPadding(
                footerBaseStart + sysInsets.left,
                footerBaseTop,
                footerBaseEnd + sysInsets.right,
                footerBaseBottom + bottomInset
            )
            windowInsets
        }
        dialog.setContentView(rootContainer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(bgColor))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            run {
                statusBarColor = cardColor
                navigationBarColor = cardColor
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = isLight
                isAppearanceLightNavigationBars = isLight
            }
        }
        dialogRef = dialog

        val initialUserTag = prefs.getString("calendar_user_tag", "").orEmpty().trim()
        val initialHomeUnit = prefs.getString("home_unit_name", "").orEmpty().trim()
        val initialReminderMins = prefs.getInt("reminder_minutes", 15)
        val initialGuardMinutes = prefs.getInt("forgotten_stamp_guard_minutes", 15)
        val initialLivePill = ShiftReminderReceiver.isLivePillEnabled(context)

        fun hasUnsavedChanges(): Boolean {
            val rawOrg = editOrg.text.toString().trim()
            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val userChanged = if (asyncInitCompleted) typedUser != initialUser else typedUser.isNotEmpty()
            val passChanged = typedPass.isNotEmpty()
            val selCal = if (asyncInitCompleted) selectedCalendarOption else null
            val calChanged = initialSelectedCalId != null && selCal != null && selCal.id != initialSelectedCalId
            val remMins = reminderSlider.getValue()
            val grdMins = guardSlider.getValue()

            return rawOrg != savedOrgPref ||
                userChanged ||
                passChanged ||
                selectedThemeMode != initialThemeMode ||
                selectedAppLanguage != initialAppLanguage ||
                switchSyncCalendar.isChecked != initialSyncCalendar ||
                calChanged ||
                editUserTag.text.toString().trim() != initialUserTag ||
                selectedMorningRgb != initialMorningRgb ||
                selectedEveningRgb != initialEveningRgb ||
                selectedNightRgb != initialNightRgb ||
                shiftStylePicker.isTinted() != initialTintedShifts ||
                switchShowShiftPeriods.isChecked != initialShowShiftPeriods ||
                switchPeriodBalance.isChecked != initialPeriodBalance ||
                switchShowHolidays.isChecked != initialShowHolidays ||
                switchShortRest.isChecked != initialShortRest ||
                switchHighlightOther.isChecked != initialHighlightOther ||
                editHomeUnit.text.toString().trim() != initialHomeUnit ||
                switchShiftReminders.isChecked != initialShiftReminders ||
                remMins != initialReminderMins ||
                switchForgottenGuard.isChecked != initialGuardEnabled ||
                grdMins != initialGuardMinutes ||
                switchTrackRequests.isChecked != initialTrackRequests ||
                (switchLivePill != null && switchLivePill.isChecked != initialLivePill)
        }

        var unsavedConfirmShowing = false
        var pendingAfterSaveAction: (() -> Unit)? = null
        var pendingAfterSaveIsManualSync = false
        fun handleRequestClose(
            suppressAutoSyncOnSave: Boolean = false,
            afterClose: (() -> Unit)? = null
        ) {
            if (!hasUnsavedChanges()) {
                dialog.dismiss()
                afterClose?.invoke()
                return
            }
            if (unsavedConfirmShowing) return
            unsavedConfirmShowing = true

            ui.showUnsavedChangesSheet(
                en = en,
                onDiscard = {
                    dialog.dismiss()
                    afterClose?.invoke()
                },
                onSaveNow = {
                    pendingAfterSaveAction = afterClose
                    pendingAfterSaveIsManualSync = suppressAutoSyncOnSave
                    btnSave.performClick()
                },
                onDismiss = { unsavedConfirmShowing = false }
            )
        }

        dialog.setCancelable(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                handleRequestClose()
                true
            } else {
                false
            }
        }

        selectSettingsTab(0, slideDirection = 0, animatePill = false)

        // Ladataan raskas I/O taustasäikeessä (kalenterit, salatut tunnukset, estotila, muutosten määrä)
        val asyncInitJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val loadedData = withContext(Dispatchers.IO) {
                val cals = getAvailableCalendars(context)
                val u = SecureCredentialManager.getUsername(context) ?: ""
                val p = SecureCredentialManager.getPassword(context) ?: ""
                val blocked = !isDemoActive && BackgroundAuthHelper.isCredentialBlocked(context)
                val changesCount = CalendarChangeTracker.getLastChanges(context).size
                val cachedBulletins = if (isDemoActive) {
                    DemoModeHelper.generateDemoBulletins(context)
                } else {
                    NumeronCacheStore.loadCachedBulletins(context).orEmpty()
                }
                arrayOf<Any>(cals, u, p, blocked, changesCount, cachedBulletins)
            }
            if (isDialogDismissed) return@launch

            @Suppress("UNCHECKED_CAST")
            val cals = loadedData[0] as List<CalendarOption>
            val u = loadedData[1] as String
            initialUser = u
            existingPassword = loadedData[2] as String
            wasBlockedOnOpen = loadedData[3] as Boolean
            val pendingChangesCount = loadedData[4] as Int
            asyncInitCompleted = true

            if (editUser.text.isNullOrEmpty() && u.isNotEmpty()) {
                editUser.setText(u)
            }
            if (existingPassword.isNotEmpty()) {
                editPass.hint = DemoModeHelper.str(context, R.string.ui_d8d8e64d)
            }
            if (wasBlockedOnOpen) {
                tvTestStatus.setTextColor(negTextColor)
                tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_c93a358a)
            }
            applyCalendarOptions(cals)
            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
            val suggestedUnits = withContext(Dispatchers.IO) {
                val srcShifts = if (isDemoActive) {
                    DemoModeHelper.generateDemoWorkShifts(context)
                } else {
                    CalendarSyncHelper.loadCachedShifts(context).orEmpty()
                }
                val counts = LinkedHashMap<String, Pair<String, Int>>()
                for (sh in srcShifts) {
                    if (sh.isAllDayLeave || sh.location.isBlank()) continue
                    val clean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                    val norm = ShiftDomainUtils.normalizeUnitToken(clean)
                    if (clean.length < 2 || norm.length < 2) continue
                    val prev = counts[norm]
                    counts[norm] = if (prev == null) clean to 1 else prev.first to (prev.second + 1)
                }
                counts.values
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
                    .map { it.first }
                    .take(8)
            }
            if (!isDialogDismissed) {
                populateHomeUnitChips(suggestedUnits)
            }
            @Suppress("UNCHECKED_CAST")
            val loadedBulletins = loadedData[5] as? List<BulletinItem>
            updateBulletinsButtonLabel(loadedBulletins)
        }

        openConfirmSheetFn = { h, m, posL, negL, danger, onPos, onNeg ->
            ui.showConfirmSheet(h, m, posL, negL, danger, onPos, onNeg)
        }

        btnSync.setOnClickListener {
            handleRequestClose(suppressAutoSyncOnSave = true) { onManualSync() }
        }
        btnManageBulletins.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            NativeBulletinsSheet.showManageBulletinsSheet(
                context = context,
                onBulletinsChanged = {
                    onBulletinsChanged()
                    if (!isDialogDismissed) {
                        val freshCached = if (DemoModeHelper.isDemoEnabled(context)) {
                            DemoModeHelper.generateDemoBulletins(context)
                        } else {
                            NumeronCacheStore.loadCachedBulletins(context)
                        }
                        updateBulletinsButtonLabel(freshCached)
                    }
                }
            )
        }
        btnChanges.setOnClickListener {
            handleRequestClose { onManageChanges() }
        }
        btnTestNotif.setOnClickListener {
            val testMins = reminderSlider.getValue()
            onTestNotification(testMins, switchLivePill?.isChecked)
        }
        var nextPreviewIsEnding = true
        btnTestQuickStamp.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val previewIntent = Intent(context, QuickStampActivity::class.java).apply {
                putExtra("IS_TEST", true)
                putExtra("IS_PREVIEW_OVERLAY", true)
                putExtra("IS_ENDING", nextPreviewIsEnding)
            }
            nextPreviewIsEnding = !nextPreviewIsEnding
            if (context !is Activity) {
                previewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(previewIntent)
        }
        btnCancel.setOnClickListener { handleRequestClose() }

        btnSave.setOnClickListener {
            btnSave.isEnabled = false
            val rawOrg = editOrg.text.toString().trim()
            val normalizedUrl = UrlNormalizer.normalizeOrgUrl(rawOrg)
            val selectedCal = selectedCalendarOption
            val userTag = editUserTag.text.toString().trim()
            val reminderMins = reminderSlider.getValue()

            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()

            val newSyncCalendar = switchSyncCalendar.isChecked
            val newShiftReminders = switchShiftReminders.isChecked
            val newTrackRequests = switchTrackRequests.isChecked
            val newShowShiftPeriods = switchShowShiftPeriods.isChecked
            val newPeriodBalance = switchPeriodBalance.isChecked
            val newShowHolidays = switchShowHolidays.isChecked
            val newShortRest = switchShortRest.isChecked
            val newHighlightOther = switchHighlightOther.isChecked
            val newHomeUnit = editHomeUnit.text.toString().trim()
            val newTintedShifts = shiftStylePicker.isTinted()
            val newAmoledTheme = (selectedThemeMode == UiStyleHelper.THEME_AMOLED)
            val newGuardEnabled = switchForgottenGuard.isChecked
            val guardMins = guardSlider.getValue()
            val newLivePillChecked = switchLivePill?.isChecked
            val appCtxForSave = context.applicationContext

            AppCoroutines.launchIo {
                // Suojaa tilanne, jossa käyttäjä painaa Tallenna ennen asyncInitJob:n valmistumista (IO-säikeessä)
                val effectiveInitialUser = if (asyncInitCompleted) initialUser else SecureCredentialManager.getUsername(appCtxForSave).orEmpty()
                val effectiveExistingPass = if (asyncInitCompleted) existingPassword else SecureCredentialManager.getPassword(appCtxForSave).orEmpty()

                val savedUser = if (!asyncInitCompleted && typedUser.isEmpty()) effectiveInitialUser else typedUser
                val savedPass = when {
                    savedUser.isEmpty() -> ""
                    typedPass.isNotEmpty() -> typedPass
                    else -> effectiveExistingPass
                }
                val isDemo = savedUser.isEmpty() || savedPass.isEmpty() || rawOrg.isEmpty() ||
                    UrlNormalizer.isDemoInput(rawOrg) ||
                    DemoModeHelper.isDemoCredentials(rawOrg, savedUser, savedPass)

                val authChanged = (rawOrg != savedOrgPref) ||
                    (normalizedUrl != savedServerUrlPref) ||
                    (savedUser != effectiveInitialUser) ||
                    (savedPass != effectiveExistingPass) ||
                    (isDemo != isDemoActive) ||
                    wasBlockedOnOpen

                val exitingDemo = isDemoActive && !isDemo
                val enteringDemo = !isDemoActive && isDemo
                if (authChanged) {
                    SecureCredentialManager.saveCredentials(appCtxForSave, savedUser, savedPass)
                    BackgroundAuthHelper.clearSessionCache(appCtxForSave)
                }
                if (enteringDemo) {
                    try {
                        CalendarSyncHelper.cancelAllShiftReminders(appCtxForSave)
                        ShiftReminderReceiver.cancelActiveStampNotifications(appCtxForSave)
                        CalendarSyncHelper.clearCachedShifts(appCtxForSave)
                        NumeronCacheStore.clearMemoryCaches()
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiSync")
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiImmediateSync")
                    } catch (_: Exception) {
                    }
                }

                prefs.edit()
                    .putString("org_raw_input", rawOrg)
                    .putString("server_url", normalizedUrl)
                    .putBoolean("demo_mode", isDemo)
                    .putBoolean("sync_calendar_enabled", newSyncCalendar)
                    .putBoolean("shift_reminders_enabled", newShiftReminders)
                    .putBoolean("track_requests", newTrackRequests)
                    .putBoolean("show_shift_periods", newShowShiftPeriods)
                    .putBoolean(PeriodBalanceManager.PREF_ENABLED, newPeriodBalance)
                    .putBoolean("show_finnish_holidays", newShowHolidays)
                    .putBoolean("show_short_rest_warning", newShortRest)
                    .putBoolean("highlight_other_location_shifts", newHighlightOther)
                    .putString("home_unit_name", newHomeUnit)
                    .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)
                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                    .putString(DemoModeHelper.PREF_APP_LANGUAGE, selectedAppLanguage)
                    .remove("demo_language")
                    .putBoolean("amoled_black_theme", newAmoledTheme)
                    .putBoolean("forgotten_stamp_guard_enabled", newGuardEnabled)
                    .putInt("forgotten_stamp_guard_minutes", guardMins)
                    .putString("calendar_user_tag", userTag)
                    .putInt("reminder_minutes", reminderMins)
                    .putInt("color_morning_rgb", selectedMorningRgb)
                    .putInt("color_evening_rgb", selectedEveningRgb)
                    .putInt("color_night_rgb", selectedNightRgb)
                    .also { if (newLivePillChecked != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, newLivePillChecked) }
                    .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                    .apply()

                val turnedOnSync = !initialSyncCalendar && newSyncCalendar
                val calTargetChanged = (initialSelectedCalId != null && selectedCal != null && selectedCal.id != initialSelectedCalId)
                val userTagChanged = (userTag != initialUserTag)
                val calContentSettingsChanged = userTagChanged ||
                    (selectedMorningRgb != initialMorningRgb) ||
                    (selectedEveningRgb != initialEveningRgb) ||
                    (selectedNightRgb != initialNightRgb) ||
                    (newHighlightOther != initialHighlightOther) ||
                    (newHomeUnit != initialHomeUnit)
                val missingCacheForAlarms = (newShiftReminders || newGuardEnabled) && !CalendarSyncHelper.hasCachedShifts(appCtxForSave)
                val turnedOnRemindersOrGuard = (!initialShiftReminders && newShiftReminders) || (!initialGuardEnabled && newGuardEnabled)
                val shouldTriggerSync = turnedOnSync ||
                    (newSyncCalendar && (calTargetChanged || calContentSettingsChanged)) ||
                    (turnedOnRemindersOrGuard && missingCacheForAlarms)

                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (isDialogDismissed || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                        return@withContext
                    }

            fun finishSave(forceSync: Boolean = false) {
                val followUp = pendingAfterSaveAction
                val suppressAutoSync = pendingAfterSaveIsManualSync
                pendingAfterSaveAction = null
                pendingAfterSaveIsManualSync = false
                dialog.dismiss()
                val appCtx = context.applicationContext
                val canAutoSync = !suppressAutoSync &&
                    (shouldTriggerSync || forceSync) &&
                    !isDemo &&
                    savedUser.isNotEmpty() &&
                    savedPass.isNotEmpty() &&
                    normalizedUrl.isNotEmpty()
                if (exitingDemo) {
                    DemoModeHelper.clearDemoDataOnExit(appCtx) {
                        val hostAct = context as? Activity
                        val uiAlive = hostAct == null || (!hostAct.isFinishing && !hostAct.isDestroyed)
                        if (uiAlive) {
                            onSaved()
                            followUp?.invoke()
                        }
                        if (canAutoSync) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                } else {
                    onSaved()
                    followUp?.invoke()
                    if (canAutoSync) {
                        ShiftReminderReceiver.triggerImmediateSync(appCtx)
                    }
                }
            }

            fun checkSyncDisableAndFinish() {
                val needDisableCleanup = initialSyncCalendar && !newSyncCalendar
                val needCalMigrateCleanup = !isDemo && initialSyncCalendar && newSyncCalendar && calTargetChanged
                val needTagMigrateCleanup = !isDemo && initialSyncCalendar && newSyncCalendar && !calTargetChanged && userTagChanged
                if (needDisableCleanup || needCalMigrateCleanup || needTagMigrateCleanup) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        val (targetCalId, futureCount) = try {
                            val calId = when {
                                needCalMigrateCleanup -> initialSelectedCalId
                                else -> initialSelectedCalId ?: selectedCal?.id ?: CalendarSyncHelper.getTargetCalendarId(appCtx)
                            }
                            val count = if (calId != null) {
                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, calId, userTagOverride = initialUserTag)
                            } else {
                                0
                            }
                            calId to count
                        } catch (_: Exception) {
                            null to 0
                        }
                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext
                            if (targetCalId != null && futureCount > 0) {
                                val confirmHeader = when {
                                    needCalMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_cal_changed_title)
                                    needTagMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_tag_changed_title)
                                    else -> DemoModeHelper.str(context, R.string.ui_e707b642)
                                }
                                val confirmMessage = when {
                                    needCalMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_cal_changed_msg, futureCount)
                                    needTagMigrateCleanup -> DemoModeHelper.str(context, R.string.settings_tag_changed_msg, futureCount)
                                    else -> DemoModeHelper.str(context, R.string.settings_sync_disabled_delete_msg, futureCount)
                                }
                                ui.showConfirmSheet(
                                    header = confirmHeader,
                                    message = confirmMessage,
                                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                                    negativeLabel = DemoModeHelper.str(context, R.string.ui_d172088f),
                                    positiveDanger = true,
                                    onPositive = {
                                        AppCoroutines.launchIo {
                                            try {
                                                CalendarSyncHelper.deleteFutureSyncedEvents(
                                                    context = appCtx,
                                                    calendarId = targetCalId,
                                                    userTagOverride = initialUserTag
                                                )
                                            } catch (_: Exception) {
                                            }
                                            withContext(Dispatchers.Main) {
                                                val curAct = context as? Activity
                                                if (!isDialogDismissed && (curAct == null || (!curAct.isFinishing && !curAct.isDestroyed))) {
                                                    finishSave(forceSync = missingCacheForAlarms || newSyncCalendar)
                                                }
                                            }
                                        }
                                    },
                                    onNegative = { finishSave() }
                                )
                            } else {
                                finishSave()
                            }
                        }
                    }
                } else {
                    finishSave()
                }
            }

                    checkSyncDisableAndFinish()
                }
            }
        }

        fun refreshSystemPermissionStates() {
            val nowIgnoringBattery = powerManager.isIgnoringBatteryOptimizations(context.packageName)
            if (nowIgnoringBattery) {
                batteryOptValueTv.text = DemoModeHelper.str(context, R.string.ui_4f2bda75)
                batteryOptValueTv.setTextColor(posTextColor)
                batteryOptSubTv.text = DemoModeHelper.str(context, R.string.ui_da8d6f50)
                batteryOptSubTv.visibility = View.VISIBLE
            } else {
                batteryOptValueTv.text = DemoModeHelper.str(context, R.string.ui_96b5caef)
                batteryOptValueTv.setTextColor(primaryTextColor)
                batteryOptSubTv.text = DemoModeHelper.str(context, R.string.ui_823661c8)
                batteryOptSubTv.visibility = View.VISIBLE
            }

            val exactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
            if (exactAllowed) {
                exactAlarmValueTv.text = DemoModeHelper.str(context, R.string.ui_f3757b59)
                exactAlarmValueTv.setTextColor(posTextColor)
                exactAlarmSubTv.text = DemoModeHelper.str(context, R.string.ui_2d2e35c0)
                exactAlarmSubTv.visibility = View.VISIBLE
            } else {
                exactAlarmValueTv.text = DemoModeHelper.str(context, R.string.ui_c4f1ef57)
                exactAlarmValueTv.setTextColor(warnIconColor)
                exactAlarmSubTv.text = DemoModeHelper.str(context, R.string.ui_976dec01)
                exactAlarmSubTv.visibility = View.VISIBLE
            }

            val notifsAllowed = SettingsSystemHelper.areAppNotificationsAllowed(context)
            if (notifsAllowed) {
                notifPermValueTv.text = DemoModeHelper.str(context, R.string.ui_ac6cd4e0)
                notifPermValueTv.setTextColor(posTextColor)
                notifPermSubTv.text = DemoModeHelper.str(context, R.string.ui_dc3dfccc)
                notifPermSubTv.visibility = View.VISIBLE
            } else {
                notifPermValueTv.text = DemoModeHelper.str(context, R.string.ui_d093ad63)
                notifPermValueTv.setTextColor(negTextColor)
                notifPermSubTv.text = DemoModeHelper.str(context, R.string.ui_3c08321a)
                notifPermSubTv.visibility = View.VISIBLE
            }

            if (livePillStatusPair != null) {
                val (liveValTv, liveSubTv) = livePillStatusPair
                val liveAllowed = ShiftReminderReceiver.canPostPromotedNotifications(context)
                if (liveAllowed) {
                    liveValTv.text = DemoModeHelper.str(context, R.string.ui_1c5018c7)
                    liveValTv.setTextColor(posTextColor)
                    liveSubTv.text = DemoModeHelper.str(context, R.string.ui_4afb506d)
                    liveSubTv.visibility = View.VISIBLE
                } else {
                    liveValTv.text = DemoModeHelper.str(context, R.string.ui_115e929e)
                    liveValTv.setTextColor(warnIconColor)
                    liveSubTv.text = DemoModeHelper.str(context, R.string.ui_f1cf2c53)
                    liveSubTv.visibility = View.VISIBLE
                }
            }
            switchLivePill?.let { updateLivePillPermCtaVisibility(it.isChecked) }
        }

        refreshSystemPermissionStates()

        var lastExactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
        var lastCalPermAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = CalendarSyncHelper.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    }
                }
                lastExactAllowed = nowExact
                val nowCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                if (!lastCalPermAllowed && nowCalPerm) {
                    CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                        val reloaded = withContext(Dispatchers.IO) { getAvailableCalendars(context) }
                        if (!isDialogDismissed) {
                            applyCalendarOptions(reloaded)
                        }
                    }
                }
                lastCalPermAllowed = nowCalPerm
            }
        }
        rootContainer.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        dialog.setOnDismissListener {
            isDialogDismissed = true
            pendingAfterSaveAction = null
            pendingAfterSaveIsManualSync = false
            ui.cancelAllAnimations()
            testCredentialsJob?.cancel()
            asyncInitJob.cancel()
            rootContainer.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            billingHelper.destroy()
        }
        dialog.show()
        ViewCompat.requestApplyInsets(rootContainer)
        ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv,
            btnUpdateApp = btnUpdateApp
        )
    }

}
