package fi.numeron.vuorovahti

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale


class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS_ON_SAVE = 101
        private const val REQ_PERMS_TEST_NOTIF = 102
        private const val REQ_PERMS_MANUAL_SYNC = 103
        private const val PREFS_NAME = "NumeronPrefs"
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        @Volatile
        private var cachedSafeDarkCss: String? = null

        private val BLOCKED_CSS_PATTERNS = listOf(
            "/content/css/cssvisma",
            "/content/css/login.css",
            "/content/css/calendar.css",
            "/content/css/buttons.css",
            "/bundles/cssworktimestamping",
            "/content/css/worktimestamping.css",
            "/content/css/listlayout.css",
            "fonts.googleapis.com"
        )
    }

    private var webView: WebView? = null
    private var rootContentFrame: ViewGroup? = null
    private var activityRootView: View? = null
    private var contentContainerView: View? = null
    private var bottomNavDividerView: View? = null
    private var bottomNavBarView: View? = null

    private lateinit var webViewHost: LinearLayout
    private lateinit var webOverlayHeader: LinearLayout
    private lateinit var btnWebOverlayBack: Button
    private lateinit var txtWebOverlayTitle: TextView
    private lateinit var webViewSlot: FrameLayout
    private lateinit var nativeStampContainer: FrameLayout
    private lateinit var nativeShiftsContainer: FrameLayout
    private lateinit var nativeRequestsContainer: FrameLayout
    private var nativeStampView: NativeStampView? = null
    private var nativeShiftsView: NativeShiftsView? = null
    private var nativeRequestsView: NativeRequestsView? = null
    private var isWebOverlayOpen: Boolean = false
    private var pendingOverlayUrl: String? = null
    private var activeStampSheetDialog: Dialog? = null

    private lateinit var bannerDemoMode: TextView
    private lateinit var btnNavStamp: Button
    private lateinit var btnNavRequests: Button
    private lateinit var btnNavShifts: Button
    private lateinit var btnNavSettings: Button
    private lateinit var btnNavClose: Button

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var navigateJob: Job? = null
    private var sessionRecoveryJob: Job? = null
    private var navigationToken: Int = 0
    private var isAutoSubmittingLogin: Boolean = false
    private var webLoginAttemptFingerprint: String = ""
    private var lastThemedUrl: String? = null
    private var lastThemedColorKey: String? = null
    private var lastThemedAtMs: Long = 0L

    private var pendingAction: Action = Action.NONE
    private var pendingTestNotifMinutes: Int? = null
    private var lastSessionRecoveryMs: Long = 0L
    private var currentTab: Tab = Tab.STAMP
    private var dashboardRedirectCount: Int = 0
    private var syncStep = 0
    private val collectedCalendarHtml = mutableListOf<String>()

    private var lastActiveNavBtn: Button? = null
    private var lastAppliedThemeKey: String = ""
    private var transitionOverlay: FrameLayout? = null
    private var transitionScrim: View? = null
    private var transitionSpinner: ProgressBar? = null
    private var snapshotView: ImageView? = null
    private var snapshotBitmap: Bitmap? = null
    private var isTransitionActive: Boolean = false
    private val transitionFallbackRunnable = Runnable {
        isAutoSubmittingLogin = false
        endSnapshotTransition()
    }

    enum class Action {
        NONE, STAMP_IN, STAMP_OUT, SYNC_CALENDAR
    }

    enum class Tab {
        STAMP, REQUESTS, SHIFTS
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootContentFrame = findViewById(android.R.id.content)
        activityRootView = findViewById(R.id.activityRoot)
        contentContainerView = findViewById(R.id.contentContainer)
        bottomNavDividerView = findViewById(R.id.bottomNavDivider)
        bottomNavBarView = findViewById(R.id.bottomNavBar)

        webViewHost = findViewById(R.id.webViewHost)
        webOverlayHeader = findViewById(R.id.webOverlayHeader)
        btnWebOverlayBack = findViewById(R.id.btnWebOverlayBack)
        txtWebOverlayTitle = findViewById(R.id.txtWebOverlayTitle)
        webViewSlot = findViewById(R.id.webViewSlot)
        nativeStampContainer = findViewById(R.id.nativeStampContainer)
        nativeShiftsContainer = findViewById(R.id.nativeShiftsContainer)
        nativeRequestsContainer = findViewById(R.id.nativeRequestsContainer)

        bannerDemoMode = findViewById(R.id.bannerDemoMode)
        btnNavStamp = findViewById(R.id.btnNavStamp)
        btnNavRequests = findViewById(R.id.btnNavRequests)
        btnNavShifts = findViewById(R.id.btnNavShifts)
        btnNavSettings = findViewById(R.id.btnNavSettings)
        btnNavClose = findViewById(R.id.btnNavClose)

        applyAppThemeColors()

        val insetTarget = rootContentFrame?.getChildAt(0)
        if (insetTarget != null) {
            ViewCompat.setOnApplyWindowInsetsListener(insetTarget) { v, windowInsets ->
                val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                v.setPadding(insets.left, insets.top, insets.right, insets.bottom)
                windowInsets
            }
        }


        btnWebOverlayBack.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            closeWebOverlay(refreshNative = true)
        }

        setupBottomBar()
        setupBackNavigation()
        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)

        scope.launch(Dispatchers.IO) {
            SecureCredentialManager.getUsername(this@MainActivity)
            delay(1500L)
            if (!isFinishing && !isDestroyed) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
            }
        }
    }

    private fun handleNavigationExtras(incoming: Intent?, isInitialLaunch: Boolean) {
        val openRequests = incoming?.getBooleanExtra("OPEN_REQUESTS", false) == true
        if (openRequests) {
            incoming?.removeExtra("OPEN_REQUESTS")
        }
        val openChanges = incoming?.getBooleanExtra("OPEN_CALENDAR_CHANGES", false) == true
        if (openChanges) {
            incoming?.removeExtra("OPEN_CALENDAR_CHANGES")
        }

        when {
            pendingAction == Action.STAMP_IN || pendingAction == Action.STAMP_OUT -> navigateToTab(Tab.STAMP)
            openRequests -> navigateToTab(Tab.REQUESTS)
            isInitialLaunch -> navigateToTab(Tab.STAMP)
        }

        if (openChanges) {
            CalendarChangeTracker.showManageChangesDialog(this)
        }
    }

    private fun resolveResumeUrl(baseUrl: String): String {
        val overlayUrl = pendingOverlayUrl
        return when {
            isWebOverlayOpen && !overlayUrl.isNullOrBlank() -> overlayUrl
            pendingAction == Action.STAMP_IN || pendingAction == Action.STAMP_OUT -> "$baseUrl/WorktimeStamping"
            pendingAction == Action.SYNC_CALENDAR -> "$baseUrl/Calendar/Month"
            currentTab == Tab.REQUESTS -> "$baseUrl/PersonRequests/List"
            currentTab == Tab.SHIFTS -> "$baseUrl/Calendar/Month"
            else -> "$baseUrl/WorktimeStamping"
        }
    }

    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(this)
        webViewSlot.removeAllViews()
        webViewSlot.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        webView = wv
        setupWebView(wv)
        return wv
    }

    private fun ensureNativeStampView(): NativeStampView {
        nativeStampView?.let { return it }
        val v = NativeStampView(
            context = this,
            scope = scope,
            onOpenForgottenStampWeb = {
                openStampFormBottomSheet(action = "FORGOTTEN")
            },
            onOpenEditStampWeb = { rowId ->
                openStampFormBottomSheet(action = "EDIT:$rowId")
            },
            onOpenSettings = { btnNavSettings.performClick() }
        )
        nativeStampContainer.removeAllViews()
        nativeStampContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        nativeStampView = v
        return v
    }

    private fun ensureNativeShiftsView(): NativeShiftsView {
        nativeShiftsView?.let { return it }
        val v = NativeShiftsView(
            context = this,
            scope = scope,
            onOpenWebUrl = { url, title -> openWebOverlayUrl(url, title) }
        )
        nativeShiftsContainer.removeAllViews()
        nativeShiftsContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        nativeShiftsView = v
        return v
    }

    private fun ensureNativeRequestsView(): NativeRequestsView {
        nativeRequestsView?.let { return it }
        val v = NativeRequestsView(
            context = this,
            scope = scope,
            onOpenWebUrl = { url, title -> openWebOverlayUrl(url, title) }
        )
        nativeRequestsContainer.removeAllViews()
        nativeRequestsContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        nativeRequestsView = v
        return v
    }

    private fun showNativeTabContainer(tab: Tab, animate: Boolean) {
        val containers = listOf(
            Tab.STAMP to nativeStampContainer,
            Tab.SHIFTS to nativeShiftsContainer,
            Tab.REQUESTS to nativeRequestsContainer
        )
        for ((t, container) in containers) {
            if (t == tab) {
                val wasVisible = container.visibility == View.VISIBLE
                if (animate && !wasVisible) {
                    animateTabReveal(container)
                } else {
                    container.animate().cancel()
                    container.alpha = 1f
                    container.visibility = View.VISIBLE
                }
            } else {
                container.visibility = View.GONE
            }
        }
    }

    private fun openWebOverlayUrl(url: String, title: String) {
        if (url.contains("/PersonRequests/Edit", ignoreCase = true)) {
            openRequestFormBottomSheet(url = url, title = title)
            return
        }
        val baseUrl = getBaseUrl()
        val en = DemoModeHelper.isEnglish(this)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                this,
                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        isWebOverlayOpen = true
        pendingOverlayUrl = url
        dashboardRedirectCount = 0
        isAutoSubmittingLogin = false
        val token = ++navigationToken
        navigateJob?.cancel()
        sessionRecoveryJob?.cancel()

        btnWebOverlayBack.text = if (en) "← Back" else "← Takaisin"
        txtWebOverlayTitle.text = title
        webOverlayHeader.visibility = View.VISIBLE
        nativeStampContainer.visibility = View.GONE
        nativeShiftsContainer.visibility = View.GONE
        nativeRequestsContainer.visibility = View.GONE
        webViewHost.visibility = View.VISIBLE

        val wv = ensureWebView()
        startSnapshotTransition {
            if (token != navigationToken || !isWebOverlayOpen) return@startSnapshotTransition
            if (!NumeronApiClient.isSessionLikelyValid(this, baseUrl, isAutoStamping = false)) {
                navigateJob = scope.launch {
                    try {
                        BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity)
                    } catch (_: Exception) {
                    }
                    if (token == navigationToken && isWebOverlayOpen && !isFinishing && !isDestroyed) {
                        SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                        wv.stopLoading()
                        wv.loadUrl(url)
                    }
                }
            } else {
                SessionCookieStore.syncToWebViewCookieManager(this, baseUrl)
                wv.stopLoading()
                wv.loadUrl(url)
            }
        }
    }

    private fun closeWebOverlay(refreshNative: Boolean) {
        isWebOverlayOpen = false
        pendingOverlayUrl = null
        isAutoSubmittingLogin = false
        navigationToken++
        navigateJob?.cancel()
        sessionRecoveryJob?.cancel()
        endSnapshotTransition()
        webOverlayHeader.visibility = View.GONE
        if (webView != null) {
            SessionCookieStore.importFromWebViewCookieManager(this, getBaseUrl())
        }
        webView?.stopLoading()
        webViewHost.visibility = View.GONE

        showNativeTabContainer(currentTab, animate = false)
        if (refreshNative) {
            when (currentTab) {
                Tab.STAMP -> ensureNativeStampView().refreshFromNetwork()
                Tab.SHIFTS -> ensureNativeShiftsView().refreshFromCacheAndNetwork()
                Tab.REQUESTS -> ensureNativeRequestsView().refreshAfterWebEdit()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openRequestFormBottomSheet(url: String, title: String) {
        val baseUrl = getBaseUrl()
        val en = DemoModeHelper.isEnglish(this)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                this,
                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {
            activeStampSheetDialog?.dismiss()
        } catch (_: Exception) {
        }
        activeStampSheetDialog = null

        val isEdit = Regex("/PersonRequests/Edit/\\d+", RegexOption.IGNORE_CASE).containsMatchIn(url)
        val isLightSheet = UiStyleHelper.isLight(this)
        val isAmoledSheet = UiStyleHelper.isAmoled(this)
        val cardHex = UiStyleHelper.cardHex(this)
        val cardColor = Color.parseColor(cardHex)
        val accentHex = UiStyleHelper.accentHex(this)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(this))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))

        val dp20 = UiStyleHelper.dp(this, 20)

        val sheetContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp20, 0, dp20, UiStyleHelper.dp(this@MainActivity, 4))
        }

        val headerArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, UiStyleHelper.dp(this@MainActivity, 10))
        }
        headerArea.addView(
            TextView(this).apply {
                text = if (en) "REQUESTS" else "TOIVEET"
                setTextColor(Color.parseColor(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val cleanTitle = title.trim()
        val resolvedTitle = when {
            isEdit -> if (en) "Edit request" else "Muokkaa toivetta"
            cleanTitle.isNotEmpty() -> cleanTitle
            else -> if (en) "New request" else "Uusi toive"
        }
        headerArea.addView(
            TextView(this).apply {
                text = resolvedTitle
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)
            }
        )
        if (isEdit && cleanTitle.isNotEmpty() && !cleanTitle.equals(resolvedTitle, ignoreCase = true)) {
            headerArea.addView(
                TextView(this).apply {
                    text = cleanTitle
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)
                }
            )
        }
        sheetContent.addView(
            headerArea,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val screenH = resources.displayMetrics.heightPixels
        val formHeightPx = minOf(UiStyleHelper.dp(this, 455), (screenH * 0.62f).toInt())
            .coerceAtLeast(UiStyleHelper.dp(this, 340))

        val formHost = FrameLayout(this).apply {
            setBackgroundColor(cardColor)
        }
        val sheetWebView = WebView(this).apply {
            setBackgroundColor(cardColor)
            minimumHeight = formHeightPx
            alpha = 0f
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
            webChromeClient = WebChromeClient()
        }
        formHost.addView(
            sheetWebView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                formHeightPx
            )
        )

        val loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))
        }
        formHost.addView(
            loadingSpinner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val (errBgHex, errBdHex, errFgHex) = UiStyleHelper.negativeColors(this)
        val errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18))
            visibility = View.GONE
        }
        val errorMessageTv = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(errFgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(this@MainActivity, errBgHex, 12f, errBdHex)
            setPadding(UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12), UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12))
        }
        errorBox.addView(
            errorMessageTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = UiStyleHelper.dp(this@MainActivity, 14)
            }
        )
        val btnRetrySheet = Button(this).apply {
            text = if (en) "Try again" else "Yritä uudelleen"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(this@MainActivity, "#2090D8", "#1675B5", 12f)
            setPadding(UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10), UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10))
            UiStyleHelper.attachPressScale(this)
        }
        errorBox.addView(
            btnRetrySheet,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiStyleHelper.dp(this, 44)
            )
        )
        formHost.addView(
            errorBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        sheetContent.addView(
            formHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)
        )

        var sheetClosed = false
        var formRevealed = false
        var hasLoadError = false
        var reauthAttempted = false
        var sheetLoadJob: Job? = null

        val sheetDialog = UiStyleHelper.createBottomSheetDialog(
            context = this,
            contentView = sheetContent,
            accentHex = accentHex,
            wrapInScrollView = false,
            dragHeaderExtraPx = UiStyleHelper.dp(this, 58),
            canChildScrollUp = { true }
        )
        activeStampSheetDialog = sheetDialog

        val btnCloseSheet = Button(this).apply {
            text = if (en) "Close" else "Sulje"
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(this@MainActivity, 12f)
            setOnClickListener { sheetDialog.dismiss() }
        }
        sheetContent.addView(
            btnCloseSheet,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiStyleHelper.dp(this, 40)
            ).apply {
                topMargin = UiStyleHelper.dp(this@MainActivity, 6)
            }
        )

        fun revealForm() {
            if (sheetClosed || formRevealed || hasLoadError) return
            formRevealed = true
            loadingSpinner.visibility = View.GONE
            errorBox.visibility = View.GONE
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.animate()
                .alpha(1f)
                .setDuration(160L)
                .start()
        }

        val fallbackRevealRunnable = Runnable {
            if (!sheetClosed && !formRevealed && !hasLoadError && !isFinishing && !isDestroyed) {
                revealForm()
            }
        }

        fun showSheetError(message: String) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = true
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.INVISIBLE
            loadingSpinner.visibility = View.GONE
            errorMessageTv.text = message
            errorBox.visibility = View.VISIBLE
        }

        fun closeSheet(refreshNative: Boolean) {
            if (sheetClosed) return
            sheetClosed = true
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            if (sheetDialog.isShowing) {
                sheetDialog.dismiss()
            }
            if (refreshNative && !isFinishing && !isDestroyed) {
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
                nativeRequestsView?.refreshAfterWebEdit()
                nativeShiftsView?.refreshFromCacheAndNetwork()
            }
        }

        fun startSheetLoad(forceReauth: Boolean = false) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = false
            formRevealed = false
            errorBox.visibility = View.GONE
            loadingSpinner.visibility = View.VISIBLE
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.postDelayed(fallbackRevealRunnable, 3500L)

            sheetLoadJob?.cancel()
            sheetLoadJob = scope.launch {
                val needAuth = forceReauth || !NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)
                var authOk = true
                if (needAuth) {
                    authOk = try {
                        BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = forceReauth)
                    } catch (_: Exception) {
                        false
                    }
                }
                if (sheetClosed || isFinishing || isDestroyed) return@launch
                if (forceReauth && !authOk) {
                    showSheetError(
                        if (en) "Session expired – check login in Settings."
                        else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                    )
                    return@launch
                }
                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                sheetWebView.stopLoading()
                sheetWebView.loadUrl(url)
            }
        }

        btnRetrySheet.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            reauthAttempted = false
            startSheetLoad(forceReauth = false)
        }

        val sheetCssVars = when {
            isLightSheet -> ":root{" +
                "--vv-bg:#FFFFFF;--vv-card:#FFFFFF;--vv-card-alt:#F1F5F9;--vv-input:#F1F5F9;" +
                "--vv-btn:#E2E8F0;--vv-border:#E2E8F0;--vv-border-strong:#CBD5E1;--vv-hover:#E2E8F0;" +
                "--vv-text:#0F172A;--vv-text-sec:#334155;--vv-muted:#64748B;--vv-hint:#94A3B8;" +
                "--vv-accent:#0284C7;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#FFFFFF;" +
                "--vv-danger-bg:#FEE2E2;--vv-danger-bd:#FCA5A5;--vv-danger-fg:#B91C1C;" +
                "--vv-warn-bg:#FEF3C7;--vv-warn-bd:#D97706;--vv-warn-fg:#92400E;" +
                "--vv-ok-bg:#DCFCE7;--vv-ok-bd:#16A34A;--vv-ok-fg:#166534;" +
                "}"
            isAmoledSheet -> ":root{" +
                "--vv-bg:#0C1017;--vv-card:#0C1017;--vv-card-alt:#06080C;--vv-input:#06080C;" +
                "--vv-btn:#141B26;--vv-border:#1E293B;--vv-border-strong:#263447;--vv-hover:#1E293B;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +
                "--vv-danger-bg:#321820;--vv-danger-bd:#44F87171;--vv-danger-fg:#F87171;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "}"
            else -> ":root{" +
                "--vv-bg:#141E2C;--vv-card:#141E2C;--vv-card-alt:#0F1722;--vv-input:#0F1722;" +
                "--vv-btn:#1C2838;--vv-border:#253447;--vv-border-strong:#314359;--vv-hover:#253447;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +
                "--vv-danger-bg:#321820;--vv-danger-bd:#44F87171;--vv-danger-fg:#F87171;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "}"
        }

        val iconStrokeHex = if (isLightSheet) "%230284C7" else "%2338BDF8"
        val calSvgUri = "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' width='18' height='18' viewBox='0 0 24 24' fill='none' stroke='$iconStrokeHex' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'><rect x='3' y='4' width='18' height='18' rx='2'/><line x1='16' y1='2' x2='16' y2='6'/><line x1='8' y1='2' x2='8' y2='6'/><line x1='3' y1='10' x2='21' y2='10'/></svg>\")"
        val clockSvgUri = "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' width='18' height='18' viewBox='0 0 24 24' fill='none' stroke='$iconStrokeHex' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'><circle cx='12' cy='12' r='10'/><polyline points='12 6 12 12 16 14'/></svg>\")"

        val requestFormCss = (sheetCssVars + """
            html, body {
                background-color: var(--vv-card) !important;
                background-image: none !important;
                color: var(--vv-text) !important;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif !important;
                margin: 0 !important;
                padding: 0 !important;
                overflow-x: hidden !important;
                overflow-y: auto !important;
                -webkit-overflow-scrolling: touch !important;
            }
            header, nav, footer, .footer, .copyright, .loginnav, .bottom-nav,
            .container h1, .container-fluid h1, .container .h1, .container-fluid .h1,
            hr, .drw-fog-of-war, .modal-backdrop, #wait, .fog-of-war {
                display: none !important;
            }
            .container, .container-fluid, .editPageContainer,
            .panel, .panel-default, .panel-body, .panel-heading, .panel-footer,
            .whitebox, .card, .box, .form-actions {
                background: transparent !important;
                border: none !important;
                box-shadow: none !important;
                padding: 0 !important;
                margin: 0 !important;
                width: 100% !important;
                max-width: 100% !important;
            }
            label, .control-label {
                color: var(--vv-muted) !important;
                font-size: 12.5px !important;
                font-weight: 600 !important;
                margin-top: 8px !important;
                margin-bottom: 4px !important;
                display: block !important;
            }
            .form-group { margin-bottom: 8px !important; }
            input, select, textarea, .form-control {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
                box-shadow: none !important;
                font-size: 14px !important;
            }
            input::placeholder, textarea::placeholder { color: var(--vv-hint) !important; }
            .select2-container { width: 100% !important; }
            .select2-container--default .select2-selection--single {
                background-color: var(--vv-input) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
                height: 42px !important;
                display: flex !important;
                align-items: center !important;
            }
            .select2-container--default .select2-selection--single .select2-selection__rendered {
                color: var(--vv-text) !important;
                line-height: 40px !important;
                padding-left: 12px !important;
                padding-right: 30px !important;
                font-size: 14px !important;
            }
            .select2-container--default .select2-selection--single .select2-selection__placeholder { color: var(--vv-hint) !important; }
            .select2-container--default .select2-selection--single .select2-selection__arrow { height: 40px !important; right: 8px !important; }
            .select2-container--default .select2-selection--single .select2-selection__arrow b { border-color: var(--vv-muted) transparent transparent transparent !important; }
            .select2-dropdown {
                z-index: 10002 !important;
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
                color: var(--vv-text) !important;
            }
            .select2-search--dropdown .select2-search__field {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
            }
            .select2-results__option { background-color: var(--vv-card) !important; color: var(--vv-text) !important; padding: 10px 12px !important; }
            .select2-container--default .select2-results__option--highlighted[aria-selected],
            .select2-container--default .select2-results__option--highlighted { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }
            .select2-container--default .select2-results__option[aria-selected="true"] { background-color: var(--vv-btn) !important; color: var(--vv-accent) !important; }
            #FullDaySwitch, #SeriesRequestSwitch {
                min-width: 52px !important;
                height: 28px !important;
                border-radius: 14px !important;
                position: relative !important;
            }
            #FullDaySwitch:not(.active), #SeriesRequestSwitch:not(.active) { background-color: var(--vv-btn) !important; border: 1px solid var(--vv-border-strong) !important; }
            #FullDaySwitch.active, #SeriesRequestSwitch.active { background-color: var(--vv-primary) !important; border: 1px solid var(--vv-accent) !important; }
            #FullDaySwitch::after, #SeriesRequestSwitch::after {
                content: "" !important;
                position: absolute !important;
                top: 3px !important;
                left: 4px !important;
                width: 20px !important;
                height: 20px !important;
                border-radius: 50% !important;
                background-color: var(--vv-knob) !important;
                transition: left 0.15s ease !important;
            }
            #FullDaySwitch.active::after, #SeriesRequestSwitch.active::after { left: 26px !important; }
            .input-group {
                display: flex !important;
                align-items: stretch !important;
                width: 100% !important;
            }
            .input-group .form-control {
                flex: 1 1 auto !important;
                min-height: 42px !important;
                border-radius: 12px 0 0 12px !important;
                border-right: none !important;
            }
            .input-group-addon {
                width: 44px !important;
                min-width: 44px !important;
                display: flex !important;
                align-items: center !important;
                justify-content: center !important;
                background-color: var(--vv-btn) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-left: none !important;
                border-radius: 0 12px 12px 0 !important;
                color: var(--vv-accent) !important;
                padding: 0 !important;
            }
            .input-group-addon img { display: none !important; }
            .vismaicon-datepicker, .vismaicon-time {
                display: inline-block !important;
                width: 18px !important;
                height: 18px !important;
                background-repeat: no-repeat !important;
                background-position: center !important;
                background-size: 18px 18px !important;
            }
            .vismaicon-datepicker { background-image: $calSvgUri !important; }
            .vismaicon-time { background-image: $clockSvgUri !important; }
            .vismaicon-datepicker::before, .vismaicon-time::before { content: "" !important; }
            .bootstrap-datetimepicker-widget, .bootstrap-datetimepicker-widget.dropdown-menu {
                z-index: 10002 !important;
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
            }
            .bootstrap-datetimepicker-widget table td, .bootstrap-datetimepicker-widget table th {
                color: var(--vv-text) !important;
                background-color: transparent !important;
            }
            .bootstrap-datetimepicker-widget table td.day:hover,
            .bootstrap-datetimepicker-widget table td.hour:hover,
            .bootstrap-datetimepicker-widget table td.minute:hover,
            .bootstrap-datetimepicker-widget table th:hover { background-color: var(--vv-hover) !important; color: var(--vv-text) !important; }
            .bootstrap-datetimepicker-widget table td.active,
            .bootstrap-datetimepicker-widget table td.active:hover { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }
            .bootstrap-datetimepicker-widget table td.old,
            .bootstrap-datetimepicker-widget table td.new { color: var(--vv-hint) !important; }
            .editPageContainer table { width: 100% !important; table-layout: fixed !important; }
            .editPageContainer td { padding-right: 6px !important; vertical-align: top !important; }
            .editPageContainer td:last-child { padding-right: 0 !important; }
            #InfoTextArea, textarea {
                width: 100% !important;
                min-height: 66px !important;
                padding: 10px 12px !important;
            }
            .FooterPanel {
                display: flex !important;
                flex-direction: column !important;
                gap: 8px !important;
                margin-top: 10px !important;
                padding-bottom: 4px !important;
            }
            .FooterPanel .SubmitButton:not(.hidden),
            .FooterPanel .btn-primary,
            .FooterPanel input[type="submit"],
            button.btn-primary,
            input[type="submit"].btn-primary {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin: 0 !important;
                padding: 12px 16px !important;
                min-height: 46px !important;
                border-radius: 12px !important;
                border: none !important;
                background: linear-gradient(180deg, #2090D8, #1675B5) !important;
                color: #FFFFFF !important;
                font-size: 15px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }
            .FooterPanel .btn-danger,
            .btn-danger,
            button[id*="delete" i],
            a[id*="delete" i] {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin: 0 !important;
                padding: 11px 16px !important;
                min-height: 42px !important;
                border-radius: 12px !important;
                background: var(--vv-danger-bg) !important;
                border: 1px solid var(--vv-danger-bd) !important;
                color: var(--vv-danger-fg) !important;
                font-size: 14px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }
            .alert-danger { background-color: var(--vv-danger-bg) !important; border-color: var(--vv-danger-bd) !important; color: var(--vv-danger-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
            .alert-warning { background-color: var(--vv-warn-bg) !important; border-color: var(--vv-warn-bd) !important; color: var(--vv-warn-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
            .alert-success { background-color: var(--vv-ok-bg) !important; border-color: var(--vv-ok-bd) !important; color: var(--vv-ok-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
        """).trimIndent()
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\\", "\\\\")
            .replace("'", "\\'")

        sheetWebView.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onFormReady() {
                    runOnUiThread { revealForm() }
                }

                @JavascriptInterface
                fun onSheetClose(refreshNative: Boolean) {
                    runOnUiThread { closeSheet(refreshNative) }
                }
            },
            "SheetBridge"
        )

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(sheetWebView, true)

        sheetWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url?.toString() ?: return false
                if (request.isForMainFrame &&
                    (targetUrl.contains("/PersonRequests/List", ignoreCase = true) ||
                        targetUrl.contains("/Calendar/Month", ignoreCase = true) ||
                        targetUrl.contains("/InfraDashboard", ignoreCase = true))
                ) {
                    closeSheet(refreshNative = true)
                    return true
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString()?.lowercase()
                    ?: return super.shouldInterceptRequest(view, request)
                if (reqUrl.contains("amplitude") || reqUrl.contains("eligibility.")) {
                    return WebResourceResponse("application/javascript", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (BLOCKED_CSS_PATTERNS.any { reqUrl.contains(it) }) {
                    return WebResourceResponse("text/css", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val code = error?.errorCode ?: 0
                if (code == -1 || code == ERROR_UNKNOWN) return
                showSheetError(
                    if (en) "Could not load request form – check your internet connection."
                    else "Lomakkeen lataus epäonnistui – tarkista verkkoyhteys."
                )
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val status = errorResponse?.statusCode ?: 0
                if (status == 401 || status == 403) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }
                if (status >= 400) {
                    showSheetError(
                        if (en) "Server error (HTTP $status). Please try again."
                        else "Palvelinvirhe (HTTP $status). Yritä hetken kuluttua uudelleen."
                    )
                }
            }

            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl)
                if (loadedUrl == null || sheetClosed || hasLoadError || isFinishing || isDestroyed) return

                if (loadedUrl.contains("/Login/", ignoreCase = true)) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }

                if (loadedUrl.contains("/PersonRequests/List", ignoreCase = true) ||
                    loadedUrl.contains("/Calendar/Month", ignoreCase = true) ||
                    loadedUrl.contains("/InfraDashboard", ignoreCase = true)
                ) {
                    closeSheet(refreshNative = true)
                    return
                }

                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)

                val initJs = """
                    (function() {
                        var st = document.getElementById('vv-req-sheet-theme');
                        if (!st) {
                            st = document.createElement('style');
                            st.id = 'vv-req-sheet-theme';
                            (document.head || document.documentElement).appendChild(st);
                        }
                        st.textContent = '$requestFormCss';

                        var hrs = document.querySelectorAll('hr');
                        for (var h = 0; h < hrs.length; h++) {
                            hrs[h].style.setProperty('display', 'none', 'important');
                        }

                        var btns = document.querySelectorAll('.FooterPanel button, .FooterPanel input[type="button"], .FooterPanel input[type="submit"], .FooterPanel a.btn, button, a.btn');
                        for (var i = 0; i < btns.length; i++) {
                            var b = btns[i];
                            var lbl = (b.innerText || b.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                            if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                b.style.setProperty('display', 'none', 'important');
                            } else if (lbl === 'poista' || lbl === 'delete' || lbl === 'ta bort') {
                                b.classList.add('btn-danger');
                            }
                        }

                        var imgs = document.querySelectorAll('.input-group-addon img');
                        for (var j = 0; j < imgs.length; j++) {
                            imgs[j].style.setProperty('display', 'none', 'important');
                        }

                        function cleanReqDom() {
                            var hrs = document.querySelectorAll('hr');
                            for (var h = 0; h < hrs.length; h++) {
                                hrs[h].style.setProperty('display', 'none', 'important');
                            }
                            var btns = document.querySelectorAll('.FooterPanel button, .FooterPanel input[type="button"], .FooterPanel input[type="submit"], .FooterPanel a.btn, button, a.btn');
                            for (var i = 0; i < btns.length; i++) {
                                var b = btns[i];
                                var lbl = (b.innerText || b.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    b.style.setProperty('display', 'none', 'important');
                                } else if (lbl === 'poista' || lbl === 'delete' || lbl === 'ta bort') {
                                    b.classList.add('btn-danger');
                                }
                            }
                            var imgs = document.querySelectorAll('.input-group-addon img');
                            for (var j = 0; j < imgs.length; j++) {
                                imgs[j].style.setProperty('display', 'none', 'important');
                            }
                        }
                        cleanReqDom();
                        if (document.body && !document.body._vvReqObs && typeof MutationObserver !== 'undefined') {
                            document.body._vvReqObs = true;
                            new MutationObserver(cleanReqDom).observe(document.body, { childList: true, subtree: true });
                        }
                        if (window.SheetBridge && typeof window.SheetBridge.onFormReady === 'function') {
                            window.SheetBridge.onFormReady();
                        }
                    })();
                """.trimIndent()
                view?.evaluateJavascript(initJs, null)
            }
        }

        sheetDialog.setOnDismissListener {
            sheetClosed = true
            sheetLoadJob?.cancel()
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            if (activeStampSheetDialog === sheetDialog) {
                activeStampSheetDialog = null
            }
            try {
                CookieManager.getInstance().flush()
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
            } catch (_: Exception) {
            }
            try {
                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)
                sheetWebView.stopLoading()
                sheetWebView.destroy()
            } catch (_: Exception) {
            }
        }

        sheetDialog.show()
        startSheetLoad(forceReauth = false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openStampFormBottomSheet(action: String) {
        val baseUrl = getBaseUrl()
        val en = DemoModeHelper.isEnglish(this)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                this,
                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {
            activeStampSheetDialog?.dismiss()
        } catch (_: Exception) {
        }
        activeStampSheetDialog = null

        val isEdit = action.startsWith("EDIT:")
        val rowIdDigits = if (isEdit) action.removePrefix("EDIT:").filter { it.isDigit() } else ""
        val isLightSheet = UiStyleHelper.isLight(this)
        val isAmoledSheet = UiStyleHelper.isAmoled(this)
        val cardHex = UiStyleHelper.cardHex(this)
        val cardColor = Color.parseColor(cardHex)
        val accentHex = UiStyleHelper.accentHex(this)
        val sheetAccentHex = if (isEdit) accentHex else (if (isLightSheet) "#16A34A" else "#22C55E")
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(this))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))

        val dp20 = UiStyleHelper.dp(this, 20)

        val sheetContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp20, 0, dp20, UiStyleHelper.dp(this@MainActivity, 4))
        }

        val headerArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, UiStyleHelper.dp(this@MainActivity, 10))
        }
        headerArea.addView(
            TextView(this).apply {
                text = if (en) "TIME STAMPING" else "TYÖAIKALEIMAUS"
                setTextColor(Color.parseColor(sheetAccentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        headerArea.addView(
            TextView(this).apply {
                text = if (isEdit) {
                    if (en) "Edit stamp" else "Muokkaa leimausta"
                } else {
                    if (en) "New stamp" else "Uusi leimaus"
                }
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)
            }
        )
        sheetContent.addView(
            headerArea,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val screenH = resources.displayMetrics.heightPixels
        val formHeightPx = minOf(UiStyleHelper.dp(this, 440), (screenH * 0.59f).toInt())
            .coerceAtLeast(UiStyleHelper.dp(this, 330))

        val formHost = FrameLayout(this).apply {
            setBackgroundColor(cardColor)
        }
        val sheetWebView = WebView(this).apply {
            setBackgroundColor(cardColor)
            minimumHeight = formHeightPx
            alpha = 0f
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
            webChromeClient = WebChromeClient()
        }
        formHost.addView(
            sheetWebView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                formHeightPx
            )
        )

        val loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))
        }
        formHost.addView(
            loadingSpinner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val (errBgHex, errBdHex, errFgHex) = UiStyleHelper.negativeColors(this)
        val errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18))
            visibility = View.GONE
        }
        val errorMessageTv = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(errFgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(this@MainActivity, errBgHex, 12f, errBdHex)
            setPadding(UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12), UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12))
        }
        errorBox.addView(
            errorMessageTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = UiStyleHelper.dp(this@MainActivity, 14)
            }
        )
        val btnRetrySheet = Button(this).apply {
            text = if (en) "Try again" else "Yritä uudelleen"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(this@MainActivity, "#2090D8", "#1675B5", 12f)
            setPadding(UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10), UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10))
            UiStyleHelper.attachPressScale(this)
        }
        errorBox.addView(
            btnRetrySheet,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiStyleHelper.dp(this, 44)
            )
        )
        formHost.addView(
            errorBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        sheetContent.addView(
            formHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)
        )

        var sheetClosed = false
        var formRevealed = false
        var hasLoadError = false
        var reauthAttempted = false
        var sheetLoadJob: Job? = null

        val sheetDialog = UiStyleHelper.createBottomSheetDialog(
            context = this,
            contentView = sheetContent,
            accentHex = sheetAccentHex,
            wrapInScrollView = false,
            dragHeaderExtraPx = UiStyleHelper.dp(this, 58),
            canChildScrollUp = { true }
        )
        activeStampSheetDialog = sheetDialog

        val btnCloseSheet = Button(this).apply {
            text = if (en) "Close" else "Sulje"
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(this@MainActivity, 12f)
            setOnClickListener { sheetDialog.dismiss() }
        }
        sheetContent.addView(
            btnCloseSheet,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiStyleHelper.dp(this, 40)
            ).apply {
                topMargin = UiStyleHelper.dp(this@MainActivity, 6)
            }
        )

        fun revealForm() {
            if (sheetClosed || formRevealed || hasLoadError) return
            formRevealed = true
            loadingSpinner.visibility = View.GONE
            errorBox.visibility = View.GONE
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.animate()
                .alpha(1f)
                .setDuration(160L)
                .start()
        }

        val fallbackRevealRunnable = Runnable {
            if (!sheetClosed && !formRevealed && !hasLoadError && !isFinishing && !isDestroyed) {
                revealForm()
            }
        }

        fun showSheetError(message: String) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = true
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.INVISIBLE
            loadingSpinner.visibility = View.GONE
            errorMessageTv.text = message
            errorBox.visibility = View.VISIBLE
        }

        fun startSheetLoad(forceReauth: Boolean = false) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = false
            formRevealed = false
            errorBox.visibility = View.GONE
            loadingSpinner.visibility = View.VISIBLE
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.postDelayed(fallbackRevealRunnable, 3500L)

            sheetLoadJob?.cancel()
            sheetLoadJob = scope.launch {
                val needAuth = forceReauth || !NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)
                var authOk = true
                if (needAuth) {
                    authOk = try {
                        BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = forceReauth)
                    } catch (_: Exception) {
                        false
                    }
                }
                if (sheetClosed || isFinishing || isDestroyed) return@launch
                if (forceReauth && !authOk) {
                    showSheetError(
                        if (en) "Session expired – check login in Settings."
                        else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                    )
                    return@launch
                }
                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                sheetWebView.stopLoading()
                sheetWebView.loadUrl("$baseUrl/WorktimeStamping")
            }
        }

        btnRetrySheet.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            reauthAttempted = false
            startSheetLoad(forceReauth = false)
        }

        fun closeSheet(refreshNative: Boolean) {
            if (sheetClosed) return
            sheetClosed = true
            if (sheetDialog.isShowing) {
                sheetDialog.dismiss()
            }
            if (refreshNative && !isFinishing && !isDestroyed) {
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
                ensureNativeStampView().refreshFromNetwork()
            }
        }

        val sheetCssVars = when {
            isLightSheet -> ":root{" +
                "--vv-bg:#FFFFFF;--vv-card:#FFFFFF;--vv-card-alt:#F1F5F9;--vv-input:#F1F5F9;" +
                "--vv-btn:#E2E8F0;--vv-border:#E2E8F0;--vv-border-strong:#CBD5E1;--vv-hover:#E2E8F0;" +
                "--vv-text:#0F172A;--vv-text-sec:#334155;--vv-muted:#64748B;--vv-hint:#94A3B8;" +
                "--vv-accent:#0284C7;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +
                "--vv-danger-bg:#FEE2E2;--vv-danger-bd:#DC2626;--vv-danger-fg:#991B1B;" +
                "--vv-warn-bg:#FEF3C7;--vv-warn-bd:#D97706;--vv-warn-fg:#92400E;" +
                "--vv-ok-bg:#DCFCE7;--vv-ok-bd:#16A34A;--vv-ok-fg:#166534;" +
                "}"
            isAmoledSheet -> ":root{" +
                "--vv-bg:#0C1017;--vv-card:#0C1017;--vv-card-alt:#06080C;--vv-input:#06080C;" +
                "--vv-btn:#141B26;--vv-border:#1E293B;--vv-border-strong:#263447;--vv-hover:#1E293B;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +
                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "}"
            else -> ":root{" +
                "--vv-bg:#141E2C;--vv-card:#141E2C;--vv-card-alt:#0F1722;--vv-input:#0F1722;" +
                "--vv-btn:#1C2838;--vv-border:#253447;--vv-border-strong:#314359;--vv-hover:#253447;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +
                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "}"
        }

        val sheetFormCss = (sheetCssVars + """
            html, body {
                background-color: var(--vv-card) !important;
                background-image: none !important;
                color: var(--vv-text) !important;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif !important;
                margin: 0 !important;
                padding: 0 !important;
                overflow: hidden !important;
            }
            header, nav, footer, .drw-fog-of-war, .modal-backdrop, #waitPunch, .fog-of-war-punch, #wait, .fog-of-war {
                display: none !important;
            }
            #forgotStampPanel:not(.force-open) { display: none !important; }
            #forgotStampPanel.force-open:not(.minimized) {
                display: block !important;
                position: fixed !important;
                inset: 0 !important;
                z-index: 1050 !important;
                background-color: var(--vv-card) !important;
                border: none !important;
                border-radius: 0 !important;
                box-shadow: none !important;
                padding: 0 2px 10px 2px !important;
                margin: 0 !important;
                max-height: none !important;
                overflow-y: auto !important;
                -webkit-overflow-scrolling: touch !important;
                color: var(--vv-text) !important;
            }
            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,
            #forgotStampPanel .panel-heading, #forgotStampPanel .panel-footer,
            #forgotStampPanel .whitebox, #forgotStampPanel .box,
            #forgotStampPanel fieldset, #forgotStampPanel legend,
            #forgotStampPanel div, .modal div, .modal fieldset, .modal legend {
                background-color: transparent !important;
                background-image: none !important;
                border: none !important;
                box-shadow: none !important;
            }
            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,
            #forgotStampPanel .panel-heading, #forgotStampPanel .panel-footer,
            #forgotStampPanel .whitebox, #forgotStampPanel .box {
                padding: 0 !important;
                margin: 0 !important;
            }
            #forgotStampPanel h1, #forgotStampPanel h2, #forgotStampPanel h3, #forgotStampPanel h4,
            #forgotStampPanel hr, .modal hr,
            #cancelPunchForgottenButtonHeader, #forgotStampPanel button.close, #forgotStampPanel .close,
            #cancelPunchForgottenButton,
            .modal .modal-header, .modal button.close {
                display: none !important;
            }
            #forgotStampPanel .vv-current-stamp-box, .modal .vv-current-stamp-box, .vv-current-stamp-box {
                background-color: var(--vv-card-alt) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 12px !important;
                padding: 10px 12px !important;
                margin-bottom: 10px !important;
            }
            .vv-current-stamp-title {
                color: var(--vv-muted) !important;
                font-size: 11px !important;
                font-weight: 700 !important;
                letter-spacing: 0.05em !important;
                text-transform: uppercase !important;
                margin-bottom: 3px !important;
            }
            .vv-current-stamp-val {
                color: var(--vv-text) !important;
                font-size: 13.5px !important;
                font-weight: 700 !important;
            }
            .modal.in, .modal.show {
                display: block !important;
                position: fixed !important;
                inset: 0 !important;
                z-index: 1060 !important;
                background-color: var(--vv-card) !important;
                padding: 0 !important;
                overflow-y: auto !important;
            }
            .modal.in .modal-dialog, .modal.show .modal-dialog {
                margin: 0 !important;
                width: 100% !important;
                max-width: 100% !important;
            }
            .modal .modal-content {
                background-color: var(--vv-card) !important;
                border: none !important;
                border-radius: 0 !important;
                box-shadow: none !important;
                color: var(--vv-text) !important;
            }
            .modal .modal-body { padding: 0 2px 8px 2px !important; }
            .modal .modal-footer {
                background: transparent !important;
                border: none !important;
                padding: 10px 2px 4px 2px !important;
            }
            .forgotten-stamp-labels, #forgotStampPanel label, .modal label {
                color: var(--vv-muted) !important;
                font-size: 12.5px !important;
                font-weight: 600 !important;
                margin-top: 8px !important;
                margin-bottom: 4px !important;
                display: block !important;
            }
            #forgotStampPanel p, .modal p {
                color: var(--vv-text-sec) !important;
                font-size: 13px !important;
            }
            #dropdownMenu2, #dropdownMenuStampDirection,
            #forgotStampPanel input, #forgotStampPanel select, #forgotStampPanel textarea, #forgotStampPanel .form-control,
            .modal input, .modal select, .modal textarea, .modal .form-control {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
                box-shadow: none !important;
                font-size: 14px !important;
            }
            #dropdownMenu2, #dropdownMenuStampDirection {
                width: 100% !important;
                display: flex !important;
                justify-content: space-between !important;
                align-items: center !important;
                padding: 10px 12px !important;
                min-height: 42px !important;
            }
            #forgotStampPanel textarea, .modal textarea {
                padding: 10px 12px !important;
                min-height: 74px !important;
            }
            .k-widget, .k-dropdown-wrap, .k-picker-wrap, .k-numeric-wrap, .k-select, .k-input,
            .k-picker, .k-dropdownlist, .k-input-inner, .k-input-value-text {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border-color: var(--vv-border-strong) !important;
                border-radius: 12px !important;
            }
            .k-input-button {
                background-color: var(--vv-btn) !important;
                color: var(--vv-text) !important;
                border-left: 1px solid var(--vv-border-strong) !important;
            }
            .k-animation-container, .k-popup, .k-list-container, .k-list, .k-list-ul, .k-calendar, .k-time-list-wrapper {
                z-index: 10002 !important;
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
            }
            .k-calendar-header, .k-calendar-view, .k-calendar td, .k-calendar th {
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border-color: var(--vv-border) !important;
            }
            .k-calendar td.k-selected .k-link, .k-calendar td.k-state-selected .k-link {
                background-color: var(--vv-accent) !important;
                color: #FFFFFF !important;
            }
            .k-list .k-item, .k-list-item, .k-time-list .k-item {
                color: var(--vv-text) !important;
                background-color: var(--vv-card) !important;
                padding: 10px 12px !important;
            }
            .k-list .k-item:hover, .k-list .k-state-focused, .k-list .k-state-selected,
            .k-list-item:hover, .k-list-item.k-hover, .k-list-item.k-selected, .k-list-item.k-focus {
                background-color: var(--vv-hover) !important;
                color: var(--vv-text) !important;
            }
            .dropdown-menu {
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 12px !important;
                z-index: 10002 !important;
            }
            .dropdown-menu > li > a {
                color: var(--vv-text) !important;
                padding: 10px 14px !important;
            }
            .dropdown-menu > li > a:hover, .dropdown-menu > li > a:focus {
                background-color: var(--vv-hover) !important;
                color: var(--vv-text) !important;
            }
            #forgotStampPanel .pull-left, #forgotStampPanel .pull-right,
            .modal .pull-left, .modal .pull-right {
                float: none !important;
                width: 100% !important;
            }
            #forgotStampPanel .btn-primary, .modal .btn-primary, #savePunchForgottenButton {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin-top: 12px !important;
                padding: 12px 16px !important;
                min-height: 46px !important;
                border-radius: 12px !important;
                border: none !important;
                background: linear-gradient(180deg, #16A34A, #15803D) !important;
                color: #FFFFFF !important;
                font-size: 15px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }
            #deletePunchForgottenButton,
            #forgotStampPanel .btn-danger,
            .modal .btn-danger,
            #forgotStampPanel button[id*="delete" i],
            .modal button[id*="delete" i],
            #forgotStampPanel a[id*="delete" i],
            .modal a[id*="delete" i] {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin-top: 8px !important;
                padding: 11px 16px !important;
                min-height: 42px !important;
                border-radius: 12px !important;
                background: var(--vv-danger-bg) !important;
                border: 1px solid var(--vv-danger-bd) !important;
                color: var(--vv-danger-fg) !important;
                font-size: 14px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }
            .alert-danger { background-color: var(--vv-danger-bg) !important; border-color: var(--vv-danger-bd) !important; color: var(--vv-danger-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
            .alert-warning { background-color: var(--vv-warn-bg) !important; border-color: var(--vv-warn-bd) !important; color: var(--vv-warn-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
            .alert-success { background-color: var(--vv-ok-bg) !important; border-color: var(--vv-ok-bd) !important; color: var(--vv-ok-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }
        """).trimIndent()
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\\", "\\\\")
            .replace("'", "\\'")

        sheetWebView.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onFormReady() {
                    runOnUiThread { revealForm() }
                }

                @JavascriptInterface
                fun onSheetClose(refreshNative: Boolean) {
                    runOnUiThread { closeSheet(refreshNative) }
                }
            },
            "SheetBridge"
        )

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(sheetWebView, true)

        sheetWebView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()?.lowercase()
                    ?: return super.shouldInterceptRequest(view, request)
                if (url.contains("amplitude") || url.contains("eligibility.")) {
                    return WebResourceResponse("application/javascript", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (BLOCKED_CSS_PATTERNS.any { url.contains(it) }) {
                    return WebResourceResponse("text/css", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val code = error?.errorCode ?: 0
                if (code == -1 || code == ERROR_UNKNOWN) return
                showSheetError(
                    if (en) "Could not load stamp form – check your internet connection."
                    else "Lomakkeen lataus epäonnistui – tarkista verkkoyhteys."
                )
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val status = errorResponse?.statusCode ?: 0
                if (status == 401 || status == 403) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }
                if (status >= 400) {
                    showSheetError(
                        if (en) "Server error (HTTP $status). Please try again."
                        else "Palvelinvirhe (HTTP $status). Yritä hetken kuluttua uudelleen."
                    )
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || sheetClosed || hasLoadError || isFinishing || isDestroyed) return

                if (url.contains("/Login/", ignoreCase = true)) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }

                if (!url.contains("/WorktimeStamping", ignoreCase = true)) {
                    view?.loadUrl("$baseUrl/WorktimeStamping")
                    return
                }

                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
                val openActionJs = if (isEdit && rowIdDigits.isNotEmpty()) {
                    """
                    window._vvIsEditMode = true;
                    window._vvEditTriggered = false;
                    function triggerEditRow() {
                        if (window._vvEditTriggered) return true;
                        var rows = document.querySelectorAll('#table-latest-stamps tbody tr, #table-latest-stamps tr');
                        for (var ri = 0; ri < rows.length; ri++) {
                            var tr = rows[ri];
                            var inp = tr.querySelector('input[name^="RowID_"]');
                            var cell = tr.querySelector('td.punching-rowid-col');
                            var rowVal = inp ? (inp.value || '').trim() : (cell ? (cell.textContent || '').trim() : '');
                            var meta = (tr.getAttribute('onclick') || '') + ' ' + (tr.getAttribute('data-id') || '') + ' ' + (tr.id || '');
                            if (rowVal === '$rowIdDigits' || meta.indexOf('$rowIdDigits') !== -1) {
                                window._vvEditTriggered = true;
                                tr.click();
                                return true;
                            }
                        }
                        if (typeof window.getStampEditModal === 'function') {
                            try {
                                window._vvEditTriggered = true;
                                window.getStampEditModal($rowIdDigits);
                                return true;
                            } catch(e) {
                                window._vvEditTriggered = false;
                            }
                        }
                        return false;
                    }
                    triggerEditRow();
                    setTimeout(triggerEditRow, 150);
                    setTimeout(triggerEditRow, 400);
                    """.trimIndent()
                } else {
                    """
                    window._vvIsEditMode = false;
                    try {
                        var pInit = getPanel();
                        var hasFields = pInit && pInit.querySelectorAll('input, select, textarea, button').length > 0;
                        if (hasFields) {
                            forceShowPanel();
                        } else {
                            if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane();
                            var fb = document.getElementById('forgottenStampButton');
                            if (fb) fb.click();
                            setTimeout(forceShowPanel, 150);
                            setTimeout(forceShowPanel, 450);
                        }
                    } catch(e) {}
                    """.trimIndent()
                }

                val initJs = """
                    (function() {
                        var st = document.getElementById('vv-sheet-theme');
                        if (!st) {
                            st = document.createElement('style');
                            st.id = 'vv-sheet-theme';
                            (document.head || document.documentElement).appendChild(st);
                        }
                        st.textContent = '$sheetFormCss';

                        window._vvSheetCloseSent = false;
                        window._vvSheetSeenOpen = false;
                        window._vvSheetReadySent = false;
                        window._vvSheetOpenedAt = Date.now();

                        function getPanel() {
                            return document.getElementById('forgotStampPanel') || document.querySelector('[id*="forgotStampPanel" i], [id*="ForgotStampPanel" i]');
                        }
                        function isVis(el) {
                            if (!el) return false;
                            if (el.classList.contains('minimized') || el.classList.contains('hidden') || el.classList.contains('hide')) return false;
                            var cs = window.getComputedStyle(el);
                            return cs && cs.display !== 'none' && cs.visibility !== 'hidden' && parseFloat(cs.opacity || '1') > 0;
                        }
                        function hasOpenModal() {
                            var ms = document.querySelectorAll('.modal');
                            for (var i = 0; i < ms.length; i++) {
                                var m = ms[i];
                                if (m.id && m.id.toLowerCase().indexOf('session') !== -1) continue;
                                if ((m.classList.contains('in') || m.classList.contains('show')) && isVis(m)) return true;
                            }
                            return false;
                        }
                        function hideCancelButtons(rootEl) {
                            if (!rootEl) return;
                            var hrs = rootEl.querySelectorAll('hr');
                            for (var h = 0; h < hrs.length; h++) {
                                hrs[h].style.setProperty('display', 'none', 'important');
                            }
                            var headings = rootEl.querySelectorAll('h1, h2, h3, h4, h5, p, div, span, strong, b');
                            for (var k = 0; k < headings.length; k++) {
                                var el = headings[k];
                                if (el.children && el.children.length > 0) continue;
                                var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                                var low = t.toLowerCase();
                                if (low === 'lisää leimaus' || low === 'add stamp' || low === 'uusi leimaus' || low === 'new stamp' || low === 'muokkaa leimausta' || low === 'edit stamp') {
                                    el.style.setProperty('display', 'none', 'important');
                                } else if ((low === 'nykyinen leimaus' || low === 'current stamp') && !el.getAttribute('data-vv-cur-styled')) {
                                    el.setAttribute('data-vv-cur-styled', '1');
                                    var next = el.nextElementSibling;
                                    if (next && next.parentNode) {
                                        var box = document.createElement('div');
                                        box.className = 'vv-current-stamp-box';
                                        el.className = 'vv-current-stamp-title';
                                        next.className = 'vv-current-stamp-val';
                                        el.parentNode.insertBefore(box, el);
                                        box.appendChild(el);
                                        box.appendChild(next);
                                    }
                                }
                            }
                            var btns = rootEl.querySelectorAll('button, input[type="button"], a.btn');
                            for (var i = 0; i < btns.length; i++) {
                                var lbl = (btns[i].innerText || btns[i].value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    btns[i].style.setProperty('display', 'none', 'important');
                                } else if (lbl === 'poista' || lbl === 'delete' || lbl === 'ta bort') {
                                    btns[i].classList.add('btn-danger');
                                }
                            }
                        }
                        function notifyReady() {
                            if (window._vvSheetReadySent) return;
                            window._vvSheetReadySent = true;
                            if (window.SheetBridge && typeof window.SheetBridge.onFormReady === 'function') {
                                window.SheetBridge.onFormReady();
                            }
                        }
                        function notifyClose(refreshNative) {
                            if (window._vvSheetCloseSent) return;
                            window._vvSheetCloseSent = true;
                            if (window.SheetBridge && typeof window.SheetBridge.onSheetClose === 'function') {
                                window.SheetBridge.onSheetClose(!!refreshNative);
                            }
                        }
                        function forceShowPanel() {
                            var p = getPanel();
                            if (p) {
                                p.classList.remove('minimized', 'hidden', 'hide');
                                p.classList.add('force-open');
                                p.style.display = 'block';
                                hideCancelButtons(p);
                                window._vvSheetSeenOpen = true;
                                notifyReady();
                            }
                        }

                        if (typeof window.openForgottenStampPane === 'function' && !window._vvSheetOpenWrap) {
                            window._vvSheetOpenWrap = true;
                            var origOpen = window.openForgottenStampPane;
                            window.openForgottenStampPane = function() {
                                var r = origOpen.apply(this, arguments);
                                forceShowPanel();
                                return r;
                            };
                        }
                        if (typeof window.closeForgottenStampPane === 'function' && !window._vvSheetCloseWrap) {
                            window._vvSheetCloseWrap = true;
                            var origClose = window.closeForgottenStampPane;
                            window.closeForgottenStampPane = function() {
                                var r = origClose.apply(this, arguments);
                                if (window._vvSheetSeenOpen && (Date.now() - window._vvSheetOpenedAt) > 650) {
                                    notifyClose(true);
                                }
                                return r;
                            };
                        }
                        if (window.jQuery && !window._vvSheetJqBound) {
                            window._vvSheetJqBound = true;
                            try {
                                window.jQuery(document).on('shown.bs.modal', '.modal', function() {
                                    hideCancelButtons(this);
                                    window._vvSheetSeenOpen = true;
                                    window._vvSheetOpenedAt = Date.now();
                                    notifyReady();
                                });
                                window.jQuery(document).on('hidden.bs.modal', '.modal', function() {
                                    if (window._vvSheetSeenOpen && !window._vvSheetCloseSent) {
                                        notifyClose(true);
                                    }
                                });
                            } catch(e) {}
                        }
                        if (document.body && !document.body._vvSheetObs && typeof MutationObserver !== 'undefined') {
                            document.body._vvSheetObs = true;
                            new MutationObserver(function() {
                                if (window._vvSheetCloseSent) return;
                                if (hasOpenModal()) {
                                    var mVis = document.querySelector('.modal.in, .modal.show');
                                    hideCancelButtons(mVis);
                                    window._vvSheetSeenOpen = true;
                                    notifyReady();
                                    return;
                                }
                                var p = getPanel();
                                if (p && p.classList.contains('force-open') && isVis(p)) {
                                    hideCancelButtons(p);
                                    window._vvSheetSeenOpen = true;
                                    notifyReady();
                                    return;
                                }
                                if (window._vvSheetSeenOpen && (Date.now() - window._vvSheetOpenedAt) > 650) {
                                    notifyClose(true);
                                }
                            }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style'] });
                        }

                        $openActionJs
                        setTimeout(function() {
                            if (hasOpenModal()) {
                                hideCancelButtons(document.querySelector('.modal.in, .modal.show'));
                                window._vvSheetSeenOpen = true;
                                notifyReady();
                            } else if (!window._vvIsEditMode) {
                                forceShowPanel();
                            }
                        }, 220);
                        setTimeout(function() {
                            if (!window._vvSheetReadySent) {
                                if (hasOpenModal()) {
                                    hideCancelButtons(document.querySelector('.modal.in, .modal.show'));
                                    window._vvSheetSeenOpen = true;
                                    notifyReady();
                                } else if (!window._vvIsEditMode) {
                                    forceShowPanel();
                                    notifyReady();
                                }
                            }
                        }, 700);
                    })();
                """.trimIndent()
                view?.evaluateJavascript(initJs, null)
            }
        }

        sheetDialog.setOnDismissListener {
            sheetClosed = true
            sheetLoadJob?.cancel()
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            if (activeStampSheetDialog === sheetDialog) {
                activeStampSheetDialog = null
            }
            try {
                CookieManager.getInstance().flush()
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
            } catch (_: Exception) {
            }
            try {
                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)
                sheetWebView.stopLoading()
                sheetWebView.destroy()
            } catch (_: Exception) {
            }
        }

        sheetDialog.show()
        startSheetLoad(forceReauth = false)
    }

    private fun applyAppThemeColors() {
        val isLight = UiStyleHelper.isLight(this)
        val bg = Color.parseColor(UiStyleHelper.bgHex(this))
        val bar = Color.parseColor(UiStyleHelper.barHex(this))
        val divider = Color.parseColor(UiStyleHelper.hairlineHex(this))
        val card = Color.parseColor(UiStyleHelper.cardHex(this))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(this))
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(this))

        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = bg
            window.navigationBarColor = bar
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }
        rootContentFrame?.setBackgroundColor(bg)
        activityRootView?.setBackgroundColor(bg)
        contentContainerView?.setBackgroundColor(bg)
        webViewHost.setBackgroundColor(bg)
        webViewSlot.setBackgroundColor(bg)
        webOverlayHeader.setBackgroundColor(card)
        txtWebOverlayTitle.setTextColor(primaryColor)
        btnWebOverlayBack.setTextColor(accentColor)
        nativeStampContainer.setBackgroundColor(bg)
        nativeShiftsContainer.setBackgroundColor(bg)
        nativeRequestsContainer.setBackgroundColor(bg)
        bottomNavDividerView?.setBackgroundColor(divider)
        bottomNavBarView?.setBackgroundColor(bar)

        btnNavSettings.setTextColor(mutedColor)
        TextViewCompat.setCompoundDrawableTintList(btnNavSettings, ColorStateList.valueOf(mutedColor))

        btnNavClose.setBackgroundResource(if (isLight) R.drawable.nav_btn_close_light else R.drawable.nav_btn_close)
        val closeTint = Color.parseColor(if (isLight) "#DC2626" else "#F87171")
        TextViewCompat.setCompoundDrawableTintList(btnNavClose, ColorStateList.valueOf(closeTint))

        lastActiveNavBtn?.let { setActiveTab(it) }

        lastAppliedThemeKey = UiStyleHelper.themeCacheKey(this)
        webView?.setBackgroundColor(bg)
        transitionOverlay?.setBackgroundColor(bg)
        transitionScrim?.setBackgroundColor(ColorUtils.setAlphaComponent(bg, 102))
        transitionSpinner?.indeterminateTintList = ColorStateList.valueOf(accentColor)
        nativeStampView?.applyThemeColors()
        nativeShiftsView?.applyThemeColors()
        nativeRequestsView?.applyThemeColors()
    }

    private fun animateTabReveal(target: View) {
        target.animate().cancel()
        target.alpha = 0.25f
        target.visibility = View.VISIBLE
        target.animate()
            .alpha(1f)
            .setDuration(120L)
            .start()
    }

    private fun getBaseUrl(): String = UrlNormalizer.getSavedBaseUrl(this)

    private fun updateDemoBanner() {
        val isDemo = DemoModeHelper.isDemoEnabled(this)
        val en = DemoModeHelper.isEnglish(this)
        bannerDemoMode.visibility = if (isDemo) View.VISIBLE else View.GONE
        bannerDemoMode.text = if (en) {
            "DEMO MODE ACTIVE – Try stamping, shifts & notifications"
        } else {
            "DEMOTILA AKTIIVINEN – Kokeile leimausta, vuoroja ja ilmoituksia"
        }
        btnNavStamp.text = if (en) "Stamp" else "Leimaus"
        btnNavRequests.text = if (en) "Requests" else "Toiveet"
        btnNavShifts.text = if (en) "Shifts" else "Vuorot"
        btnNavSettings.text = if (en) "Settings" else "Asetukset"
    }

    private fun ensureTransitionOverlay(): FrameLayout {
        transitionOverlay?.let { overlay ->
            syncOverlayBoundsToWebView(overlay)
            return overlay
        }

        val rootContent = rootContentFrame as FrameLayout
        val overlayBg = Color.parseColor(UiStyleHelper.bgHex(this))
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(overlayBg)
            alpha = 0f
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }

        val snap = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            alpha = 1f
            visibility = View.GONE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val blur = RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP)
                    setRenderEffect(blur)
                } catch (_: Exception) {}
            }
        }
        overlay.addView(
            snap,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        snapshotView = snap

        val scrim = View(this).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(overlayBg, 102))
        }
        transitionScrim = scrim
        overlay.addView(
            scrim,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val progressBar = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(UiStyleHelper.accentHex(this@MainActivity)))
        }
        transitionSpinner = progressBar
        val spinnerParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
        }
        overlay.addView(progressBar, spinnerParams)

        rootContent.addView(overlay, FrameLayout.LayoutParams(webViewSlot.width, webViewSlot.height))
        syncOverlayBoundsToWebView(overlay)
        webViewSlot.post { syncOverlayBoundsToWebView(overlay) }
        transitionOverlay = overlay
        return overlay
    }

    private fun syncOverlayBoundsToWebView(overlay: FrameLayout) {
        if (webViewSlot.width <= 0 || webViewSlot.height <= 0) return
        val rootContent = rootContentFrame ?: return
        val webLoc = IntArray(2)
        val rootLoc = IntArray(2)
        webViewSlot.getLocationInWindow(webLoc)
        rootContent.getLocationInWindow(rootLoc)

        val lp = overlay.layoutParams as FrameLayout.LayoutParams
        val left = webLoc[0] - rootLoc[0]
        val top = webLoc[1] - rootLoc[1]
        if (lp.width != webViewSlot.width || lp.height != webViewSlot.height || lp.leftMargin != left || lp.topMargin != top) {
            lp.width = webViewSlot.width
            lp.height = webViewSlot.height
            lp.leftMargin = left
            lp.topMargin = top
            overlay.layoutParams = lp
        }
    }

    private fun recycleSnapshotBitmap() {
        snapshotView?.setImageDrawable(null)
        snapshotView?.visibility = View.GONE
        try {
            snapshotBitmap?.let {
                if (!it.isRecycled) it.recycle()
            }
        } catch (_: Exception) {}
        snapshotBitmap = null
    }

    private fun startSnapshotTransition(onReady: (() -> Unit)? = null) {
        if (!isWebOverlayOpen && webViewHost.visibility != View.VISIBLE) {
            onReady?.invoke()
            return
        }
        val overlay = ensureTransitionOverlay()
        overlay.animate().cancel()
        webViewSlot.removeCallbacks(transitionFallbackRunnable)
        webViewSlot.postDelayed(transitionFallbackRunnable, 6500L)

        val wv = webView
        if (!isTransitionActive) {
            isTransitionActive = true
            recycleSnapshotBitmap()

            if (wv != null && wv.width > 0 && wv.height > 0 && wv.alpha > 0.5f && webViewHost.visibility == View.VISIBLE) {
                try {
                    val bitmap = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.RGB_565)
                    val canvas = Canvas(bitmap)
                    wv.draw(canvas)
                    snapshotBitmap = bitmap
                    snapshotView?.setImageBitmap(bitmap)
                    snapshotView?.visibility = View.VISIBLE
                } catch (_: Exception) {
                    recycleSnapshotBitmap()
                }
            }

            overlay.alpha = 1f
            overlay.visibility = View.VISIBLE
            wv?.alpha = 0f
            webViewSlot.post { syncOverlayBoundsToWebView(overlay) }

            if (onReady != null) {
                webViewSlot.post { onReady() }
            }
        } else {
            onReady?.invoke()
        }
    }

    private fun endSnapshotTransition() {
        webViewSlot.removeCallbacks(transitionFallbackRunnable)
        webView?.alpha = 1f
        isTransitionActive = false

        val overlay = transitionOverlay ?: return
        overlay.animate().cancel()
        overlay.alpha = 0f
        overlay.visibility = View.GONE
        recycleSnapshotBitmap()
    }

    private fun navigateToTab(tab: Tab, triggerOnShow: Boolean = true) {
        currentTab = tab
        isWebOverlayOpen = false
        pendingOverlayUrl = null
        dashboardRedirectCount = 0
        isAutoSubmittingLogin = false
        navigationToken++
        navigateJob?.cancel()
        sessionRecoveryJob?.cancel()
        updateDemoBanner()

        when (tab) {
            Tab.STAMP -> setActiveTab(btnNavStamp)
            Tab.REQUESTS -> setActiveTab(btnNavRequests)
            Tab.SHIFTS -> setActiveTab(btnNavShifts)
        }

        endSnapshotTransition()
        webView?.stopLoading()
        webOverlayHeader.visibility = View.GONE
        webViewHost.visibility = View.GONE

        showNativeTabContainer(tab, animate = true)

        when (tab) {
            Tab.STAMP -> {
                val stampView = ensureNativeStampView()
                if (pendingAction == Action.STAMP_IN || pendingAction == Action.STAMP_OUT) {
                    val wantIn = (pendingAction == Action.STAMP_IN)
                    pendingAction = Action.NONE
                    stampView.performAutoStamp(wantIn) {
                        if (!isFinishing && !isDestroyed) finishAndRemoveTask()
                    }
                } else if (triggerOnShow) {
                    stampView.onShow(forceNetwork = false)
                }
            }
            Tab.SHIFTS -> {
                val shiftsView = ensureNativeShiftsView()
                if (triggerOnShow) {
                    shiftsView.onShow(forceNetwork = false)
                }
            }
            Tab.REQUESTS -> {
                val reqView = ensureNativeRequestsView()
                if (triggerOnShow) {
                    reqView.onShow(forceNetwork = false)
                }
            }
        }
    }

    private fun setupBottomBar() {
        btnNavStamp.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.STAMP)
        }
        btnNavStamp.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            pendingAction = Action.NONE
            navigateToTab(Tab.STAMP, triggerOnShow = false)
            ensureNativeStampView().refreshFromNetwork()
            Toast.makeText(
                this,
                if (DemoModeHelper.isEnglish(this)) "Refreshing stamping state…" else "Päivitetään leimaustilaa…",
                Toast.LENGTH_SHORT
            ).show()
            true
        }

        btnNavRequests.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.REQUESTS)
        }
        btnNavRequests.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            pendingAction = Action.NONE
            navigateToTab(Tab.REQUESTS, triggerOnShow = false)
            ensureNativeRequestsView().refreshAfterWebEdit()
            Toast.makeText(
                this,
                if (DemoModeHelper.isEnglish(this)) "Refreshing requests…" else "Päivitetään toiveita…",
                Toast.LENGTH_SHORT
            ).show()
            true
        }

        btnNavShifts.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.SHIFTS)
        }
        btnNavShifts.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            pendingAction = Action.NONE
            navigateToTab(Tab.SHIFTS, triggerOnShow = false)
            ensureNativeShiftsView().jumpToCurrentMonth()
            Toast.makeText(
                this,
                if (DemoModeHelper.isEnglish(this)) "Jumped to current month" else "Siirrytty kuluvaan kuukauteen",
                Toast.LENGTH_SHORT
            ).show()
            true
        }

        btnNavSettings.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            endSnapshotTransition()
            SettingsDialogHelper.showSettingsDialog(
                context = this,
                onManualSync = { startCalendarSync() },
                onManageChanges = { CalendarChangeTracker.showManageChangesDialog(this) },
                onTestNotification = { mins -> triggerTestReminderNotification(mins) },
                onSaved = {
                    lastThemedUrl = null
                    lastThemedColorKey = null
                    applyAppThemeColors()
                    CalendarSyncHelper.scheduleShiftReminders(this)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
                    ShiftWidgetProvider.updateAllWidgets(this)
                    QuickStampTileService.requestTileUpdate(this)
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                }
            )
        }

        btnNavClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            finishAndRemoveTask()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isWebOverlayOpen) {
                        closeWebOverlay(refreshNative = true)
                        return
                    }
                    when (currentTab) {
                        Tab.SHIFTS -> {
                            val shiftsView = nativeShiftsView
                            if (shiftsView != null && !shiftsView.isOnCurrentMonth()) {
                                shiftsView.jumpToCurrentMonth()
                            } else {
                                navigateToTab(Tab.STAMP)
                            }
                        }
                        Tab.REQUESTS -> {
                            navigateToTab(Tab.STAMP)
                        }
                        Tab.STAMP -> {
                            moveTaskToBack(true)
                        }
                    }
                }
            }
        )
    }

    private fun triggerTestReminderNotification(overrideMinutes: Int? = null) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reminderMins = (overrideMinutes ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTestNotifMinutes = reminderMins
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        pendingTestNotifMinutes = null
        val en = DemoModeHelper.isEnglish(this)
        val timeStr = LocalTime.now().plusMinutes(reminderMins.toLong()).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = if (en) "Morning Shift (Test notification)" else "Aamuvuoro (Testi-ilmoitus)",
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + reminderMins * 60_000L
        )
    }

    private fun setActiveTab(activeBtn: Button) {
        lastActiveNavBtn = activeBtn
        val isLight = UiStyleHelper.isLight(this)
        val activeBg = if (isLight) R.drawable.nav_btn_active_light else R.drawable.nav_btn_active
        val activeText = Color.parseColor(UiStyleHelper.textStrongHex(this))
        val activeIcon = Color.parseColor(UiStyleHelper.accentHex(this))
        val inactiveColor = Color.parseColor(UiStyleHelper.textMutedHex(this))
        val activeIconTint = ColorStateList.valueOf(activeIcon)
        val inactiveIconTint = ColorStateList.valueOf(inactiveColor)
        val tabs = listOf(btnNavStamp, btnNavRequests, btnNavShifts)
        for (btn in tabs) {
            if (btn == activeBtn) {
                btn.setBackgroundResource(activeBg)
                btn.setTextColor(activeText)
                btn.setTypeface(null, Typeface.BOLD)
                TextViewCompat.setCompoundDrawableTintList(btn, activeIconTint)
            } else {
                btn.setBackgroundResource(R.drawable.nav_btn_inactive)
                btn.setTextColor(inactiveColor)
                btn.setTypeface(null, Typeface.NORMAL)
                TextViewCompat.setCompoundDrawableTintList(btn, inactiveIconTint)
            }
        }
    }

    private fun showSyncCompletionFeedback(
        syncCalendar: Boolean,
        calId: Long?,
        changes: List<CalendarChangeItem>,
        shiftCount: Int,
        isDemo: Boolean
    ) {
        if (isFinishing || isDestroyed) return
        val en = DemoModeHelper.isEnglish(this)
        when {
            syncCalendar && calId == null -> {
                val msg = if (isDemo) {
                    if (en) "Calendar permission or calendar missing" else "Kalenterioikeus tai kalenteri puuttuu"
                } else {
                    if (en) "Shifts fetched ($shiftCount), but no calendar is selected" else "Vuorot haettu ($shiftCount kpl), mutta kalenteria ei ole valittu"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
            changes.isNotEmpty() -> {
                val summary = CalendarChangeTracker.formatSummary(changes)
                val msg = if (isDemo) {
                    if (en) "Calendar changes: $summary" else "Kalenterimuutokset: $summary"
                } else {
                    if (en) "Calendar updated: $summary" else "Kalenteria päivitetty: $summary"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                CalendarChangeTracker.showManageChangesDialog(this)
            }
            else -> {
                val msg = when {
                    isDemo && syncCalendar -> if (en) "Demo shifts are already up to date in calendar" else "Demovuorot ovat jo ajan tasalla kalenterissa"
                    isDemo -> if (en) "Demo shifts and reminders updated ($shiftCount shifts)" else "Demovuorot ja muistutukset päivitetty ($shiftCount vuoroa)"
                    syncCalendar -> if (en) "Calendar is up to date ($shiftCount shifts)" else "Kalenteri on ajan tasalla ($shiftCount vuoroa)"
                    else -> if (en) "Shifts and reminders updated ($shiftCount shifts)" else "Työvuorot ja muistutukset päivitetty ($shiftCount vuoroa)"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startCalendarSync(allowPermissionPrompt: Boolean = true) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", true)
        if (allowPermissionPrompt && syncCalendar) {
            val missingCal = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
            if (missingCal) {
                requestPermissionsIfMissing(
                    needCalendar = true,
                    needNotifications = true,
                    requestCode = REQ_PERMS_MANUAL_SYNC
                )
                return
            }
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            scope.launch(Dispatchers.IO) {
                val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(this@MainActivity)
                CalendarSyncHelper.saveCachedShifts(this@MainActivity, demoShifts)
                val changes = if (syncCalendar && calId != null) {
                    CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, demoShifts)
                } else {
                    prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                    emptyList()
                }
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)

                withContext(Dispatchers.Main) {
                    showSyncCompletionFeedback(
                        syncCalendar = syncCalendar,
                        calId = calId,
                        changes = changes,
                        shiftCount = demoShifts.size,
                        isDemo = true
                    )
                }
            }
            return
        }

        val baseUrl = getBaseUrl()
        val en = DemoModeHelper.isEnglish(this)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                this,
                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (BackgroundAuthHelper.isCredentialBlocked(this)) {
            Toast.makeText(
                this,
                if (en) "Login failed – please check username and password in Settings" else "Kirjautuminen epäonnistui – tarkista käyttäjätunnus ja salasana asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val now = LocalDate.now()
        val nextMonth = now.plusMonths(1)
        val urls = listOf(
            "$baseUrl/Calendar/Month?month=${now.monthValue}&year=${now.year}",
            "$baseUrl/Calendar/Month?month=${nextMonth.monthValue}&year=${nextMonth.year}"
        )

        Toast.makeText(
            this,
            if (en) "Syncing shifts..." else "Synkronoidaan työvuoroja...",
            Toast.LENGTH_SHORT
        ).show()

        scope.launch {
            val fetchedPages = BackgroundAuthHelper.fetchAuthenticatedPages(this@MainActivity, urls)
            if (isFinishing || isDestroyed) return@launch
            if (fetchedPages != null && fetchedPages.size == 2) {
                processSyncedCalendarPages(fetchedPages)
            } else {
                pendingAction = Action.SYNC_CALENDAR
                syncStep = 0
                collectedCalendarHtml.clear()
                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                ensureWebView().loadUrl(urls[0])
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = false)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val notifId = intent?.getIntExtra("NOTIF_ID", -1) ?: -1
        if (notifId > 0) {
            intent?.removeExtra("NOTIF_ID")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }

        if (intent?.getBooleanExtra("AUTO_STAMP", false) == true) {
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val isTest = intent.getBooleanExtra("IS_TEST", false)
            intent.removeExtra("AUTO_STAMP")
            intent.removeExtra("IS_TEST")

            if (isTest) {
                val en = DemoModeHelper.isEnglish(this)
                val dir = if (en) (if (isEnding) "Out" else "In") else (if (isEnding) "Ulos" else "Sisään")
                val msg = if (en) "Test notification ($dir): No real stamp was performed" else "Testi-ilmoitus ($dir): Oikeaa leimausta ei suoritettu"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                return
            }

            pendingAction = if (isEnding) Action.STAMP_OUT else Action.STAMP_IN
            val autoMsg = if (DemoModeHelper.isEnglish(this)) "Performing automatic stamp..." else "Suoritetaan automaattinen leimaus..."
            Toast.makeText(this, autoMsg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNeededPermissionsForSettings() {
        if (DemoModeHelper.isDemoEnabled(this)) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val needCalendar = prefs.getBoolean("sync_calendar_enabled", true)
        val needNotifications = prefs.getBoolean("shift_reminders_enabled", true) ||
            prefs.getBoolean("forgotten_stamp_guard_enabled", true) ||
            prefs.getBoolean("track_requests", true) ||
            needCalendar
        requestPermissionsIfMissing(
            needCalendar = needCalendar,
            needNotifications = needNotifications,
            requestCode = REQ_PERMS_ON_SAVE
        )
    }

    private fun requestPermissionsIfMissing(
        needCalendar: Boolean,
        needNotifications: Boolean,
        requestCode: Int
    ) {
        val perms = mutableListOf<String>()
        if (needCalendar) {
            perms.add(Manifest.permission.READ_CALENDAR)
            perms.add(Manifest.permission.WRITE_CALENDAR)
        }
        if (needNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), requestCode)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_PERMS_ON_SAVE -> {
                if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                    CalendarSyncHelper.scheduleShiftReminders(this)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(this)
                    val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val syncEnabled = prefs.getBoolean("sync_calendar_enabled", true)
                    val calGranted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.READ_CALENDAR
                    ) == PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.WRITE_CALENDAR
                        ) == PackageManager.PERMISSION_GRANTED
                    val neverSyncedCal = prefs.getLong("last_calendar_sync_ms", 0L) <= 0L
                    if (calGranted &&
                        syncEnabled &&
                        !DemoModeHelper.isDemoEnabled(this) &&
                        (neverSyncedCal || !CalendarSyncHelper.hasCachedShifts(this)) &&
                        getBaseUrl().isNotEmpty()
                    ) {
                        ShiftReminderReceiver.triggerImmediateSync(this)
                    }
                }
            }
            REQ_PERMS_TEST_NOTIF -> {
                val mins = pendingTestNotifMinutes
                pendingTestNotifMinutes = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification(mins)
                }
            }
            REQ_PERMS_MANUAL_SYNC -> {
                startCalendarSync(allowPermissionPrompt = false)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: WebView) {
        val bgColor = Color.parseColor(UiStyleHelper.bgHex(this))
        wv.setBackgroundColor(bgColor)
        (wv.parent as? View)?.setBackgroundColor(bgColor)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
        }
        wv.webChromeClient = WebChromeClient()

        wv.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onSessionExpired() {
                    runOnUiThread {
                        handleWebSessionExpired()
                    }
                }

                @JavascriptInterface
                fun onSessionExpiringSoon() {
                    runOnUiThread {
                        handleWebSessionExpiringSoon()
                    }
                }

                @JavascriptInterface
                fun onOpenUrl(targetUrl: String, title: String) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && targetUrl.isNotBlank()) {
                            openWebOverlayUrl(targetUrl, title)
                        }
                    }
                }
            },
            "SessionBridge"
        )

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val url = uri.toString()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val allowedHost = try {
                        Uri.parse(getBaseUrl()).host
                    } catch (_: Exception) {
                        null
                    }
                    val reqHost = uri.host
                    val isInternal = (!reqHost.isNullOrBlank() && (reqHost.endsWith(".numeronwfm.com", ignoreCase = true) || reqHost.endsWith(".numeronwfm.fi", ignoreCase = true))) ||
                        (!allowedHost.isNullOrBlank() && reqHost.equals(allowedHost, ignoreCase = true))
                    if (isInternal) {
                        if (request.isForMainFrame &&
                            isWebOverlayOpen &&
                            pendingAction != Action.SYNC_CALENDAR &&
                            (url.contains("/PersonRequests/List", ignoreCase = true) ||
                                url.contains("/Calendar/Month", ignoreCase = true))
                        ) {
                            closeWebOverlay(refreshNative = true)
                            return true
                        }
                        if (request.isForMainFrame &&
                            url.contains("/InfraDashboard", ignoreCase = true) &&
                            dashboardRedirectCount < 2
                        ) {
                            dashboardRedirectCount++
                            startSnapshotTransition()
                            view?.loadUrl(resolveResumeUrl(getBaseUrl()))
                            return true
                        }
                        startSnapshotTransition()
                        return false
                    }
                    if (request.isForMainFrame) {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    return false
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                lastThemedUrl = null
                startSnapshotTransition()
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()?.lowercase()
                    ?: return super.shouldInterceptRequest(view, request)

                if (url.contains("amplitude") || url.contains("eligibility.")) {
                    return WebResourceResponse(
                        "application/javascript",
                        "UTF-8",
                        ByteArrayInputStream(ByteArray(0))
                    )
                }

                if (BLOCKED_CSS_PATTERNS.any { url.contains(it) }) {
                    return WebResourceResponse(
                        "text/css",
                        "UTF-8",
                        ByteArrayInputStream(ByteArray(0))
                    )
                }

                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                if (url != null) {
                    injectDarkTheme(view, forceDomInit = false)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    val code = error?.errorCode ?: 0
                    // -1 = net::ERR_ABORTED (tapahtuu normaalisti kun käyttäjä vaihtaa välilehteä kesken latauksen)
                    if (code == -1 || code == ERROR_UNKNOWN) return
                    isAutoSubmittingLogin = false
                    endSnapshotTransition()
                    val desc = error?.description?.toString().orEmpty()
                    val en = DemoModeHelper.isEnglish(this@MainActivity)
                    Toast.makeText(
                        this@MainActivity,
                        if (en) "Page load error ($code): $desc" else "Sivun latausvirhe ($code): $desc",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true) {
                    val status = errorResponse?.statusCode ?: 0
                    if (status == 401 || status == 403) {
                        handleWebSessionExpired()
                        return
                    }
                    endSnapshotTransition()
                    if (status >= 400) {
                        val en = DemoModeHelper.isEnglish(this@MainActivity)
                        Toast.makeText(
                            this@MainActivity,
                            if (en) "Server error HTTP $status" else "Palvelinvirhe HTTP $status",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || isFinishing || isDestroyed) return
                val pageNavToken = navigationToken

                if (isWebOverlayOpen &&
                    pendingAction != Action.SYNC_CALENDAR &&
                    (url.contains("/PersonRequests/List", ignoreCase = true) ||
                        url.contains("/Calendar/Month", ignoreCase = true))
                ) {
                    closeWebOverlay(refreshNative = true)
                    return
                }

                injectDarkTheme(view, forceDomInit = true)
                if (url.contains("/Login/", ignoreCase = true) ||
                    url.contains("/WorktimeStamping", ignoreCase = true) ||
                    isAutoSubmittingLogin
                ) {
                    CookieManager.getInstance().flush()
                }
                if (!url.contains("/Login/", ignoreCase = true) && !url.contains("/InfraDashboard", ignoreCase = true)) {
                    dashboardRedirectCount = 0
                }
                if (!url.contains("/Login/", ignoreCase = true)) {
                    SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, getBaseUrl())
                    webLoginAttemptFingerprint = ""
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                }

                when {
                    url.contains("/Login/LogOff", ignoreCase = true) -> {
                        isAutoSubmittingLogin = true
                        startSnapshotTransition()
                        wv.loadUrl("${getBaseUrl()}/Login/Login")
                        return
                    }
                    url.contains("/Login/Login", ignoreCase = true) -> {
                        isAutoSubmittingLogin = true
                        startSnapshotTransition()
                        handleAutoLogin()
                        return
                    }
                    url.contains("/InfraDashboard", ignoreCase = true) && dashboardRedirectCount < 2 -> {
                        dashboardRedirectCount++
                        startSnapshotTransition()
                        wv.loadUrl(resolveResumeUrl(getBaseUrl()))
                        return
                    }
                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen && pendingAction != Action.SYNC_CALENDAR) setActiveTab(btnNavStamp)
                    }
                    url.contains("/PersonRequests", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen && pendingAction != Action.SYNC_CALENDAR) setActiveTab(btnNavRequests)
                    }
                    url.contains("/Calendar", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen && pendingAction != Action.SYNC_CALENDAR) setActiveTab(btnNavShifts)
                        handleCalendarPage()
                    }
                    pendingAction == Action.STAMP_IN || pendingAction == Action.STAMP_OUT -> {
                        isAutoSubmittingLogin = false
                        wv.loadUrl("${getBaseUrl()}/WorktimeStamping")
                        return
                    }
                    else -> {
                        isAutoSubmittingLogin = false
                    }
                }

                val revealDelay = if (url.contains("/Calendar", ignoreCase = true)) 120L else 60L
                view?.postDelayed({
                    if (!isFinishing && !isDestroyed && !isAutoSubmittingLogin && pageNavToken == navigationToken) {
                        endSnapshotTransition()
                    }
                }, revealDelay)
            }
        }
    }

    private fun injectDarkTheme(view: WebView?, forceDomInit: Boolean = false) {
        val currentUrl = view?.url
        val nowMs = System.currentTimeMillis()

        val themePrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val morningRgb = themePrefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = themePrefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = themePrefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        fun rgbToHex(rgb: Int): String = String.format(Locale.US, "#%06X", 0xFFFFFF and rgb)
        val morningBg = rgbToHex(morningRgb)
        val eveningBg = rgbToHex(eveningRgb)
        val nightBg = rgbToHex(nightRgb)
        val isLightWeb = UiStyleHelper.isLight(this)
        val isAmoledWeb = UiStyleHelper.isAmoled(this)
        val themeKey = UiStyleHelper.themeCacheKey(this)
        val colorCacheKey = "$themeKey|$morningBg|$eveningBg|$nightBg"

        if (!forceDomInit &&
            !currentUrl.isNullOrEmpty() &&
            currentUrl == lastThemedUrl &&
            colorCacheKey == lastThemedColorKey &&
            (nowMs - lastThemedAtMs) < 1500L
        ) {
            return
        }
        lastThemedUrl = currentUrl
        lastThemedColorKey = colorCacheKey
        lastThemedAtMs = nowMs

        val cssVars = when {
            isLightWeb -> ":root{" +
                "--vv-bg:#F4F6FA;--vv-card:#FFFFFF;--vv-card-alt:#F1F5F9;--vv-input:#FFFFFF;" +
                "--vv-btn:#E2E8F0;--vv-border:#CBD5E1;--vv-border-strong:#94A3B8;--vv-hover:#E2E8F0;" +
                "--vv-text:#0F172A;--vv-text-sec:#334155;--vv-muted:#64748B;--vv-hint:#94A3B8;" +
                "--vv-accent:#0284C7;--vv-primary:#0284C7;--vv-primary-fg:#FFFFFF;--vv-knob:#FFFFFF;" +
                "--vv-fog:rgba(15,23,42,0.42);--vv-shadow:0 10px 25px rgba(15,23,42,0.16);" +
                "--vv-danger-bg:#FEE2E2;--vv-danger-bd:#DC2626;--vv-danger-fg:#991B1B;" +
                "--vv-warn-bg:#FEF3C7;--vv-warn-bd:#D97706;--vv-warn-fg:#92400E;" +
                "--vv-ok-bg:#DCFCE7;--vv-ok-bd:#16A34A;--vv-ok-fg:#166534;" +
                "--vv-info-bg:#E0F2FE;--vv-info-bd:#0284C7;--vv-info-fg:#075985;" +
                "}"
            isAmoledWeb -> ":root{" +
                "--vv-bg:#000000;--vv-card:#0C1017;--vv-card-alt:#06080C;--vv-input:#06080C;" +
                "--vv-btn:#141B26;--vv-border:#1E293B;--vv-border-strong:#2A394A;--vv-hover:#1E293B;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#1982C4;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +
                "--vv-fog:rgba(0,0,0,0.75);--vv-shadow:0 10px 25px rgba(0,0,0,0.65);" +
                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "--vv-info-bg:#1E3A5F;--vv-info-bd:#38BDF8;--vv-info-fg:#E0F2FE;" +
                "}"
            else -> ":root{" +
                "--vv-bg:#0B111A;--vv-card:#141E2C;--vv-card-alt:#1E293B;--vv-input:#0F1722;" +
                "--vv-btn:#1C2838;--vv-border:#2A394A;--vv-border-strong:#37475A;--vv-hover:#2A394A;" +
                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +
                "--vv-accent:#38BDF8;--vv-primary:#1982C4;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +
                "--vv-fog:rgba(0,0,0,0.65);--vv-shadow:0 10px 25px rgba(0,0,0,0.5);" +
                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +
                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +
                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +
                "--vv-info-bg:#1E3A5F;--vv-info-bd:#38BDF8;--vv-info-fg:#E0F2FE;" +
                "}"
        }
        val listSickBg = if (isLightWeb) "#FEE2E2" else "#3F1D24"
        val listVacBg = if (isLightWeb) "#DCFCE7" else "#122B22"

        val baseCss = cachedSafeDarkCss ?: """
            /* === 1. PERUSRUNKO JA PIILOTETTAVAT ELEMENTIT === */
            html, body {
                background-color: var(--vv-bg) !important;
                background-image: none !important;
                color: var(--vv-text) !important;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif !important;
                margin: 0 !important;
                padding: 0 !important;
            }
            header, nav.navbar, footer, .footer, .copyright, .loginnav, .bottom-nav, .fade-in-box, .fade-out-box {
                display: none !important;
            }
            .container, .container-fluid {
                padding: 12px !important;
                width: 100% !important;
                max-width: 100% !important;
            }
            h1, h2, h3, h4, .h1, .h2, .h3, .h4 {
                color: var(--vv-text) !important;
                font-size: 20px !important;
                font-weight: 600 !important;
                margin-top: 4px !important;
                margin-bottom: 12px !important;
            }
            .container h1, .container-fluid h1, .container .h1, .container-fluid .h1 {
                display: none !important;
            }
            label, span, p, div { color: inherit; }
            a { color: var(--vv-accent) !important; }
            hr { border-top: 1px solid var(--vv-border) !important; }

            /* === 2. KORTIT, SYÖTTÖKENTÄT, PAINIKKEET JA MODAALIT === */
            .panel, .panel-default, .whitebox, .card, .box, .panel-footer, .form-actions {
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 12px !important;
                color: var(--vv-text) !important;
                box-shadow: none !important;
                margin-bottom: 14px !important;
            }
            .panel-body { padding: 14px !important; }
            .panel-heading, .modal-header, .modal-footer {
                background-color: var(--vv-card-alt) !important;
                border-color: var(--vv-border) !important;
                color: var(--vv-text) !important;
            }
            .modal-content {
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border-strong) !important;
                color: var(--vv-text) !important;
            }
            input, select, textarea, .form-control, .k-textbox {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
                box-shadow: none !important;
            }
            input[type="checkbox"], input[type="radio"] {
                accent-color: var(--vv-primary) !important;
                width: 18px !important;
                height: 18px !important;
            }
            input::placeholder, textarea::placeholder { color: var(--vv-hint) !important; }
            .btn, .btn-default {
                background-color: var(--vv-btn) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
                padding: 8px 14px !important;
                font-weight: 500 !important;
            }
            .btn-primary {
                background-color: var(--vv-primary) !important;
                border-color: var(--vv-primary) !important;
                color: var(--vv-primary-fg) !important;
                font-weight: 600 !important;
            }
            .btn-text, .btn-link {
                background-color: transparent !important;
                border: none !important;
                color: var(--vv-accent) !important;
                padding: 6px 0 !important;
            }
            .dropdown-menu {
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
            }
            .dropdown-menu > li > a {
                color: var(--vv-text) !important;
                padding: 8px 14px !important;
            }
            .dropdown-menu > li > a:hover, .dropdown-menu > li > a:focus {
                background-color: var(--vv-hover) !important;
                color: var(--vv-text) !important;
            }
            .dropdown-header { color: var(--vv-muted) !important; }
            .alert-danger { background-color: var(--vv-danger-bg) !important; border-color: var(--vv-danger-bd) !important; color: var(--vv-danger-fg) !important; }
            .alert-warning { background-color: var(--vv-warn-bg) !important; border-color: var(--vv-warn-bd) !important; color: var(--vv-warn-fg) !important; }
            .alert-success { background-color: var(--vv-ok-bg) !important; border-color: var(--vv-ok-bd) !important; color: var(--vv-ok-fg) !important; }
            .alert-info { background-color: var(--vv-info-bg) !important; border-color: var(--vv-info-bd) !important; color: var(--vv-info-fg) !important; }
            .modal-header .close, .alert .close, button.close {
                color: var(--vv-text) !important;
                text-shadow: none !important;
                opacity: 0.85 !important;
            }

            /* === 3. KIRJAUTUMISSIVU (/Login/Login) === */
            .content { padding: 16px !important; float: none !important; margin: 0 auto !important; }
            .blurbox h1 {
                display: block !important;
                text-align: center !important;
                font-size: 28px !important;
                font-weight: 700 !important;
                margin: 28px 0 20px 0 !important;
                color: var(--vv-text) !important;
            }
            .whitebox { padding: 20px !important; margin: 0 auto !important; }
            .whitebox img, .whitebox hr { display: none !important; }
            #LoginForm .form-group { margin-bottom: 14px !important; }
            #LoginForm .pull-left, #LoginForm .pull-right { margin-bottom: 12px !important; font-size: 13px !important; }
            #LoginForm input[type="submit"] { margin-top: 8px !important; padding: 12px !important; font-size: 16px !important; }

            /* === 4. KENDO-VALITSIMET === */
            #wait, .container .fog-of-war { display: none !important; }
            .k-widget, .k-dropdown-wrap, .k-picker-wrap, .k-numeric-wrap, .k-select, .k-input,
            .k-picker, .k-dropdownlist, .k-input-inner, .k-input-value-text {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border-color: var(--vv-border-strong) !important;
            }
            .k-input-button {
                background-color: var(--vv-btn) !important;
                color: var(--vv-text) !important;
                border-left: 1px solid var(--vv-border-strong) !important;
            }
            .k-list-container, .k-list, .k-animation-container, .k-popup, .k-list-ul, .k-calendar, .k-time-list-wrapper {
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border) !important;
            }
            .k-calendar-header, .k-calendar-view, .k-calendar td, .k-calendar th {
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border-color: var(--vv-border) !important;
            }
            .k-calendar td.k-selected .k-link, .k-calendar td.k-state-selected .k-link {
                background-color: var(--vv-primary) !important;
                color: var(--vv-primary-fg) !important;
            }
            .k-list .k-item, .k-list-item, .k-time-list .k-item {
                color: var(--vv-text) !important;
                background-color: var(--vv-card) !important;
                padding: 10px 12px !important;
            }
            .k-list .k-item:hover, .k-list .k-state-focused, .k-list .k-state-selected,
            .k-list-item:hover, .k-list-item.k-hover, .k-list-item.k-selected, .k-list-item.k-focus {
                background-color: var(--vv-hover) !important;
                color: var(--vv-text) !important;
            }

            /* === 5. TOIVEEN LISÄYS JA MUOKKAUS (/PersonRequests/Edit) === */
            .select2-container { width: 100% !important; }
            .select2-container--default .select2-selection--single {
                background-color: var(--vv-input) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
                height: 40px !important;
                display: flex !important;
                align-items: center !important;
            }
            .select2-container--default .select2-selection--single .select2-selection__rendered {
                color: var(--vv-text) !important;
                line-height: 38px !important;
                padding-left: 12px !important;
                padding-right: 30px !important;
            }
            .select2-container--default .select2-selection--single .select2-selection__placeholder { color: var(--vv-hint) !important; }
            .select2-container--default .select2-selection--single .select2-selection__arrow { height: 38px !important; right: 8px !important; }
            .select2-container--default .select2-selection--single .select2-selection__arrow b { border-color: var(--vv-muted) transparent transparent transparent !important; }
            .select2-dropdown {
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
                color: var(--vv-text) !important;
            }
            .select2-search--dropdown .select2-search__field {
                background-color: var(--vv-input) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 6px !important;
            }
            .select2-results__option { background-color: var(--vv-card) !important; color: var(--vv-text) !important; padding: 10px 12px !important; }
            .select2-container--default .select2-results__option--highlighted[aria-selected],
            .select2-container--default .select2-results__option--highlighted { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }
            .select2-container--default .select2-results__option[aria-selected="true"] { background-color: var(--vv-btn) !important; color: var(--vv-accent) !important; }
            #FullDaySwitch, #SeriesRequestSwitch {
                min-width: 54px !important;
                height: 28px !important;
                border-radius: 14px !important;
                position: relative !important;
            }
            #FullDaySwitch:not(.active), #SeriesRequestSwitch:not(.active) { background-color: var(--vv-btn) !important; border-color: var(--vv-border-strong) !important; }
            #FullDaySwitch.active, #SeriesRequestSwitch.active { background-color: var(--vv-primary) !important; border-color: var(--vv-accent) !important; }
            #FullDaySwitch::after, #SeriesRequestSwitch::after {
                content: "" !important;
                position: absolute !important;
                top: 3px !important;
                left: 4px !important;
                width: 20px !important;
                height: 20px !important;
                border-radius: 50% !important;
                background-color: var(--vv-knob) !important;
                transition: left 0.15s ease !important;
            }
            #FullDaySwitch.active::after, #SeriesRequestSwitch.active::after { left: 28px !important; }
            .bootstrap-datetimepicker-widget, .bootstrap-datetimepicker-widget.dropdown-menu {
                background-color: var(--vv-card) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
            }
            .bootstrap-datetimepicker-widget table td, .bootstrap-datetimepicker-widget table th {
                color: var(--vv-text) !important;
                background-color: transparent !important;
            }
            .bootstrap-datetimepicker-widget table td.day:hover,
            .bootstrap-datetimepicker-widget table td.hour:hover,
            .bootstrap-datetimepicker-widget table td.minute:hover,
            .bootstrap-datetimepicker-widget table th:hover { background-color: var(--vv-hover) !important; color: var(--vv-text) !important; }
            .bootstrap-datetimepicker-widget table td.active,
            .bootstrap-datetimepicker-widget table td.active:hover { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }
            .bootstrap-datetimepicker-widget table td.old,
            .bootstrap-datetimepicker-widget table td.new { color: var(--vv-hint) !important; }
            .input-group-addon {
                background-color: var(--vv-btn) !important;
                border: 1px solid var(--vv-border-strong) !important;
                color: var(--vv-accent) !important;
                border-radius: 0 8px 8px 0 !important;
            }
            .vismaicon-datepicker::before { content: "📅" !important; font-style: normal !important; }
            .vismaicon-time::before { content: "🕒" !important; font-style: normal !important; }
            .editPageContainer table { width: 100% !important; }
            .editPageContainer td { padding-right: 6px !important; }
            #InfoTextArea { width: 100% !important; }
            .FooterPanel { display: flex !important; flex-direction: column !important; gap: 8px !important; }
            .FooterPanel .SubmitButton:not(.hidden) { width: 100% !important; margin: 0 !important; padding: 12px !important; }

            /* === 6. KALENTERIN PÄIVÄLUETTELO (/Calendar/List) === */
            .schedule-content, .schedule-header, .mobile-calendar-header, .calendar-week-header, .week-navigation-bar {
                background-color: var(--vv-bg) !important;
                background-image: none !important;
                box-shadow: none !important;
            }
            .schedule-content > div:first-child {
                background-color: var(--vv-card) !important;
                background-image: none !important;
                box-shadow: none !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 14px !important;
                padding: 10px 14px !important;
                margin-bottom: 10px !important;
            }
            .schedule-content #calendar-content {
                height: calc(100vh - 135px) !important;
                overflow-y: auto !important;
                -webkit-overflow-scrolling: touch !important;
            }
            .schedule-week-separator { margin: 10px 0 8px 0 !important; padding: 4px 2px !important; border-bottom: 1px solid var(--vv-border) !important; }
            .schedule-week-separator-text { color: var(--vv-accent) !important; font-size: 12.5px !important; font-weight: 700 !important; text-transform: uppercase !important; letter-spacing: 0.05em !important; }
            .schedule-day-container { background-color: var(--vv-card) !important; border: 1px solid var(--vv-border) !important; border-radius: 16px !important; padding: 14px !important; margin-bottom: 10px !important; }
            .schedule-day-container.vv-target-day { border-color: var(--vv-accent) !important; box-shadow: inset 3px 0 0 var(--vv-accent) !important; }
            .vv-other-req-row {
                display: flex !important;
                align-items: center !important;
                justify-content: space-between !important;
                gap: 8px !important;
                padding: 6px 0 !important;
                border-top: 1px solid var(--vv-border) !important;
            }
            .vv-other-req-count {
                background-color: var(--vv-btn) !important;
                color: var(--vv-accent) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 99px !important;
                padding: 2px 9px !important;
                font-size: 12px !important;
                font-weight: 700 !important;
            }
            .schedule-day-information { display: flex !important; align-items: center !important; margin-bottom: 8px !important; padding-bottom: 6px !important; border-bottom: 1px solid var(--vv-border) !important; }
            .schedule-day { color: var(--vv-muted) !important; font-size: 12px !important; font-weight: 700 !important; letter-spacing: 0.04em !important; }
            .schedule-day-date { color: var(--vv-text) !important; font-size: 14px !important; font-weight: 700 !important; }
            .schedule-item-container {
                display: flex !important;
                align-items: stretch !important;
                background-color: var(--vv-card-alt) !important;
                border: 1px solid var(--vv-border) !important;
                border-left: 4px solid var(--vv-accent) !important;
                border-radius: 8px !important;
                padding: 10px !important;
                margin-bottom: 8px !important;
            }
            .schedule-item-container.schedule-item-absence { border-left-color: #F59E0B !important; }
            .schedule-item-container.schedule-item-request { border-left-color: #8B5CF6 !important; }
            .schedule-item-container.schedule-item-opportunity { border-left-color: #10B981 !important; }
            .schedule-item-color-bar, .schedule-item-icon-td, .clear-float { display: none !important; }
            .schedule-item-content { width: 100% !important; }
            .schedule-item-body { display: flex !important; flex-direction: column !important; gap: 4px !important; }
            .schedule-item-times { color: var(--vv-accent) !important; font-size: 15px !important; font-weight: 700 !important; }
            .schedule-item-description-table { width: 100% !important; }
            .schedule-item-description-heading { color: var(--vv-text) !important; font-size: 14px !important; font-weight: 600 !important; }
            .schedule-item-description-subheading { color: var(--vv-muted) !important; font-size: 12px !important; margin-top: 2px !important; }
            .schedule-day-content > div[style*="max-height"] { max-height: none !important; margin-top: 6px !important; }
            .schedule-add-button { display: inline-block !important; color: var(--vv-accent) !important; font-size: 13px !important; font-weight: 600 !important; padding: 4px 0 !important; cursor: pointer !important; }
            .schedule-add-options { margin-top: 6px !important; display: flex !important; gap: 8px !important; }
            .schedule-option-link { background-color: var(--vv-btn) !important; border: 1px solid var(--vv-border-strong) !important; border-radius: 6px !important; padding: 6px 10px !important; font-size: 13px !important; text-decoration: none !important; }
            .mobileAddDiv { display: flex !important; justify-content: space-between !important; align-items: center !important; margin-top: 10px !important; padding: 4px 0 !important; }
            .mobileAddButton, .filterButton {
                background-color: var(--vv-btn) !important;
                color: var(--vv-text) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 8px !important;
                padding: 8px 14px !important;
                text-decoration: none !important;
                display: inline-block !important;
            }
            #mobileViewDropdown { margin-top: 8px !important; }
        """.trimIndent()
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .also { cachedSafeDarkCss = it }

        val safeCss = cssVars + baseCss

        val js = """
            (function() {
                var style = document.getElementById('custom-dark-theme');
                if (!style) {
                    style = document.createElement('style');
                    style.id = 'custom-dark-theme';
                }
                var targetParent = document.head || document.documentElement;
                if (targetParent && style.parentNode !== targetParent) {
                    targetParent.appendChild(style);
                }
                if (style.getAttribute('data-vv-colors') !== '$colorCacheKey' || !style.textContent) {
                    style.setAttribute('data-vv-colors', '$colorCacheKey');
                    style.textContent = '$safeCss';
                }

                // === ISTUNNON VANHENEMISEN VALVONTA ===
                if (!window._sessionWatchInstalled) {
                    window._sessionWatchInstalled = true;
                    function checkSessionModal() {
                        if (window._sessionExpiredHandled) return;
                        var expired = false;
                        var soonModal = null;
                        var candidates = document.querySelectorAll('#session-expired-modal, #sessionExpiredModal, #SessionExpiredModal, #session-expiring-soon-modal, .modal, [role="dialog"]');
                        for (var i = 0; i < candidates.length; i++) {
                            var m = candidates[i];
                            var st = window.getComputedStyle(m);
                            var vis = (m.offsetParent !== null) || (st && st.display !== 'none' && st.visibility !== 'hidden' && parseFloat(st.opacity || '1') > 0);
                            if (!vis) continue;
                            var idLow = (m.id || '').toLowerCase();
                            var txt = (m.innerText || m.textContent || '').toLowerCase();
                            if (idLow === 'session-expired-modal' || idLow === 'sessionexpiredmodal' || txt.indexOf('istunto vanhentunut') !== -1 || txt.indexOf('session expired') !== -1) {
                                expired = true;
                                break;
                            }
                            if (idLow === 'session-expiring-soon-modal' || txt.indexOf('istunto päättyy pian') !== -1) {
                                soonModal = m;
                            }
                        }
                        if (expired) {
                            window._sessionExpiredHandled = true;
                            if (window.SessionBridge && typeof window.SessionBridge.onSessionExpired === 'function') {
                                window.SessionBridge.onSessionExpired();
                            } else {
                                window.location.href = '/Login/Login';
                            }
                        } else if (soonModal && !window._sessionExpiringHandled) {
                            window._sessionExpiringHandled = true;
                            try {
                                if (typeof window.HideSessionExpirationSoonNotify === 'function') {
                                    window.HideSessionExpirationSoonNotify();
                                }
                                if (window.jQuery) {
                                    window.jQuery(soonModal).modal('hide');
                                } else {
                                    soonModal.style.display = 'none';
                                }
                            } catch (_err) {}
                            if (window.SessionBridge && typeof window.SessionBridge.onSessionExpiringSoon === 'function') {
                                window.SessionBridge.onSessionExpiringSoon();
                            }
                        }
                    }
                    window._vvCheckSessionModal = checkSessionModal;
                    checkSessionModal();
                }
                if (window._vvCheckSessionModal && document.body && !document.body._vvSessionObs && typeof MutationObserver !== 'undefined') {
                    document.body._vvSessionObs = true;
                    new MutationObserver(window._vvCheckSessionModal).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] });
                }

                // === AJAX- JA FETCH-ISTUNTOVALVONTA ===
                if (!window._ajaxSessionGuardInstalled) {
                    window._ajaxSessionGuardInstalled = true;
                    function triggerSessionRefreshOnce() {
                        if (window._sessionExpiredHandled) return;
                        window._sessionExpiredHandled = true;
                        if (window.SessionBridge && typeof window.SessionBridge.onSessionExpired === 'function') {
                            window.SessionBridge.onSessionExpired();
                        }
                    }
                    if (window.XMLHttpRequest) {
                        var origSend = XMLHttpRequest.prototype.send;
                        XMLHttpRequest.prototype.send = function() {
                            this.addEventListener('load', function() {
                                try {
                                    var respUrl = (this.responseURL || '').toLowerCase();
                                    var bodyText = (typeof this.responseText === 'string') ? this.responseText : '';
                                    if (this.status === 401 || this.status === 403 || respUrl.indexOf('/login') !== -1 || bodyText.indexOf('id="LoginForm"') !== -1) {
                                        triggerSessionRefreshOnce();
                                    }
                                } catch (_err) {}
                            });
                            return origSend.apply(this, arguments);
                        };
                    }
                    if (typeof window.fetch === 'function') {
                        var origFetch = window.fetch;
                        window.fetch = function() {
                            return origFetch.apply(this, arguments).then(function(response) {
                                try {
                                    var rUrl = (response && response.url ? response.url : '').toLowerCase();
                                    if (response && (response.status === 401 || response.status === 403 || rUrl.indexOf('/login') !== -1)) {
                                        triggerSessionRefreshOnce();
                                    }
                                } catch (_err) {}
                                return response;
                            });
                        };
                    }
                }

                // === PÄIVÄLUETTELON (/Calendar/List) SIISTINTÄ JA VÄRIKOODAUS ===
                if (window.location.pathname.toLowerCase().indexOf('/calendar/list') !== -1) {
                    var ignoreRegex = /^(vapaa|vapaapäivä|arkipyhä|arkipyhävapaa|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|ei\s+(suunniteltuja\s+töitä|(työ)?vuoroa))(?=$|[\s,.:;!?()\-–—])/i;
                    function parseTargetDateAttr() {
                        try {
                            var m = (window.location.search || '').match(/[?&]date=([^&]+)/i);
                            if (!m) return '';
                            var decoded = decodeURIComponent(m[1]).split(' ')[0];
                            var parts = decoded.split('/');
                            if (parts.length === 3) {
                                return parseInt(parts[0], 10) + '-' + parseInt(parts[1], 10) + '-' + parseInt(parts[2], 10);
                            }
                        } catch (_e) {}
                        return '';
                    }
                    function styleListView() {
                        var listHeaders = document.querySelectorAll('.schedule-header, .mobile-calendar-header, .calendar-week-header, .week-navigation-bar');
                        for (var c = 0; c < listHeaders.length; c++) {
                            listHeaders[c].style.setProperty('background', 'var(--vv-card)', 'important');
                            listHeaders[c].style.setProperty('background-image', 'none', 'important');
                            listHeaders[c].style.setProperty('box-shadow', 'none', 'important');
                        }
                        var absBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-absence:not([data-vv-done])');
                        for (var i = 0; i < absBoxes.length; i++) {
                            var box = absBoxes[i];
                            box.setAttribute('data-vv-done', '1');
                            var heading = box.querySelector('.schedule-item-description-heading');
                            var title = heading ? (heading.textContent || '').replace(/^\d+\s*/, '').replace(/\s+/g, ' ').trim() : '';
                            if (heading && title) heading.textContent = title;
                            if (!title || ignoreRegex.test(title)) {
                                box.style.display = 'none';
                            } else if (/sairaus|hoitovapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listSickBg', 'important');
                                box.style.setProperty('border-left-color', '#EF4444', 'important');
                            } else if (/loma|säästövapaa|lomarahavapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listVacBg', 'important');
                                box.style.setProperty('border-left-color', '#22C55E', 'important');
                            }
                        }
                        var workBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-work');
                        for (var j = 0; j < workBoxes.length; j++) {
                            var wHead = workBoxes[j].querySelector('.schedule-item-description-heading');
                            if (wHead && !wHead.getAttribute('data-vv-cleaned')) {
                                wHead.setAttribute('data-vv-cleaned', '1');
                                wHead.textContent = (wHead.textContent || '').replace(/^\d+\s*/, '').replace(/\s+/g, ' ').trim();
                            }
                            var ltEl = workBoxes[j].querySelector('.schedule-item-times');
                            var m = (ltEl ? (ltEl.textContent || '') : '').match(/(\d{1,2}):(\d{2})\s*[-–—]\s*(\d{1,2}):(\d{2})/);
                            if (m) {
                                var sMin = parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
                                var eMin = parseInt(m[3], 10) * 60 + parseInt(m[4], 10);
                                var col = (eMin < sMin || sMin >= 20 * 60 || sMin < 4 * 60) ? '$nightBg' : (sMin >= 11 * 60 + 30 ? '$eveningBg' : '$morningBg');
                                workBoxes[j].style.setProperty('border-left-color', col, 'important');
                            }
                        }
                        cleanOtherRequestsSections();
                        var targetDateAttr = parseTargetDateAttr();
                        if (targetDateAttr && !window._vvListScrolled) {
                            var targetCard = document.querySelector('div.schedule-day-container[date="' + targetDateAttr + '"]');
                            if (targetCard) {
                                window._vvListScrolled = true;
                                targetCard.classList.add('vv-target-day');
                                setTimeout(function() {
                                    try { targetCard.scrollIntoView({ block: 'start', behavior: 'smooth' }); } catch (_se) {}
                                }, 120);
                            }
                        }
                    }
                    function cleanOtherRequestsSections() {
                        var otherHeadRegex = /^(muiden\s+esittämät\s+toiveet|other\s+(employees['’]?\s+)?requests|requests\s+(made\s+)?by\s+others|andras\s+önskemål)/i;
                        var wishBtnRegex = /^(toivo|request|önska)(\.\.\.|…)?$/i;
                        var dayCards = document.querySelectorAll('div.schedule-day-container');
                        for (var d = 0; d < dayCards.length; d++) {
                            var dayCard = dayCards[d];
                            var leaves = dayCard.querySelectorAll('h1, h2, h3, h4, h5, p, div, span, strong, b, label, th, td');
                            for (var i = 0; i < leaves.length; i++) {
                                var el = leaves[i];
                                if (el.children && el.children.length > 0) continue;
                                var rawTxt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                                if (!otherHeadRegex.test(rawTxt)) continue;

                                var cleanTxt = rawTxt.replace(/(osastolla|in\s+unit|på\s+avdelning)\s+\d+\s+/i, '$1 ');
                                if (cleanTxt !== rawTxt) {
                                    el.textContent = cleanTxt;
                                }

                                var sectionBox = el.parentElement;
                                while (sectionBox && sectionBox !== dayCard && sectionBox.parentElement && sectionBox.parentElement !== dayCard) {
                                    if (sectionBox.parentElement.querySelector('.schedule-day-information, .schedule-item-work, .schedule-item-absence')) {
                                        break;
                                    }
                                    sectionBox = sectionBox.parentElement;
                                }
                                if (!sectionBox || sectionBox === dayCard) {
                                    sectionBox = el.parentElement;
                                }
                                if (!sectionBox) continue;

                                var actionBtns = sectionBox.querySelectorAll('a, button, input[type="button"]');
                                var keptRows = 0;
                                var processedBtns = 0;

                                for (var b = 0; b < actionBtns.length; b++) {
                                    var btn = actionBtns[b];
                                    var bTxt = (btn.innerText || btn.value || '').replace(/\s+/g, ' ').trim();
                                    if (!wishBtnRegex.test(bTxt)) continue;
                                    processedBtns++;

                                    var rowEl = btn.parentElement;
                                    var foundCountEl = null;
                                    while (rowEl && rowEl !== sectionBox) {
                                        var btnsInRow = 0;
                                        var subBtns = rowEl.querySelectorAll('a, button, input[type="button"]');
                                        for (var sb = 0; sb < subBtns.length; sb++) {
                                            var sbTxt = (subBtns[sb].innerText || subBtns[sb].value || '').replace(/\s+/g, ' ').trim();
                                            if (wishBtnRegex.test(sbTxt)) btnsInRow++;
                                        }
                                        if (btnsInRow > 1) {
                                            rowEl = null;
                                            break;
                                        }
                                        var candLeaves = rowEl.querySelectorAll('div, span, p, td, label, strong, b');
                                        for (var cl = 0; cl < candLeaves.length; cl++) {
                                            var leaf = candLeaves[cl];
                                            if (leaf.contains(btn) || btn.contains(leaf)) continue;
                                            if (leaf.children && leaf.children.length > 0) continue;
                                            var numStr = (leaf.innerText || leaf.textContent || '').replace(/[()\s]/g, '');
                                            if (/^\d+$/.test(numStr)) {
                                                foundCountEl = leaf;
                                                break;
                                            }
                                        }
                                        if (foundCountEl) break;
                                        rowEl = rowEl.parentElement;
                                    }

                                    if (rowEl && foundCountEl) {
                                        var cnt = parseInt((foundCountEl.innerText || foundCountEl.textContent || '').replace(/[()\s]/g, ''), 10);
                                        if (cnt === 0) {
                                            rowEl.style.setProperty('display', 'none', 'important');
                                        } else {
                                            keptRows++;
                                            rowEl.classList.add('vv-other-req-row');
                                            foundCountEl.classList.add('vv-other-req-count');
                                        }
                                    } else {
                                        var prev1 = btn.previousElementSibling;
                                        var prev2 = prev1 ? prev1.previousElementSibling : null;
                                        var p1Num = prev1 ? (prev1.innerText || prev1.textContent || '').replace(/[()\s]/g, '') : '';
                                        if (prev1 && /^\d+$/.test(p1Num)) {
                                            if (parseInt(p1Num, 10) === 0) {
                                                btn.style.setProperty('display', 'none', 'important');
                                                prev1.style.setProperty('display', 'none', 'important');
                                                if (prev2 && prev2 !== el) {
                                                    prev2.style.setProperty('display', 'none', 'important');
                                                }
                                            } else {
                                                keptRows++;
                                                prev1.classList.add('vv-other-req-count');
                                            }
                                        }
                                    }
                                }

                                if (processedBtns > 0 && keptRows === 0) {
                                    sectionBox.style.setProperty('display', 'none', 'important');
                                }
                            }
                        }
                    }
                    if (!window._vvListReqIntercept) {
                        window._vvListReqIntercept = true;
                        document.addEventListener('click', function(ev) {
                            var a = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;
                            if (!a) return;
                            var href = a.href || '';
                            if (href.toLowerCase().indexOf('/personrequests/edit') !== -1 && window.SessionBridge && typeof window.SessionBridge.onOpenUrl === 'function') {
                                ev.preventDefault();
                                ev.stopPropagation();
                                window.SessionBridge.onOpenUrl(href, '');
                            }
                        }, true);
                    }
                    var isStylingList = false;
                    function runStyleListSafe() {
                        if (isStylingList) return;
                        isStylingList = true;
                        try {
                            styleListView();
                        } finally {
                            isStylingList = false;
                        }
                    }
                    runStyleListSafe();
                    if (document.body && !document.body._vvListMutObs && typeof MutationObserver !== 'undefined') {
                        document.body._vvListMutObs = true;
                        new MutationObserver(function() {
                            runStyleListSafe();
                        }).observe(document.body, { childList: true, subtree: true });
                    }
                }
            })();
        """.trimIndent()

        view?.evaluateJavascript(js, null)
    }

    private fun handleAutoLogin(attempt: Int = 0) {
        if (isFinishing || isDestroyed || !isAutoSubmittingLogin) return
        val baseUrl = getBaseUrl()
        val rawUser = SecureCredentialManager.getUsername(this) ?: ""
        val rawPass = SecureCredentialManager.getPassword(this) ?: ""
        if (rawUser.isEmpty() || rawPass.isEmpty()) {
            isAutoSubmittingLogin = false
            endSnapshotTransition()
            return
        }
        if (BackgroundAuthHelper.isCredentialBlocked(this)) {
            isAutoSubmittingLogin = false
            endSnapshotTransition()
            return
        }
        val fp = BackgroundAuthHelper.computeCredentialFingerprint(baseUrl, rawUser, rawPass)
        if (attempt == 0 && webLoginAttemptFingerprint == fp) {
            val en = DemoModeHelper.isEnglish(this)
            BackgroundAuthHelper.markCredentialFailed(
                context = this,
                baseUrl = baseUrl,
                username = rawUser,
                password = rawPass,
                reason = if (en) "Invalid username or password." else "Virheellinen käyttäjätunnus tai salasana."
            )
            isAutoSubmittingLogin = false
            endSnapshotTransition()
            Toast.makeText(
                this,
                if (en) {
                    "Login failed – please check username and password in Settings"
                } else {
                    "Kirjautuminen epäonnistui – tarkista käyttäjätunnus ja salasana asetuksista"
                },
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val userJson = JSONObject.quote(rawUser)
        val passJson = JSONObject.quote(rawPass)

        val js = """
            (function() {
                var btns = document.querySelectorAll('button, a');
                for (var i = 0; i < btns.length; i++) {
                    var txt = btns[i].innerText || '';
                    if (txt.indexOf('Hyväksy') !== -1 || txt.indexOf('Accept') !== -1) {
                        btns[i].click();
                        break;
                    }
                }

                var u = document.getElementById('Username');
                var p = document.getElementById('Password');
                var f = document.getElementById('LoginForm');
                if (u && p && f) {
                    u.value = $userJson;
                    p.value = $passJson;
                    u.dispatchEvent(new Event('input', { bubbles: true }));
                    p.dispatchEvent(new Event('input', { bubbles: true }));
                    f.submit();
                    return 'SUBMITTED';
                }
                return 'WAITING';
            })();
        """.trimIndent()

        val wv = webView ?: return
        wv.evaluateJavascript(js) { res ->
            if (isFinishing || isDestroyed || !isAutoSubmittingLogin) return@evaluateJavascript
            if (res?.contains("SUBMITTED") == true) {
                webLoginAttemptFingerprint = fp
            } else if (res?.contains("WAITING") == true && attempt < 15) {
                wv.postDelayed({ handleAutoLogin(attempt + 1) }, 300L)
            } else {
                isAutoSubmittingLogin = false
                endSnapshotTransition()
            }
        }
    }

    private fun handleWebSessionExpiringSoon() {
        val now = System.currentTimeMillis()
        if (now - lastSessionRecoveryMs < 15_000L) return
        lastSessionRecoveryMs = now
        val baseUrl = getBaseUrl()
        if (baseUrl.isEmpty() || DemoModeHelper.isDemoEnabled(this)) return

        scope.launch {
            val ok = BackgroundAuthHelper.ensureAuthenticatedSession(
                this@MainActivity,
                forceRefresh = true
            )
            if (ok) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("last_valid_session_ms", System.currentTimeMillis())
                    .apply()
            }
        }
    }

    private fun handleWebSessionExpired() {
        val now = System.currentTimeMillis()
        if (now - lastSessionRecoveryMs < 3000L) return
        lastSessionRecoveryMs = now

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong("last_valid_session_ms", 0L)
            .apply()

        val baseUrl = getBaseUrl()
        if (baseUrl.isEmpty()) return
        if (BackgroundAuthHelper.isCredentialBlocked(this)) {
            endSnapshotTransition()
            return
        }

        val token = navigationToken
        startSnapshotTransition {
            sessionRecoveryJob?.cancel()
            sessionRecoveryJob = scope.launch {
                val ok = BackgroundAuthHelper.ensureAuthenticatedSession(
                    this@MainActivity,
                    forceRefresh = true
                )
                if (isFinishing || isDestroyed || token != navigationToken || (!isWebOverlayOpen && pendingAction == Action.NONE)) {
                    return@launch
                }
                if (ok) {
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                    val targetUrl = resolveResumeUrl(baseUrl)
                    SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                    ensureWebView().loadUrl(targetUrl)
                } else if (BackgroundAuthHelper.isCredentialBlocked(this@MainActivity)) {
                    endSnapshotTransition()
                    Toast.makeText(
                        this@MainActivity,
                        if (DemoModeHelper.isEnglish(this@MainActivity)) {
                            "Login failed – please check username and password in Settings"
                        } else {
                            "Kirjautuminen epäonnistui – tarkista käyttäjätunnus ja salasana asetuksista"
                        },
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    ensureWebView().loadUrl("$baseUrl/Login/Login")
                }
            }
        }
    }

    private fun handleCalendarPage() {
        if (pendingAction != Action.SYNC_CALENDAR) return
        val wv = webView ?: return

        wv.evaluateJavascript("document.documentElement.outerHTML") { rawHtml ->
            if (isFinishing || isDestroyed || pendingAction != Action.SYNC_CALENDAR) return@evaluateJavascript
            if (rawHtml == null || rawHtml == "null") {
                pendingAction = Action.NONE
                collectedCalendarHtml.clear()
                return@evaluateJavascript
            }
            val unescapedHtml = try {
                JSONTokener(rawHtml).nextValue() as? String
            } catch (_: Exception) {
                null
            } ?: run {
                pendingAction = Action.NONE
                collectedCalendarHtml.clear()
                return@evaluateJavascript
            }
            collectedCalendarHtml.add(unescapedHtml)

            if (syncStep == 0) {
                syncStep = 1
                val nextMonth = LocalDate.now().plusMonths(1)
                val baseUrl = getBaseUrl()
                wv.loadUrl("$baseUrl/Calendar/Month?month=${nextMonth.monthValue}&year=${nextMonth.year}")
            } else {
                pendingAction = Action.NONE
                val pagesToParse = collectedCalendarHtml.toList()
                collectedCalendarHtml.clear()
                processSyncedCalendarPages(pagesToParse)
            }
        }
    }

    private fun processSyncedCalendarPages(pagesToParse: List<String>) {
        scope.launch(Dispatchers.IO) {
            val parsedDocs = pagesToParse.map { Jsoup.parse(it) }
            val circleDates = mutableSetOf<LocalDate>()
            parsedDocs.forEach { doc ->
                val displayData = NumeronParser.parseMonthForDisplayDoc(doc)
                if (displayData != null) {
                    NumeronApiClient.saveMonthDisplayCache(this@MainActivity, displayData)
                    PeriodBalanceManager.recordMonthSnapshot(this@MainActivity, displayData)
                    displayData.days.values.forEach { day ->
                        if (day.hasCommentCircle) circleDates.add(day.date)
                    }
                } else {
                    circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(doc))
                }
            }
            val parsedPages = parsedDocs.map { NumeronParser.parseCalendarDoc(it) }
            if (parsedPages.any { it == null }) {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    Toast.makeText(
                        this@MainActivity,
                        if (DemoModeHelper.isEnglish(this@MainActivity)) "Failed to read shifts – calendar was not modified" else "Työvuorojen luku epäonnistui – kalenteria ei muutettu",
                        Toast.LENGTH_LONG
                    ).show()
                }
                return@launch
            }
            val baseUrl = getBaseUrl()
            val cookies = SessionCookieStore.getCookieHeader(this@MainActivity, baseUrl)
            val rawShifts = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                baseUrl = baseUrl,
                cookieHeader = cookies,
                circleDates = circleDates,
                shifts = parsedPages.filterNotNull().flatten()
            )
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", true)
            val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
            val allShifts = NumeronParser.mergeConsecutiveLeaves(rawShifts)
            CalendarSyncHelper.saveCachedShifts(this@MainActivity, allShifts)

            val changes = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, allShifts)
            } else {
                prefs.edit().putLong("last_calendar_sync_ms", System.currentTimeMillis()).apply()
                emptyList()
            }
            CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)
            if (prefs.getBoolean("track_requests", true) && baseUrl.isNotBlank()) {
                ShiftReminderReceiver.syncRequestsAndNotify(this@MainActivity, baseUrl)
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (currentTab == Tab.SHIFTS && !isWebOverlayOpen) {
                    nativeShiftsView?.onShow(forceNetwork = false)
                } else if (currentTab == Tab.REQUESTS && !isWebOverlayOpen) {
                    nativeRequestsView?.refreshAfterWebEdit()
                }
                showSyncCompletionFeedback(
                    syncCalendar = syncCalendar,
                    calId = calId,
                    changes = changes,
                    shiftCount = allShifts.size,
                    isDemo = false
                )
            }
        }
    }

    override fun onPause() {
        try {
            webView?.onPause()
        } catch (_: Exception) {}
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        val curThemeKey = UiStyleHelper.themeCacheKey(this)
        if (lastAppliedThemeKey.isNotEmpty() && curThemeKey != lastAppliedThemeKey) {
            lastThemedUrl = null
            lastThemedColorKey = null
            applyAppThemeColors()
        }
        try {
            webView?.onResume()
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        try {
            activeStampSheetDialog?.dismiss()
        } catch (_: Exception) {}
        activeStampSheetDialog = null
        navigateJob?.cancel()
        sessionRecoveryJob?.cancel()
        webViewSlot.removeCallbacks(transitionFallbackRunnable)
        recycleSnapshotBitmap()
        transitionOverlay?.let { overlay ->
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        transitionOverlay = null
        transitionScrim = null
        transitionSpinner = null
        snapshotView = null
        try {
            if (webView != null) {
                CookieManager.getInstance().flush()
            }
        } catch (_: Exception) {}
        try {
            webView?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
            webView = null
        } catch (_: Exception) {}
        scope.cancel()
        super.onDestroy()
    }
}
