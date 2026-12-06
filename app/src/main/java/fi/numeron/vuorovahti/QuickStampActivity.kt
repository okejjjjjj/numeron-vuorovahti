package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator

class QuickStampActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "NumeronPrefs"
        private const val NORMAL_SUCCESS_CLOSE_MS = 1650L
        private const val EXTENDED_SUCCESS_CLOSE_MS = 2150L
        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
    }

    private enum class ResultStyle { SUCCESS, INFO, WARNING, ERROR }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeJob: Job? = null
    private var greetingJob: Job? = null
    private var lastFinalStyle: ResultStyle? = null
    private var timeoutRunnable: Runnable? = null
    private var closeRunnable: Runnable? = null

    private lateinit var dimView: View
    private lateinit var cardContainer: GlowCardView
    private lateinit var indicatorView: QuickStampIndicatorView
    private lateinit var titleText: TextView
    private lateinit var statusText: TextView
    private lateinit var greetingText: TextView
    private lateinit var webHolder: FrameLayout
    private var hiddenWebView: WebView? = null

    private var isCompleted = false
    private var isClosing = false
    private var sessionRetried = false
    private var currentGreetingExtendedRead = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Vuorovahti_Translucent)
        super.onCreate(savedInstanceState)

        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }

        buildOverlayUi()
        playEntranceAnimation()
        processIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent != null) {
            isCompleted = false
            isClosing = false
            sessionRetried = false
            lastFinalStyle = null
            activeJob?.cancel()
            greetingJob?.cancel()
            mainHandler.removeCallbacksAndMessages(null)
            cancelTimeout()
            destroyHiddenWebView()
            resetToLoadingUi()
            playEntranceAnimation()
            processIntent(intent)
        }
    }

    private fun dp(value: Int): Int = UiStyleHelper.dp(this, value)

    private fun buildOverlayUi() {
        val isLight = UiStyleHelper.isLight(this)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = dp(16)
                }
            } catch (_: Exception) {
            }
        }

        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.TRANSPARENT)
        }

        dimView = View(this).apply {
            setBackgroundColor(Color.argb(if (isLight) 104 else 146, 0, 0, 0))
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                if (isCompleted) {
                    finishCleanly()
                }
            }
        }
        root.addView(dimView)

        val cardWidthPx = minOf(resources.displayMetrics.widthPixels - dp(44), dp(332)).coerceAtLeast(dp(268))
        cardContainer = GlowCardView(this).apply {
            background = UiStyleHelper.gradientRoundedBg(
                context = this@QuickStampActivity,
                startHex = UiStyleHelper.heroStartHex(this@QuickStampActivity),
                endHex = UiStyleHelper.heroEndHex(this@QuickStampActivity),
                radiusDp = 24f,
                orientation = GradientDrawable.Orientation.TL_BR,
                strokeHex = UiStyleHelper.borderHex(this@QuickStampActivity)
            )
            elevation = dp(18).toFloat()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setAccentColorImmediate(accentColor)
            setOnClickListener {
                if (isCompleted) {
                    finishCleanly()
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                cardWidthPx,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(26), dp(24), dp(22))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        indicatorView = QuickStampIndicatorView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                bottomMargin = dp(14)
            }
        }
        indicatorView.startLoading(accentColor)
        body.addView(indicatorView)

        titleText = TextView(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_title_preview)
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(this@QuickStampActivity)))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(5)
            }
        }
        body.addView(titleText)

        statusText = TextView(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)
            textSize = 14.5f
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(this@QuickStampActivity)))
            gravity = Gravity.CENTER
            UiStyleHelper.applyTabularNums(this)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        body.addView(statusText)

        greetingText = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(16)
            }
        }
        body.addView(greetingText)

        cardContainer.addView(body)

        webHolder = FrameLayout(this).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }
        root.addView(webHolder)
        root.addView(cardContainer)

        setContentView(root)
    }

    private fun animateTextSwap(tv: TextView, newText: String) {
        if (tv.text?.toString() == newText) return
        tv.animate().cancel()
        tv.alpha = 0.2f
        tv.translationY = dp(6).toFloat()
        tv.text = newText
        tv.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun playEntranceAnimation() {
        dimView.animate().cancel()
        cardContainer.animate().cancel()

        dimView.alpha = 0f
        dimView.animate()
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        cardContainer.alpha = 0f
        cardContainer.scaleX = 0.92f
        cardContainer.scaleY = 0.92f
        cardContainer.translationY = dp(20).toFloat()
        cardContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    private fun styleGreetingBox(usePositiveStyle: Boolean, animate: Boolean = false) {
        if (usePositiveStyle) {
            val (bgHex, bdHex, fgHex) = UiStyleHelper.positiveColors(this)
            greetingText.background = UiStyleHelper.hairlineBg(this, bgHex, 14f, bdHex)
            greetingText.setTextColor(UiStyleHelper.parseColorCached(fgHex))
        } else {
            greetingText.background = UiStyleHelper.hairlineBg(
                this,
                UiStyleHelper.cardAltHex(this),
                14f,
                UiStyleHelper.hairlineHex(this)
            )
            greetingText.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this)))
        }
        if (animate && greetingText.visibility == View.VISIBLE) {
            greetingText.animate().cancel()
            greetingText.alpha = 0.35f
            greetingText.scaleX = 0.97f
            greetingText.scaleY = 0.97f
            greetingText.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(230L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun applyGreetingPayload(payload: GreetingPayload, forceNeutralWhileLoading: Boolean = false) {
        currentGreetingExtendedRead = payload.extendedReadTime
        greetingText.text = payload.text
        val isPositive = !forceNeutralWhileLoading &&
            (payload.tone == GreetingTone.POSITIVE || payload.tone == GreetingTone.SPECIAL)
        styleGreetingBox(usePositiveStyle = isPositive, animate = false)
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.VISIBLE
    }

    private fun resetToLoadingUi() {
        currentGreetingExtendedRead = false
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(accentColor)
        indicatorView.startLoading(accentColor)
        greetingText.animate().cancel()
        greetingText.text = ""
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.GONE
    }

    private fun showFinalState(
        title: String,
        subtitle: String,
        style: ResultStyle,
        closeDelayMs: Long = NORMAL_SUCCESS_CLOSE_MS
    ) {
        if (isCompleted || isFinishing || isDestroyed) return
        isCompleted = true
        lastFinalStyle = style
        cancelTimeout()

        val isSuccess = (style == ResultStyle.SUCCESS)
        when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.performStampSuccessHaptic(this)
            ResultStyle.INFO -> UiStyleHelper.performStampInfoHaptic(this)
            ResultStyle.WARNING, ResultStyle.ERROR -> UiStyleHelper.performStampErrorHaptic(this)
        }

        val (resolvedBg, resolvedStroke, resolvedFg) = when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.positiveColors(this)
            ResultStyle.INFO -> UiStyleHelper.infoColors(this)
            ResultStyle.WARNING -> UiStyleHelper.warningColors(this)
            ResultStyle.ERROR -> UiStyleHelper.negativeColors(this)
        }
        val barColorHex = when (style) {
            ResultStyle.SUCCESS -> if (UiStyleHelper.isLight(this)) "#16A34A" else "#22C55E"
            ResultStyle.INFO -> UiStyleHelper.accentHex(this)
            ResultStyle.WARNING -> "#F59E0B"
            ResultStyle.ERROR -> "#EF4444"
        }
        val targetAccentColor = UiStyleHelper.parseColorCached(barColorHex)
        cardContainer.animateAccentColor(targetAccentColor, durationMs = 340L)

        indicatorView.animateToResult(
            isSuccess = isSuccess,
            fillColor = UiStyleHelper.parseColorCached(resolvedBg),
            strokeColor = UiStyleHelper.parseColorCached(resolvedStroke),
            iconColor = UiStyleHelper.parseColorCached(resolvedFg)
        )

        if (style == ResultStyle.WARNING || style == ResultStyle.ERROR) {
            greetingText.animate().cancel()
            greetingText.animate()
                .alpha(0f)
                .setDuration(150L)
                .withEndAction {
                    greetingText.visibility = View.GONE
                    greetingText.alpha = 1f
                }
                .start()
        } else if (isSuccess && greetingText.visibility == View.VISIBLE) {
            styleGreetingBox(usePositiveStyle = true, animate = true)
        }

        animateTextSwap(titleText, title)
        animateTextSwap(statusText, subtitle)

        closeRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { finishCleanly() }
        closeRunnable = r
        mainHandler.postDelayed(r, closeDelayMs)
    }

    private fun finishCleanly() {
        if (isClosing) return
        isClosing = true
        cancelTimeout()
        indicatorView.stopAnimations()
        cardContainer.cancelAnimations()
        destroyHiddenWebView()
        if (isFinishing || isDestroyed) return

        val doFinish = {
            if (!isFinishing && !isDestroyed) {
                finish()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
                } else {
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
            }
        }

        dimView.animate().cancel()
        cardContainer.animate().cancel()
        dimView.animate().alpha(0f).setDuration(170L).start()
        cardContainer.animate()
            .alpha(0f)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .translationY(dp(12).toFloat())
            .setDuration(170L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction { doFinish() }
            .start()
    }

    private fun scheduleTimeout(ms: Long = 22_000L) {
        cancelTimeout()
        val r = Runnable {
            showFinalState(
                title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_86fff094),
                subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_a6827352),
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
        }
        timeoutRunnable = r
        mainHandler.postDelayed(r, ms)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        closeRunnable?.let { mainHandler.removeCallbacks(it) }
        closeRunnable = null
    }

    private fun successCloseDelayMs(): Long =
        if (currentGreetingExtendedRead) EXTENDED_SUCCESS_CLOSE_MS else NORMAL_SUCCESS_CLOSE_MS

    private fun processIntent(incoming: Intent?) {
        val notifId = incoming?.getIntExtra("NOTIF_ID", -1) ?: -1
        if (notifId > 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)
        }


        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
        val isTest = incoming?.getBooleanExtra("IS_TEST", false) ?: false
        val isPreviewOverlay = incoming?.getBooleanExtra("IS_PREVIEW_OVERLAY", false) ?: false
        val targetText = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
        val actionTitle = DemoModeHelper.str(
            this,
            when {
                isPreviewOverlay -> R.string.qs_title_preview
                isEnding -> R.string.qs_title_clocking_out
                else -> R.string.qs_title_clocking_in
            }
        )

        val loadingAccentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(loadingAccentColor)
        indicatorView.startLoading(loadingAccentColor)
        titleText.text = actionTitle
        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)

        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7e9d2f9a),
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                val finalGreeting = withContext(Dispatchers.IO) {
                    QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
                }
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    DemoModeHelper.str(this@QuickStampActivity, R.string.ui_08d9a6fe)
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_preview_done, targetText, nowTime),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        greetingText.visibility = View.GONE
        greetingJob?.cancel()
        greetingJob = scope.launch {
            val payload = withContext(Dispatchers.IO) {
                QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
            }
            if (isFinishing || isDestroyed || isClosing) return@launch
            val finalStyle = lastFinalStyle
            if (finalStyle == ResultStyle.WARNING || finalStyle == ResultStyle.ERROR) return@launch
            applyGreetingPayload(payload, forceNeutralWhileLoading = !isCompleted)
            if (isCompleted && finalStyle == ResultStyle.SUCCESS) {
                styleGreetingBox(usePositiveStyle = true, animate = true)
            }
        }

        if (isTest) {
            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_status_test_running, targetText)
            activeJob = scope.launch {
                delay(750L)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_title_test_done, targetText),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_31c5bf9f),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = EXTENDED_SUCCESS_CLOSE_MS
                )
            }
            return
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            handleDemoQuickStamp(wantIn = !isEnding, targetText = targetText)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(this)
        if (baseUrl.isEmpty()) {
            showFinalState(
                title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
            return
        }

        scheduleTimeout(22_000L)

        activeJob = scope.launch {
            val (hasCredentials, isBlocked) = withContext(Dispatchers.IO) {
                val u = SecureCredentialManager.getUsername(this@QuickStampActivity).orEmpty()
                val p = SecureCredentialManager.getPassword(this@QuickStampActivity).orEmpty()
                val blocked = if (u.isNotEmpty() && p.isNotEmpty()) {
                    BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity)
                } else {
                    false
                }
                (u.isNotEmpty() && p.isNotEmpty()) to blocked
            }
            if (isCompleted) return@launch

            if (!hasCredentials) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                    style = ResultStyle.WARNING,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            if (isBlocked) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4e2b9e11),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_92862003),
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            val wantIn = !isEnding
            val result = NumeronApiClient.performQuickStamp(
                context = this@QuickStampActivity,
                wantIn = wantIn,
                onStatusUpdate = { msg ->
                    runOnUiThread {
                        if (!isCompleted) statusText.text = msg
                    }
                }
            )
            if (isCompleted) return@launch

            when (result) {
                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4ffcb887),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_already_dir, targetText),
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }
                is StampSubmitResult.ValidationRejected -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7cf58b41),
                        subtitle = result.message,
                        style = ResultStyle.WARNING,
                        closeDelayMs = 2200L
                    )
                }
                is StampSubmitResult.Failed -> {
                    val blockedNow = if (result.fallbackToWebView) {
                        withContext(Dispatchers.IO) { BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity) }
                    } else {
                        true
                    }
                    if (result.fallbackToWebView && !blockedNow) {
                        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_ffffc395)
                        startHiddenStampingWebView(baseUrl, wantIn = wantIn, targetText = targetText)
                    } else {
                        showFinalState(
                            title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                            subtitle = result.message,
                            style = ResultStyle.ERROR,
                            closeDelayMs = 1900L
                        )
                    }
                }
            }
        }
    }

    private fun handleDemoQuickStamp(wantIn: Boolean, targetText: String) {
        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c7cd8e9a)
        activeJob = scope.launch {
            delay(550L)
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentlyIn = prefs.getBoolean("demo_stamped_in", false)
            if (wantIn != currentlyIn) {
                val nowTime = DemoModeHelper.recordDemoStamp(this@QuickStampActivity, wantIn)

                ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                QuickStampTileService.requestTileUpdate(this@QuickStampActivity)

                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_13953f39),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = successCloseDelayMs()
                )
            } else {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4ffcb887),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_demo_already, targetText),
                    style = ResultStyle.INFO,
                    closeDelayMs = 1650L
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startHiddenStampingWebView(baseUrl: String, wantIn: Boolean, targetText: String) {
        destroyHiddenWebView()
        scheduleTimeout(25_000L)

        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@QuickStampActivity)
        }
        webHolder.addView(wv, ViewGroup.LayoutParams(1, 1))
        hiddenWebView = wv
        wv.resumeTimers()
        wv.onResume()

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        var loginAttempted = false
        var stampClicked = false

        wv.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()?.lowercase()
                    ?: return super.shouldInterceptRequest(view, request)
                if (url.contains("amplitude") || url.contains("eligibility.") || url.endsWith(".css") || url.contains("/content/css/")) {
                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || isCompleted) return
                val code = error?.errorCode ?: 0
                if (code == -1 || code == WebViewClient.ERROR_UNKNOWN) return
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_ec9e0cb8),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_296ce8ef),
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1800L
                )
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url == null || isCompleted) return
                if (url.contains("/Login/Login", ignoreCase = true)) {
                    statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_8254aae7)
                } else if (url.contains("/WorktimeStamping", ignoreCase = true) && !stampClicked) {
                    statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0c032b27)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || isCompleted) return

                CookieManager.getInstance().flush()
                if (!url.contains("/Login/", ignoreCase = true)) {
                    val appCtx = applicationContext
                    AppCoroutines.launchIo {
                        SessionCookieStore.importFromWebViewCookieManager(appCtx, baseUrl)
                    }
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                }

                when {
                    url.contains("/Login/LogOff", ignoreCase = true) -> {
                        view?.loadUrl("$baseUrl/Login/Login")
                    }

                    url.contains("/Login/Login", ignoreCase = true) -> {
                        if (!loginAttempted) {
                            loginAttempted = true
                            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_ecf4799b)
                            submitAutoLogin(view)
                        } else {
                            showFinalState(
                                title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4e2b9e11),
                                subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_5163a68f),
                                style = ResultStyle.ERROR,
                                closeDelayMs = 1900L
                            )
                        }
                    }

                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        if (!stampClicked) {
                            triggerStampClick(view, baseUrl, wantIn, targetText, 0) {
                                stampClicked = true
                            }
                        }
                    }

                    else -> {
                        view?.loadUrl("$baseUrl/WorktimeStamping")
                    }
                }
            }
        }

        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {
            if (isCompleted || isClosing || isFinishing || isDestroyed || hiddenWebView !== wv) {
                return@syncToWebViewCookieManager
            }
            wv.post {
                if (!isCompleted && !isClosing && !isFinishing && !isDestroyed && hiddenWebView === wv) {
                    wv.loadUrl("$baseUrl/WorktimeStamping")
                }
            }
        }
    }

    private fun submitAutoLogin(view: WebView?, attempt: Int = 0) {
        if (view == null || isCompleted) return
        val appCtx = applicationContext
        scope.launch {
            val (userRaw, passRaw) = withContext(Dispatchers.IO) {
                (SecureCredentialManager.getUsername(appCtx) ?: "") to
                    (SecureCredentialManager.getPassword(appCtx) ?: "")
            }
            if (isCompleted || hiddenWebView !== view) return@launch
            val userJson = JSONObject.quote(userRaw)
            val passJson = JSONObject.quote(passRaw)

            val js = """
                (function() {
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

            view.evaluateJavascript(js) { res ->
                if (res?.contains("WAITING") == true && attempt < 10 && !isCompleted) {
                    mainHandler.postDelayed({ submitAutoLogin(view, attempt + 1) }, 250L)
                }
            }
        }
    }

    private fun triggerStampClick(
        view: WebView?,
        baseUrl: String,
        wantIn: Boolean,
        targetText: String,
        attempt: Int,
        onClicked: () -> Unit
    ) {
        if (view == null || isCompleted) return

        view.evaluateJavascript(StampingWebHelper.buildClickStampJs(wantIn)) { rawResult ->
            if (isCompleted) return@evaluateJavascript
            val obj = StampingWebHelper.parseJsonResult(rawResult)
            val status = obj?.optString("status", "") ?: ""

            when {
                status == "CLICKED" -> {
                    onClicked()
                    val beforeDir = obj?.optString("dir", "") ?: ""
                    val beforeBtn = obj?.optString("btn", "") ?: ""
                    val beforeRow = obj?.optString("row", "") ?: ""
                    val beforeRowId = obj?.optString("rowId", "") ?: ""
                    statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_status_sending, targetText)
                    verifyStampResult(view, baseUrl, wantIn, targetText, beforeDir, beforeBtn, beforeRow, beforeRowId, 0)
                }

                status == "WRONG_DIRECTION" -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4ffcb887),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_already_dir, targetText),
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }

                status == "NO_BUTTON" && attempt < 12 -> {
                    mainHandler.postDelayed({
                        triggerStampClick(view, baseUrl, wantIn, targetText, attempt + 1, onClicked)
                    }, 250L)
                }

                else -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4425f7d9),
                        style = ResultStyle.ERROR,
                        closeDelayMs = 1800L
                    )
                }
            }
        }
    }

    private fun verifyStampResult(
        view: WebView?,
        baseUrl: String,
        wantIn: Boolean,
        targetText: String,
        beforeDir: String,
        beforeBtn: String,
        beforeRow: String,
        beforeRowId: String,
        checkAttempt: Int
    ) {
        if (view == null || isCompleted) return

        mainHandler.postDelayed({
            if (isCompleted || isFinishing || isDestroyed) return@postDelayed
            view.evaluateJavascript(StampingWebHelper.buildVerifyStampJs()) { rawResult ->
                if (isCompleted) return@evaluateJavascript
                val obj = StampingWebHelper.parseJsonResult(rawResult)
                val nowDir = obj?.optString("dir", "") ?: ""
                val nowBtn = obj?.optString("btn", "") ?: ""
                val nowRow = obj?.optString("row", "") ?: ""
                val nowRowId = obj?.optString("rowId", "") ?: ""
                val sessionExpired = obj?.optBoolean("expired", false) ?: false

                if (sessionExpired) {
                    if (!sessionRetried) {
                        sessionRetried = true
                        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_status_refreshing_session)
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putLong("last_valid_session_ms", 0L)
                            .apply()
                        activeJob?.cancel()
                        activeJob = scope.launch {
                            BackgroundAuthHelper.ensureAuthenticatedSession(
                                this@QuickStampActivity,
                                forceRefresh = true
                            )
                            if (!isCompleted && baseUrl.isNotEmpty()) {
                                startHiddenStampingWebView(baseUrl, wantIn, targetText)
                            }
                        }
                    } else {
                        showFinalState(
                            title = DemoModeHelper.str(this@QuickStampActivity, R.string.req_err_session_expired),
                            subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_39487790),
                            style = ResultStyle.ERROR,
                            closeDelayMs = 1900L
                        )
                    }
                    return@evaluateJavascript
                }

                if (StampingWebHelper.isStampConfirmed(
                        wantIn = wantIn,
                        beforeDir = beforeDir,
                        beforeBtn = beforeBtn,
                        beforeRow = beforeRow,
                        beforeRowId = beforeRowId,
                        nowDir = nowDir,
                        nowBtn = nowBtn,
                        nowRow = nowRow,
                        nowRowId = nowRowId
                    )
                ) {
                    CookieManager.getInstance().flush()
                    val appCtx = applicationContext
                    ShiftReminderReceiver.recordLocalStampCompleted(appCtx, stampedIn = wantIn)
                    AppCoroutines.launchIo {
                        SessionCookieStore.importFromWebViewCookieManager(appCtx, baseUrl)
                        NumeronCacheStore.updateCachedNextDirection(appCtx, stampedIn = wantIn)
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)
                    }
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                } else if (checkAttempt < 25) {
                    if (checkAttempt == 2) {
                        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_52b25e79)
                    }
                    verifyStampResult(
                        view, baseUrl, wantIn, targetText, beforeDir, beforeBtn, beforeRow, beforeRowId, checkAttempt + 1
                    )
                } else {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_b4b7e09d),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7a14b13d),
                        style = ResultStyle.WARNING,
                        closeDelayMs = 1900L
                    )
                }
            }
        }, 280L)
    }

    private fun destroyHiddenWebView() {
        try {
            hiddenWebView?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        } catch (_: Exception) {
        } finally {
            hiddenWebView = null
        }
    }

    override fun onDestroy() {
        isCompleted = true
        isClosing = true
        activeJob?.cancel()
        greetingJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        cancelTimeout()
        if (::indicatorView.isInitialized) indicatorView.stopAnimations()
        if (::cardContainer.isInitialized) cardContainer.cancelAnimations()
        try {
            if (hiddenWebView != null) {
                CookieManager.getInstance().flush()
            }
        } catch (_: Exception) {
        }
        destroyHiddenWebView()
        scope.cancel()
        super.onDestroy()
    }
}
