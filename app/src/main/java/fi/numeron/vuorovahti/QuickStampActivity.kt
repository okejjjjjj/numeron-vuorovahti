package fi.numeron.vuorovahti

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.util.TypedValue
import android.widget.Button
import java.time.LocalDateTime
import java.time.ZoneId

class QuickStampActivity : AppCompatActivity() {

    companion object {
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
    private lateinit var confirmRow: LinearLayout
    private lateinit var btnConfirmCancel: Button
    private lateinit var btnConfirmProceed: Button

    private var isCompleted = false
    private var isClosing = false
    private var isAwaitingConfirm = false
    private var currentGreetingExtendedRead = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DemoModeHelper.wrapLocalizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val isLight = UiStyleHelper.isLight(this)
        setTheme(
            if (isLight) R.style.Theme_Vuorovahti_Translucent_Light
            else R.style.Theme_Vuorovahti_Translucent
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.decorView.isForceDarkAllowed = false

        val barStyle = if (isLight) {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }

        buildOverlayUi()
        playEntranceAnimation()
        processIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isCompleted = false
        isClosing = false
        isAwaitingConfirm = false
        lastFinalStyle = null
        activeJob?.cancel()
        greetingJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        cancelTimeout()
        resetToLoadingUi()
        playEntranceAnimation()
        processIntent(intent)
    }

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
                if (isCompleted || isAwaitingConfirm) {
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
            setTypeface(typeface, Typeface.BOLD)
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
            setTypeface(typeface, Typeface.BOLD)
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

        confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(18)
            }
        }
        btnConfirmCancel = Button(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_10cb154e)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this@QuickStampActivity)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleHairlineBg(
                this@QuickStampActivity,
                UiStyleHelper.headerCellHex(this@QuickStampActivity),
                12f
            )
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                finishCleanly()
            }
        }
        btnConfirmProceed = Button(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_faead0f5)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.warningButtonBg(this@QuickStampActivity, 12f)
            UiStyleHelper.attachPressScale(this)
        }
        confirmRow.addView(btnConfirmCancel, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        confirmRow.addView(btnConfirmProceed, LinearLayout.LayoutParams(0, dp(42), 1f))
        body.addView(confirmRow)

        cardContainer.addView(body)

        root.addView(cardContainer)

        setContentView(root)
    }

    private fun animateTextSwap(tv: TextView, newText: String) {
        if (tv.text?.toString() == newText) return
        tv.animate().cancel()
        tv.text = newText
        if (!UiStyleHelper.areAnimationsEnabled(this)) {
            tv.alpha = 1f
            tv.translationY = 0f
            return
        }
        tv.alpha = 0.2f
        tv.translationY = dp(6).toFloat()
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
        if (!UiStyleHelper.areAnimationsEnabled(this)) {
            dimView.alpha = 1f
            cardContainer.alpha = 1f
            cardContainer.scaleX = 1f
            cardContainer.scaleY = 1f
            cardContainer.translationY = 0f
            return
        }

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
        if (animate && greetingText.visibility == View.VISIBLE && UiStyleHelper.areAnimationsEnabled(this)) {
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
        if (::confirmRow.isInitialized) {
            confirmRow.visibility = View.GONE
        }
        isAwaitingConfirm = false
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
            ResultStyle.SUCCESS -> UiStyleHelper.positiveAccentHex(this)
            ResultStyle.INFO -> UiStyleHelper.accentHex(this)
            ResultStyle.WARNING -> UiStyleHelper.warningAccentHex(this)
            ResultStyle.ERROR -> UiStyleHelper.negativeAccentHex(this)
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
        if (!UiStyleHelper.areAnimationsEnabled(this)) {
            doFinish()
            return
        }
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
        val confirmOffHours = incoming?.getBooleanExtra("CONFIRM_OFF_HOURS", false) ?: false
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

        if (isTest) {
            startGreetingLoad(isEnding)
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
            startGreetingLoad(isEnding)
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

        val wantIn = !isEnding
        if (confirmOffHours) {
            activeJob = scope.launch {
                val confirmPrompt = withContext(Dispatchers.IO) {
                    detectOffHoursConfirmPrompt(wantIn)
                }
                if (isCompleted || isClosing || isFinishing || isDestroyed) return@launch
                if (confirmPrompt != null) {
                    showOffHoursConfirm(
                        header = confirmPrompt.first,
                        body = confirmPrompt.second,
                        onConfirm = {
                            resetToLoadingUi()
                            titleText.text = actionTitle
                            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)
                            executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
                        }
                    )
                } else {
                    executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
                }
            }
            return
        }

        executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
    }

    private fun startGreetingLoad(isEnding: Boolean) {
        greetingText.visibility = View.GONE
        greetingJob?.cancel()
        greetingJob = scope.launch {
            val payload = withContext(Dispatchers.IO) {
                QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
            }
            if (isFinishing || isDestroyed || isClosing || isAwaitingConfirm) return@launch
            val finalStyle = lastFinalStyle
            if (finalStyle == ResultStyle.WARNING || finalStyle == ResultStyle.ERROR) return@launch
            applyGreetingPayload(payload, forceNeutralWhileLoading = !isCompleted)
            if (isCompleted && finalStyle == ResultStyle.SUCCESS) {
                styleGreetingBox(usePositiveStyle = true, animate = true)
            }
        }
    }

    private fun formatDurationShort(mins: Long): String =
        ShiftDomainUtils.formatDurationShort(this, mins)

    private fun detectOffHoursConfirmPrompt(wantIn: Boolean): Pair<String, String>? {
        val cachedState = NumeronCacheStore.loadCachedStampingState(this)
        val cacheSavedAtMs = NumeronCacheStore.getStampingCacheSavedAtMs(this)
        val shifts = CalendarSyncHelper.loadCachedShifts(this).orEmpty()
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()

        // 1. Juuri tehty leimaus (0-4 min sitten)
        val recentTime = StampConfirmHelper.detectRecentStampTime(
            latestStamp = cachedState?.latestStamps?.firstOrNull(),
            now = now,
            zone = zone
        )
        if (recentTime != null) {
            return DemoModeHelper.str(this, R.string.ui_5896ebea) to
                DemoModeHelper.str(this, R.string.stamp_confirm_recent, recentTime.format(FMT_TIME))
        }

        if (wantIn) {
            // 2. Tämän päivän vuoro jo leimattu ulos
            val completedOutDt = cachedState?.let {
                StampConfirmHelper.findCompletedShiftOutTimeToday(it.latestStamps, shifts, now, zone)
            }
            if (completedOutDt != null) {
                return DemoModeHelper.str(this, R.string.ui_d30f5d41) to
                    DemoModeHelper.str(this, R.string.stamp_confirm_completed_today, completedOutDt.format(FMT_TIME))
            }

            // 3. Etuajassa sisäänleimaus (> 90 min ennen alkua) tai vapaapäivä
            val freshShiftTimes = if (
                StampConfirmHelper.isStampingCacheShiftTimesFresh(cacheSavedAtMs, wantIn = true, referenceInDt = null, now = now, zone = zone)
            ) {
                cachedState?.shiftTimes
            } else {
                null
            }
            val upcomingStart = StampConfirmHelper.findUpcomingShiftStartForClockIn(freshShiftTimes, shifts, now)
            if (upcomingStart == null) {
                return DemoModeHelper.str(this, R.string.ui_21710f05) to
                    DemoModeHelper.str(this, R.string.ui_49e624ac)
            }
            if (now.isBefore(upcomingStart.minusMinutes(90))) {
                return DemoModeHelper.str(this, R.string.ui_74bab051) to
                    DemoModeHelper.str(this, R.string.stamp_confirm_early_in, upcomingStart.format(FMT_TIME))
            }
        } else {
            // 4. Etuajassa ulosleimaus (>= 30 min ennen vuoron loppua)
            val latestIn = cachedState?.latestStamps?.firstOrNull { it.isIn }
            val inDt = latestIn?.let { ShiftDomainUtils.parseStampRowDateTime(it) }
            val freshShiftTimes = if (
                StampConfirmHelper.isStampingCacheShiftTimesFresh(cacheSavedAtMs, wantIn = false, referenceInDt = inDt, now = now, zone = zone)
            ) {
                cachedState?.shiftTimes
            } else {
                null
            }
            val shiftEnd = StampConfirmHelper.findActiveShiftEndForClockOut(freshShiftTimes, inDt, shifts, now)
            val earlyOut = StampConfirmHelper.detectEarlyClockOut(shiftEnd, now, zone)
            if (earlyOut != null) {
                val (remainingMins, endDt) = earlyOut
                return DemoModeHelper.str(this, R.string.ui_24eafef5) to
                    DemoModeHelper.str(
                        this,
                        R.string.stamp_confirm_early_out,
                        endDt.format(FMT_TIME),
                        formatDurationShort(remainingMins)
                    )
            }
        }

        return null
    }

    private fun showOffHoursConfirm(header: String, body: String, onConfirm: () -> Unit) {
        if (isCompleted || isClosing || isFinishing || isDestroyed) return
        isAwaitingConfirm = true
        cancelTimeout()
        greetingJob?.cancel()
        greetingText.visibility = View.GONE
        UiStyleHelper.performStampInfoHaptic(this)

        val (warnBg, warnStroke, warnFg) = UiStyleHelper.warningColors(this)
        cardContainer.animateAccentColor(UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(this)), durationMs = 260L)
        indicatorView.animateToResult(
            isSuccess = false,
            fillColor = UiStyleHelper.parseColorCached(warnBg),
            strokeColor = UiStyleHelper.parseColorCached(warnStroke),
            iconColor = UiStyleHelper.parseColorCached(warnFg)
        )
        animateTextSwap(titleText, header)
        animateTextSwap(statusText, body)
        btnConfirmProceed.setOnClickListener {
            UiStyleHelper.performTickHaptic(it, strong = true)
            onConfirm()
        }
        confirmRow.visibility = View.VISIBLE
    }

    private fun executeRealQuickStamp(isEnding: Boolean, targetText: String) {
        startGreetingLoad(isEnding)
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

    private fun handleDemoQuickStamp(wantIn: Boolean, targetText: String) {
        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c7cd8e9a)
        activeJob = scope.launch {
            delay(550L)
            val prefs = numeronPrefs()
            val currentlyIn = prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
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

    override fun onDestroy() {
        isCompleted = true
        isClosing = true
        activeJob?.cancel()
        greetingJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        cancelTimeout()
        if (::indicatorView.isInitialized) indicatorView.stopAnimations()
        if (::cardContainer.isInitialized) cardContainer.cancelAnimations()
        scope.cancel()
        super.onDestroy()
    }
}
