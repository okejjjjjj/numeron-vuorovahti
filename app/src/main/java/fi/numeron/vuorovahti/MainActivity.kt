package fi.numeron.vuorovahti

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.graphics.Color
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.Instant
import java.time.format.DateTimeFormatter
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import kotlinx.coroutines.Job
import android.view.animation.DecelerateInterpolator
import android.util.TypedValue
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS_ON_SAVE = 101
        private const val REQ_PERMS_TEST_NOTIF = 102
        private const val REQ_PERMS_MANUAL_SYNC = 103
        private const val REQ_PERMS_DEMO_WELCOME = 104
        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

        internal fun findIn(context: Context): MainActivity? =
            UiStyleHelper.findHostActivity(context) as? MainActivity

        internal fun refreshStampUnreadBadge(context: Context) {
            findIn(context)?.updateStampUnreadBadge()
        }
    }

    private var rootContentFrame: ViewGroup? = null
    private var activityRootView: View? = null
    private var contentContainerView: View? = null
    private var bottomNavDividerView: View? = null
    private var bottomNavBarView: View? = null
    private var bottomNavContainerView: View? = null
    private var bottomNavIndicatorView: View? = null
    private var navStampUnreadDotView: View? = null
    private var isNavIndicatorPlaced: Boolean = false

    private lateinit var nativeStampContainer: FrameLayout
    private lateinit var nativeShiftsContainer: FrameLayout
    private lateinit var nativeRequestsContainer: FrameLayout
    private var nativeStampView: NativeStampView? = null
    private var nativeShiftsView: NativeShiftsView? = null
    private var nativeRequestsView: NativeRequestsView? = null

    private lateinit var bannerDemoMode: TextView
    private lateinit var bannerPastFetch: LinearLayout
    private lateinit var bannerPastFetchText: TextView
    private lateinit var bannerPastFetchCancel: TextView
    private var pastFetchBannerListener: ((ShiftSyncCoordinator.PastFetchUiState) -> Unit)? = null
    private var lastPastFetchBannerStatus: ShiftSyncCoordinator.PastFetchStatus = ShiftSyncCoordinator.PastFetchStatus.IDLE
    private lateinit var btnNavStamp: Button
    private lateinit var btnNavRequests: Button
    private lateinit var btnNavShifts: Button

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var manualSyncJob: Job? = null
    private var pendingAction: Action = Action.NONE
    private var pendingTestNotifMinutes: Int? = null
    private var pendingTestNotifLivePill: Boolean? = null
    private var pendingPermissionCheckAfterRecreate: Boolean = false
    private var pendingReportReturn: (() -> Unit)? = null
    private var currentTab: Tab = Tab.STAMP
    private var lastActiveNavBtn: Button? = null
    private var lastAppliedThemeKey: String = ""
    private var appliedLightTheme: Boolean = false
    private var appliedLangEn: Boolean = false
    private var pendingSavedDraftComment: String? = null
    private var pendingSavedShiftsMonth: String? = null
    private var pendingSavedPeriodStart: String? = null
    private var pendingSavedWeekListMode: Boolean = false
    private var pendingSavedWeekAnchor: String? = null
    private var pendingSavedReqFilter: String? = null
    private var pendingOnboardingAfterBackupImport: Boolean = false
    private var pendingOnboardingAfterRecreate: Boolean = false
    private var pendingOnboardingFromBackup: Boolean = false

    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            val resumeWelcome = pendingOnboardingAfterBackupImport
            pendingOnboardingAfterBackupImport = false
            if (resumeWelcome && !isFinishing && !isDestroyed) {
                openOnboardingWizard(startStep = 0)
            }
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        scope.launch {
            val preview = withContext(Dispatchers.IO) {
                SettingsBackupManager.inspectBackupFromUri(appCtx, uri)
            }
            if (isFinishing || isDestroyed) return@launch
            if (!preview.valid) {
                val resumeWelcome = pendingOnboardingAfterBackupImport
                pendingOnboardingAfterBackupImport = false
                Toast.makeText(
                    this@MainActivity,
                    preview.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                    Toast.LENGTH_LONG
                ).show()
                if (resumeWelcome) {
                    openOnboardingWizard(startStep = 0)
                }
                return@launch
            }
            val dateText = if (preview.exportedAtMs > 0L) {
                val zdt = Instant.ofEpochMilli(preview.exportedAtMs).atZone(ZoneId.systemDefault())
                "${zdt.toLocalDate().format(ShiftDomainUtils.FMT_DATE_SINGLE)} ${zdt.toLocalTime().format(FMT_TIME)}"
            } else {
                DemoModeHelper.str(this@MainActivity, R.string.backup_preview_unknown_date)
            }
            val bodyMsg = DemoModeHelper.str(
                this@MainActivity,
                R.string.backup_preview_body,
                dateText,
                preview.prefsCount,
                preview.notesCount,
                preview.periodsCount,
                preview.archivedMonthsCount
            )
            UiStyleHelper.showConfirmBottomSheet(
                context = this@MainActivity,
                header = DemoModeHelper.str(this@MainActivity, R.string.backup_preview_title),
                message = bodyMsg,
                positiveLabel = DemoModeHelper.str(this@MainActivity, R.string.backup_preview_confirm_btn),
                style = UiStyleHelper.ConfirmStyle.ACCENT,
                onPositive = {
                    scope.launch importJob@{
                        val res = withContext(Dispatchers.IO) {
                            SettingsBackupManager.importFromUri(appCtx, uri)
                        }
                        if (isFinishing || isDestroyed) return@importJob
                        if (res.success) {
                            Toast.makeText(
                                this@MainActivity,
                                DemoModeHelper.str(
                                    this@MainActivity,
                                    R.string.backup_import_ok,
                                    res.prefsCount,
                                    res.notesCount,
                                    res.periodsCount,
                                    res.archivedMonthsCount
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                            AppCoroutines.launchIo {
                                ShiftNotificationHelper.refreshChannelNames(appCtx)
                                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                                ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx, forceReplace = true)
                                ShiftWidgetProvider.updateAllWidgets(appCtx)
                                QuickStampTileService.requestTileUpdate(appCtx)
                            }
                            val resumeOnboarding = pendingOnboardingAfterBackupImport
                            pendingOnboardingAfterBackupImport = false
                            if (resumeOnboarding) {
                                pendingOnboardingAfterRecreate = true
                                pendingOnboardingFromBackup = true
                            }
                            if (!applyAppThemeColors()) {
                                pendingOnboardingAfterRecreate = false
                                pendingOnboardingFromBackup = false
                                navigateToTab(currentTab)
                                if (resumeOnboarding) {
                                    openOnboardingWizard(startStep = 1, restoredFromBackup = true)
                                }
                            }
                        } else {
                            val resumeWelcome = pendingOnboardingAfterBackupImport
                            pendingOnboardingAfterBackupImport = false
                            Toast.makeText(
                                this@MainActivity,
                                res.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                                Toast.LENGTH_LONG
                            ).show()
                            if (resumeWelcome) {
                                openOnboardingWizard(startStep = 0)
                            }
                        }
                    }
                },
                onNegative = {
                    val resumeWelcome = pendingOnboardingAfterBackupImport
                    pendingOnboardingAfterBackupImport = false
                    if (resumeWelcome && !isFinishing && !isDestroyed) {
                        openOnboardingWizard(startStep = 0)
                    }
                }
            )
        }
    }

    enum class Action {
        NONE, STAMP_IN, STAMP_OUT
    }

    enum class Tab {
        STAMP, REQUESTS, SHIFTS
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DemoModeHelper.wrapLocalizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedLightTheme = UiStyleHelper.isLight(this)
        appliedLangEn = DemoModeHelper.isEnglish(this)
        setTheme(
            when {
                appliedLightTheme -> R.style.Theme_Vuorovahti_Light
                UiStyleHelper.isAmoled(this) -> R.style.Theme_Vuorovahti_Amoled
                else -> R.style.Theme_Vuorovahti_Dark
            }
        )
        super.onCreate(savedInstanceState)
        val initBarStyle = if (appliedLightTheme) {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initBarStyle, navigationBarStyle = initBarStyle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.decorView.isForceDarkAllowed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.animate()
                    .alpha(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { splashScreenView.remove() }
                    .start()
            }
        }
        savedInstanceState?.getString("current_tab")?.let { savedName ->
            try { currentTab = Tab.valueOf(savedName) } catch (_: Exception) {}
        }
        pendingSavedDraftComment = savedInstanceState?.getString("stamp_draft_comment")
        pendingSavedShiftsMonth = savedInstanceState?.getString("shifts_month")
        pendingSavedPeriodStart = savedInstanceState?.getString("shifts_selected_period")
        pendingSavedWeekListMode = savedInstanceState?.getBoolean("shifts_week_list_mode", false) == true
        pendingSavedWeekAnchor = savedInstanceState?.getString("shifts_week_anchor")
        pendingSavedReqFilter = savedInstanceState?.getString("req_filter")
        val shouldRequestPermsAfterRecreate = savedInstanceState?.getBoolean("pending_perm_check", false) == true
        val shouldResumeOnboardingAfterRecreate = savedInstanceState?.getBoolean("pending_onboarding_after_recreate", false) == true
        val shouldResumeOnboardingFromBackup = savedInstanceState?.getBoolean("pending_onboarding_from_backup", false) == true
        window.setBackgroundDrawable(ColorDrawable(UiStyleHelper.parseColorCached(UiStyleHelper.bgHex(this))))
        setContentView(R.layout.activity_main)

        rootContentFrame = findViewById(android.R.id.content)
        activityRootView = findViewById(R.id.activityRoot)
        contentContainerView = findViewById(R.id.contentContainer)
        bottomNavDividerView = findViewById(R.id.bottomNavDivider)
        bottomNavBarView = findViewById(R.id.bottomNavBar)
        bottomNavContainerView = findViewById(R.id.bottomNavContainer)
        bottomNavIndicatorView = findViewById(R.id.bottomNavIndicator)
        navStampUnreadDotView = findViewById(R.id.navStampUnreadDot)
        bottomNavBarView?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            positionNavIndicator(lastActiveNavBtn ?: btnNavStamp, animate = false)
            positionStampUnreadDot()
        }

        nativeStampContainer = findViewById(R.id.nativeStampContainer)
        nativeShiftsContainer = findViewById(R.id.nativeShiftsContainer)
        nativeRequestsContainer = findViewById(R.id.nativeRequestsContainer)

        bannerDemoMode = findViewById(R.id.bannerDemoMode)
        bannerDemoMode.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            openOnboardingWizard(startStep = 1)
        }
        bannerPastFetch = findViewById(R.id.bannerPastFetch)
        bannerPastFetchText = findViewById(R.id.bannerPastFetchText)
        bannerPastFetchCancel = findViewById(R.id.bannerPastFetchCancel)
        bannerPastFetchCancel.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            ShiftSyncCoordinator.cancelPastHistoryFetch()
        }
        val pfListener: (ShiftSyncCoordinator.PastFetchUiState) -> Unit = { st ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    updatePastFetchBanner(st)
                }
            }
        }
        pastFetchBannerListener = pfListener
        ShiftSyncCoordinator.addPastFetchListener(pfListener)
        btnNavStamp = findViewById(R.id.btnNavStamp)
        btnNavRequests = findViewById(R.id.btnNavRequests)
        btnNavShifts = findViewById(R.id.btnNavShifts)

        applyAppThemeColors()

        val insetTarget = rootContentFrame?.getChildAt(0)
        if (insetTarget != null) {
            ViewCompat.setOnApplyWindowInsetsListener(insetTarget) { v, windowInsets ->
                val sysInsets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout()
                )
                val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
                val navContainer = bottomNavContainerView
                if (!isNavRail() && navContainer != null) {
                    val imeVisible = imeInsets.bottom > sysInsets.bottom
                    val rootBottom = if (imeVisible) imeInsets.bottom else 0
                    val navBottom = if (imeVisible) 0 else sysInsets.bottom
                    v.setPadding(sysInsets.left, sysInsets.top, sysInsets.right, rootBottom)
                    navContainer.setPadding(0, 0, 0, navBottom)
                } else {
                    val bottomPad = maxOf(sysInsets.bottom, imeInsets.bottom)
                    v.setPadding(sysInsets.left, sysInsets.top, sysInsets.right, bottomPad)
                    navContainer?.setPadding(0, 0, 0, 0)
                }
                windowInsets
            }
            ViewCompat.requestApplyInsets(insetTarget)
        }

        setupBottomBar()
        setupBackNavigation()
        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)
        if (savedInstanceState == null && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            activityRootView?.let { root ->
                root.alpha = 0f
                root.animate()
                    .alpha(1f)
                    .setDuration(160L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                if (shouldRequestPermsAfterRecreate) {
                    requestNeededPermissionsForSettings()
                }
                if (shouldResumeOnboardingAfterRecreate) {
                    openOnboardingWizard(startStep = 1, restoredFromBackup = shouldResumeOnboardingFromBackup)
                } else {
                    maybeShowOnboardingOrDemoWelcome()
                }
            }
        }

        scope.launch(Dispatchers.IO) {
            // Lämmittää kriittiset tunnukset ja istuntoevästeet heti ensimmäistä verkkopyyntöä varten
            SecureCredentialManager.getUsername(this@MainActivity)
            val savedBaseUrl = UrlNormalizer.getSavedBaseUrl(this@MainActivity)
            if (savedBaseUrl.isNotBlank()) {
                SessionCookieStore.getCookieHeader(this@MainActivity, savedBaseUrl)
            }
            // Lyhyt viive, jotta ensipiirto ja etusivun välimuistiluku eivät kilpaile levy-I/O:sta
            delay(300L)
            if (isFinishing || isDestroyed) return@launch
            PeriodBalanceManager.preload(this@MainActivity)
            DayNotesManager.preload(this@MainActivity)
            ShiftRequestsHelper.preload(this@MainActivity)
            CalendarChangeTracker.preload(this@MainActivity)
            AppAnnouncementsHelper.preload(this@MainActivity)
            NumeronCacheStore.loadCachedBulletins(this@MainActivity)
            NumeronCacheStore.getCurrentBulletinDeadlines(this@MainActivity)
            NumeronApiClient.preloadForgottenStampTemplateFromDisk(this@MainActivity)
            NumeronRequestsApi.preloadFormTemplatesFromDisk(this@MainActivity)
            delay(1200L)
            if (!isFinishing && !isDestroyed) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                ShiftReminderScheduler.scheduleShiftReminders(this@MainActivity)
                if (!DemoModeHelper.isDemoEnabled(this@MainActivity)) {
                    SupportBillingHelper.consumeUnfinishedPurchasesInBackground(this@MainActivity)
                    NumeronApiClient.prefetchForgottenStampTemplate(this@MainActivity)
                    NumeronRequestsApi.prefetchNewRequestFormTemplate(this@MainActivity)
                }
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
        val openSalarySettings = incoming?.getBooleanExtra("OPEN_SALARY_SETTINGS", false) == true
        val expandTaxCard = incoming?.getBooleanExtra("EXPAND_TAX_CARD", false) == true
        if (openSalarySettings) {
            incoming?.removeExtra("OPEN_SALARY_SETTINGS")
            incoming?.removeExtra("EXPAND_TAX_CARD")
        }
        val openShiftsDateRaw = incoming?.getStringExtra("OPEN_SHIFTS_DATE")
        if (openShiftsDateRaw != null) {
            incoming.removeExtra("OPEN_SHIFTS_DATE")
        }
        val openShiftsDate = try {
            openShiftsDateRaw?.let { LocalDate.parse(it) }
        } catch (_: Exception) {
            null
        }

        when {
            pendingAction == Action.STAMP_IN || pendingAction == Action.STAMP_OUT -> navigateToTab(Tab.STAMP)
            openRequests -> navigateToTab(Tab.REQUESTS)
            openShiftsDate != null -> {
                navigateToTab(Tab.SHIFTS, triggerOnShow = false)
                ensureNativeShiftsView().jumpToDate(openShiftsDate)
            }
            isInitialLaunch -> navigateToTab(currentTab)
        }

        if (openChanges) {
            CalendarChangeTracker.showManageChangesDialog(this)
        }
    }

    internal fun refreshAfterUnitMergeChange() {
        nativeShiftsView?.renderCalendarGridIfChanged(forceRender = true)
        val appCtx = applicationContext
        AppCoroutines.launchIo {
            ShiftWidgetProvider.updateAllWidgets(appCtx)
            QuickStampTileService.requestTileUpdate(appCtx)
        }
    }

    internal fun openCalendarDate(targetDate: LocalDate) {
        pendingReportReturn = null
        nativeShiftsView?.clearFocusHighlight(notifyCleared = false)
        navigateToTab(Tab.SHIFTS, triggerOnShow = false)
        ensureNativeShiftsView().jumpToDate(targetDate)
    }

    internal fun openCalendarHighlight(
        highlight: CalendarFocusHighlight,
        onReturnToReport: (() -> Unit)? = null
    ) {
        val originTab = currentTab
        val returnAction: (() -> Unit)? = onReturnToReport?.let { reopen ->
            {
                pendingReportReturn = null
                nativeShiftsView?.clearFocusHighlight(notifyCleared = false)
                if (currentTab != originTab) {
                    navigateToTab(originTab, triggerOnShow = false)
                }
                reopen()
            }
        }
        pendingReportReturn = returnAction
        navigateToTab(Tab.SHIFTS, triggerOnShow = false)
        ensureNativeShiftsView().jumpToHighlight(
            highlight = highlight,
            onBackToSource = returnAction,
            onCleared = { pendingReportReturn = null }
        )
    }

    private fun ensureNativeStampView(): NativeStampView {
        nativeStampView?.let { return it }
        val v = NativeStampView(
            context = this,
            scope = scope,
            onOpenSettings = { openSettingsToTab(0) },
            onOpenAppMenu = { openAppMenu() },
            onOpenCalendarDate = { targetDate ->
                openCalendarDate(targetDate)
            }
        )
        nativeStampContainer.removeAllViews()
        nativeStampContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pendingSavedDraftComment?.let { draft ->
            if (draft.isNotEmpty()) v.restoreCommentDraft(draft)
            pendingSavedDraftComment = null
        }
        nativeStampView = v
        return v
    }

    private fun ensureNativeShiftsView(): NativeShiftsView {
        nativeShiftsView?.let { return it }
        val v = NativeShiftsView(
            context = this,
            scope = scope,
            onOpenRequestSheet = { preselectedDate, preselectedTypeId, _ ->
                ensureNativeRequestsView().openRequestFormSheet(
                    requestId = null,
                    preselectedDate = preselectedDate,
                    preselectedTypeId = preselectedTypeId
                )
            },
            onEditRequest = { reqId ->
                ensureNativeRequestsView().openRequestFormSheet(requestId = reqId)
            },
            onOpenAppMenu = { openAppMenu() }
        )
        nativeShiftsContainer.removeAllViews()
        nativeShiftsContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pendingSavedShiftsMonth?.let { ymStr ->
            try { v.displayedMonth = java.time.YearMonth.parse(ymStr) } catch (_: Exception) {}
            pendingSavedShiftsMonth = null
        }
        pendingSavedPeriodStart?.let { pStr ->
            try { v.selectedPeriodStart = java.time.LocalDate.parse(pStr) } catch (_: Exception) {}
            pendingSavedPeriodStart = null
        }
        pendingSavedWeekAnchor?.let { wStr ->
            try { v.activeWeekAnchorDate = java.time.LocalDate.parse(wStr) } catch (_: Exception) {}
            pendingSavedWeekAnchor = null
        }
        if (pendingSavedWeekListMode && v.isTwoPaneLandscape) {
            pendingSavedWeekListMode = false
            val anchor = v.activeWeekAnchorDate
                ?: if (java.time.YearMonth.now() == v.displayedMonth) LocalDate.now() else v.displayedMonth.atDay(1)
            v.post { v.enterLandscapeWeekListMode(anchor) }
        } else {
            pendingSavedWeekListMode = false
        }
        nativeShiftsView = v
        return v
    }

    internal fun ensureNativeRequestsViewForRequest(): NativeRequestsView = ensureNativeRequestsView()

    private fun ensureNativeRequestsView(): NativeRequestsView {
        nativeRequestsView?.let { return it }
        val v = NativeRequestsView(
            context = this,
            scope = scope,
            onRequestSaved = {
                nativeShiftsView?.refreshFromCacheAndNetwork()
            },
            onOpenAppMenu = { openAppMenu() }
        )
        nativeRequestsContainer.removeAllViews()
        nativeRequestsContainer.addView(
            v,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pendingSavedReqFilter?.let { flt ->
            v.restoreFilter(flt)
            pendingSavedReqFilter = null
        }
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
                if (t == Tab.STAMP && container.visibility == View.VISIBLE) {
                    nativeStampView?.onHide()
                }
                container.visibility = View.GONE
            }
        }
    }

    private fun applyAppThemeColors(): Boolean {
        val isLight = UiStyleHelper.isLight(this)
        val isLangEn = DemoModeHelper.isEnglish(this)
        if (lastAppliedThemeKey.isNotEmpty() && (isLight != appliedLightTheme || isLangEn != appliedLangEn)) {
            recreate()
            return true
        }
        val bg = UiStyleHelper.parseColorCached(UiStyleHelper.bgHex(this))
        val bar = UiStyleHelper.parseColorCached(UiStyleHelper.barHex(this))
        val divider = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(this))

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }
        window.setBackgroundDrawable(ColorDrawable(bg))
        rootContentFrame?.setBackgroundColor(bg)
        activityRootView?.setBackgroundColor(bg)
        contentContainerView?.setBackgroundColor(bg)
        nativeStampContainer.setBackgroundColor(bg)
        nativeShiftsContainer.setBackgroundColor(bg)
        nativeRequestsContainer.setBackgroundColor(bg)
        bottomNavDividerView?.setBackgroundColor(divider)
        bottomNavContainerView?.setBackgroundColor(bar)
        bottomNavIndicatorView?.background = UiStyleHelper.navIndicatorBg(this)
        navStampUnreadDotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(this@MainActivity)))
            setStroke(UiStyleHelper.dp(this@MainActivity, 1), bar)
        }
        updateStampUnreadBadge()
        bannerDemoMode.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.demoBannerHex(this)))
        bannerPastFetch.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.pastFetchBannerHex(this)))

        lastActiveNavBtn?.let { setActiveTab(it, animateIndicator = false) }

        lastAppliedThemeKey = UiStyleHelper.themeCacheKey(this)
        nativeStampView?.applyThemeColors()
        nativeShiftsView?.applyThemeColors()
        nativeRequestsView?.applyThemeColors()
        return false
    }

    private fun animateTabReveal(target: View) {
        target.animate().cancel()
        if (!UiStyleHelper.areAnimationsEnabled(this)) {
            target.alpha = 1f
            target.visibility = View.VISIBLE
            return
        }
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
        bannerDemoMode.visibility = if (isDemo) View.VISIBLE else View.GONE
        bannerDemoMode.text = DemoModeHelper.str(this, R.string.demo_banner_text)
        btnNavStamp.text = DemoModeHelper.str(this, R.string.nav_stamp)
        btnNavRequests.text = DemoModeHelper.str(this, R.string.nav_requests)
        btnNavShifts.text = DemoModeHelper.str(this, R.string.nav_shifts)
    }

    private fun updatePastFetchBanner(state: ShiftSyncCoordinator.PastFetchUiState) {
        val prevStatus = lastPastFetchBannerStatus
        lastPastFetchBannerStatus = state.status
        if (prevStatus == ShiftSyncCoordinator.PastFetchStatus.RUNNING &&
            state.status == ShiftSyncCoordinator.PastFetchStatus.DONE
        ) {
            nativeShiftsView?.reloadFromCacheAfterPastFetch()
        }
        if (state.status == ShiftSyncCoordinator.PastFetchStatus.RUNNING) {
            bannerPastFetch.visibility = View.VISIBLE
            bannerPastFetchCancel.text = DemoModeHelper.str(this, R.string.past_fetch_cancel_btn)
            bannerPastFetchText.text = if (state.phaseComments) {
                if (state.total > 0) {
                    DemoModeHelper.str(this, R.string.past_fetch_progress_comments_count, state.done, state.total)
                } else {
                    DemoModeHelper.str(this, R.string.past_fetch_progress_comments)
                }
            } else {
                DemoModeHelper.str(this, R.string.past_fetch_progress_months, state.done, state.total)
            }
        } else {
            bannerPastFetch.visibility = View.GONE
        }
    }

    private fun navigateToTab(tab: Tab, triggerOnShow: Boolean = true) {
        if (tab != Tab.SHIFTS) {
            pendingReportReturn = null
            nativeShiftsView?.clearFocusHighlight(notifyCleared = false)
        }
        currentTab = tab
        updateDemoBanner()

        when (tab) {
            Tab.STAMP -> setActiveTab(btnNavStamp)
            Tab.REQUESTS -> setActiveTab(btnNavRequests)
            Tab.SHIFTS -> setActiveTab(btnNavShifts)
        }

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
                DemoModeHelper.str(this, R.string.toast_refreshing_stamp),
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
                DemoModeHelper.str(this, R.string.toast_refreshing_requests),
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
                DemoModeHelper.str(this, R.string.toast_jumped_current_month),
                Toast.LENGTH_SHORT
            ).show()
            true
        }


    }


    private fun openAppMenu() {
        val shiftsView = nativeShiftsView
        val isShifts = currentTab == Tab.SHIFTS && shiftsView != null
        val reportYear = if (isShifts && shiftsView != null) {
            shiftsView.displayedMonth.year
        } else {
            LocalDate.now().year
        }
        AppMenuSheetHelper.show(
            context = this,
            isShiftsTab = isShifts,
            shiftsStatusText = shiftsView?.lastStatusText.orEmpty(),
            isOnCurrentMonth = shiftsView?.isOnCurrentMonth() ?: true,
            reportYear = reportYear,
            onOpenSettings = { openSettingsToTab(0) },
            onJumpToCurrentMonth = shiftsView?.let { sv -> { sv.jumpToCurrentMonth() } },
            onRefreshMonth = shiftsView?.let { sv -> { sv.loadMonth(forceNetwork = true, fromSwipe = false) } },
            onShareShifts = shiftsView?.let { sv -> { sv.openShareMenu() } },
            onOpenYearlyReport = { yr -> YearlyReportHelper.showDialog(this, yr) },
            onOpenHallOfFame = { YearlyShowcaseHelper.showHallOfFameDialog(this) },
            onOpenAbsurdStats = { CareerEasterEggHelper.showAbsurdCareerStatsSheet(this) },
            onManualSync = { startCalendarSync() },
            onManageChanges = {
                CalendarChangeTracker.showManageChangesDialog(this) {
                    if (DemoModeHelper.isDemoEnabled(this)) {
                        nativeShiftsView?.loadMonth(forceNetwork = false, fromSwipe = false)
                    } else {
                        nativeShiftsView?.renderCalendarGridIfChanged(forceRender = true)
                    }
                }
            }
        )
    }

    internal fun openSettingsToTab(
        initialTabIndex: Int = 0,
        scrollToPastFetch: Boolean = false
    ) {
        SettingsDialogHelper.showSettingsDialog(
            context = this,
            onManualSync = { startCalendarSync() },
            onManageChanges = {
                CalendarChangeTracker.showManageChangesDialog(this) {
                    if (DemoModeHelper.isDemoEnabled(this)) {
                        nativeShiftsView?.loadMonth(forceNetwork = false, fromSwipe = false)
                    } else {
                        nativeShiftsView?.renderCalendarGridIfChanged(forceRender = true)
                    }
                }
            },
            onTestNotification = { mins, livePill -> triggerTestReminderNotification(mins, livePill) },
            onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
            onImportBackup = {
                pendingOnboardingAfterBackupImport = false
                backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onOpenOnboarding = {
                openOnboardingWizard(startStep = 0)
            },
            initialTabIndex = initialTabIndex,
            scrollToPastFetch = scrollToPastFetch,
            onSaved = {
                val appCtx = applicationContext
                AppCoroutines.launchIo {
                    ShiftNotificationHelper.refreshChannelNames(appCtx)
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx)
                    ShiftWidgetProvider.updateAllWidgets(appCtx)
                    QuickStampTileService.requestTileUpdate(appCtx)
                }
                pendingPermissionCheckAfterRecreate = true
                if (applyAppThemeColors()) {
                    return@showSettingsDialog
                }
                pendingPermissionCheckAfterRecreate = false
                navigateToTab(currentTab)
                requestNeededPermissionsForSettings()
                maybeShowDemoWelcomeCard()
            }
        )
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when (currentTab) {
                        Tab.SHIFTS -> {
                            val returnToReport = pendingReportReturn
                            if (returnToReport != null) {
                                returnToReport()
                                return
                            }
                            val shiftsView = nativeShiftsView
                            if (shiftsView != null && shiftsView.handleBackPress()) {
                                return
                            }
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
                            if (ShiftSyncCoordinator.isPastHistoryFetchRunning()) {
                                Toast.makeText(
                                    this@MainActivity,
                                    DemoModeHelper.str(this@MainActivity, R.string.past_fetch_exit_blocked),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                finishAndRemoveTask()
                            }
                        }
                    }
                }
            }
        )
    }

    private fun triggerTestReminderNotification(overrideMinutes: Int? = null, overrideLivePill: Boolean? = null) {
        val prefs = numeronPrefs()
        val reminderMins = (overrideMinutes ?: prefs.getInt(PrefKeys.REMINDER_MINUTES, 15)).coerceIn(1, 240)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTestNotifMinutes = reminderMins
            pendingTestNotifLivePill = overrideLivePill
            requestPermissionsIfMissing(
                needCalendar = false,
                needNotifications = true,
                requestCode = REQ_PERMS_TEST_NOTIF
            )
            return
        }
        pendingTestNotifMinutes = null
        pendingTestNotifLivePill = null
        val timeStr = LocalTime.now().plusMinutes(reminderMins.toLong()).format(FMT_TIME)
        ShiftReminderReceiver().showReminderNotification(
            context = this,
            shiftTitle = DemoModeHelper.str(this@MainActivity, R.string.ui_f80c1cf5),
            timeStr = timeStr,
            isEnding = false,
            isTest = true,
            targetTimeMs = System.currentTimeMillis() + reminderMins * 60_000L,
            overrideLivePill = overrideLivePill
        )
    }

    private fun isNavRail(): Boolean =
        (bottomNavBarView as? LinearLayout)?.orientation == LinearLayout.VERTICAL

    private fun positionNavIndicator(targetBtn: Button, animate: Boolean) {
        val ind = bottomNavIndicatorView ?: return
        val bar = bottomNavBarView ?: return
        if (isNavRail()) {
            val btnH = targetBtn.height
            if (btnH <= 0) return
            val targetY = bar.top + targetBtn.top + UiStyleHelper.dp(this, 6).toFloat()
            ind.translationX = 0f
            ind.animate().cancel()
            if (!isNavIndicatorPlaced || !animate || !UiStyleHelper.areAnimationsEnabled(this)) {
                ind.translationY = targetY
                ind.visibility = View.VISIBLE
                isNavIndicatorPlaced = true
            } else {
                ind.visibility = View.VISIBLE
                ind.animate()
                    .translationY(targetY)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            return
        }
        val btnW = targetBtn.width
        val indW = ind.width.takeIf { it > 0 } ?: UiStyleHelper.dp(this, 56)
        if (btnW <= 0) return
        val targetX = bar.left + targetBtn.left + (btnW - indW) / 2f
        ind.translationY = 0f
        ind.animate().cancel()
        if (!isNavIndicatorPlaced || !animate || !UiStyleHelper.areAnimationsEnabled(this)) {
            ind.translationX = targetX
            ind.visibility = View.VISIBLE
            isNavIndicatorPlaced = true
        } else {
            ind.visibility = View.VISIBLE
            ind.animate()
                .translationX(targetX)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun positionStampUnreadDot() {
        val dot = navStampUnreadDotView ?: return
        val bar = bottomNavBarView ?: return
        val btnW = btnNavStamp.width
        if (btnW <= 0) return
        val centerX = bar.left + btnNavStamp.left + btnW / 2f
        dot.translationX = centerX + UiStyleHelper.dp(this, 10).toFloat()
        dot.translationY = if (isNavRail()) {
            bar.top + btnNavStamp.top + UiStyleHelper.dp(this, 10).toFloat()
        } else {
            0f
        }
    }

    internal fun updateStampUnreadBadge() {
        val dot = navStampUnreadDotView ?: return
        val hasUnread = try {
            AppAnnouncementsHelper.getVisibleAnnouncements(this).any {
                AppAnnouncementsHelper.isUnread(this, it)
            }
        } catch (_: Exception) {
            false
        }
        dot.visibility = if (hasUnread) View.VISIBLE else View.GONE
        if (hasUnread) {
            positionStampUnreadDot()
        }
    }

    private fun setActiveTab(activeBtn: Button, animateIndicator: Boolean = true) {
        val changed = lastActiveNavBtn != activeBtn
        lastActiveNavBtn = activeBtn
        val activeText = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(this))
        val activeIcon = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        val inactiveColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(this))
        val activeIconTint = ColorStateList.valueOf(activeIcon)
        val inactiveIconTint = ColorStateList.valueOf(inactiveColor)
        val tabs = listOf(btnNavStamp, btnNavRequests, btnNavShifts)
        for (btn in tabs) {
            btn.setBackgroundResource(R.drawable.nav_btn_inactive)
            if (btn == activeBtn) {
                btn.setTextColor(activeText)
                btn.setTypeface(btn.typeface, Typeface.BOLD)
                TextViewCompat.setCompoundDrawableTintList(btn, activeIconTint)
            } else {
                btn.setTextColor(inactiveColor)
                btn.setTypeface(btn.typeface, Typeface.NORMAL)
                TextViewCompat.setCompoundDrawableTintList(btn, inactiveIconTint)
            }
        }
        positionNavIndicator(activeBtn, animate = animateIndicator && changed)
    }

    private fun showSyncCompletionFeedback(
        syncCalendar: Boolean,
        calId: Long?,
        changes: List<CalendarChangeItem>,
        shiftCount: Int,
        isDemo: Boolean,
        autoAcceptedNewCount: Int = 0
    ) {
        if (isFinishing || isDestroyed) return
        when {
            syncCalendar && calId == null -> {
                val msg = if (isDemo) {
                    DemoModeHelper.str(this@MainActivity, R.string.ui_6086bacd)
                } else {
                    DemoModeHelper.str(this@MainActivity, R.string.sync_no_cal_selected, shiftCount)
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
            changes.isNotEmpty() -> {
                val summary = CalendarChangeTracker.formatSummary(this, changes)
                val msg = if (isDemo) {
                    DemoModeHelper.str(this@MainActivity, R.string.sync_demo_changes, summary)
                } else {
                    DemoModeHelper.str(this@MainActivity, R.string.sync_cal_updated_summary, summary)
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                CalendarChangeTracker.showManageChangesDialog(this)
            }
            autoAcceptedNewCount > 0 -> {
                val msg = DemoModeHelper.str(this@MainActivity, R.string.sync_new_schedule_toast, autoAcceptedNewCount)
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            else -> {
                val msg = when {
                    isDemo && syncCalendar -> DemoModeHelper.str(this@MainActivity, R.string.ui_7456e508)
                    isDemo -> DemoModeHelper.str(this@MainActivity, R.string.sync_demo_shifts_updated, shiftCount)
                    syncCalendar -> DemoModeHelper.str(this@MainActivity, R.string.sync_cal_up_to_date, shiftCount)
                    else -> DemoModeHelper.str(this@MainActivity, R.string.sync_shifts_updated, shiftCount)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startCalendarSync(allowPermissionPrompt: Boolean = true) {
        if (manualSyncJob?.isActive == true) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this@MainActivity, R.string.ui_c126832a),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val prefs = numeronPrefs()
        val syncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
        if (DemoModeHelper.isDemoEnabled(this)) {
            manualSyncJob = scope.launch(Dispatchers.IO) {
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(this@MainActivity)
                CalendarSyncHelper.saveCachedShifts(this@MainActivity, demoShifts)
                prefs.edit().putLong(PrefKeys.LAST_CALENDAR_SYNC_MS, System.currentTimeMillis()).apply()
                ShiftReminderScheduler.scheduleShiftReminders(this@MainActivity, null)

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    if (syncCalendar) {
                        Toast.makeText(
                            this@MainActivity,
                            DemoModeHelper.str(this@MainActivity, R.string.demo_sync_no_google_cal, demoShifts.size),
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        showSyncCompletionFeedback(
                            syncCalendar = false,
                            calId = null,
                            changes = emptyList(),
                            shiftCount = demoShifts.size,
                            isDemo = true
                        )
                    }
                }
            }
            return
        }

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

        val baseUrl = getBaseUrl()
        if (baseUrl.isBlank()) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this@MainActivity, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        manualSyncJob = scope.launch {
            val blocked = withContext(Dispatchers.IO) {
                BackgroundAuthHelper.isCredentialBlocked(this@MainActivity)
            }
            if (isFinishing || isDestroyed) return@launch
            if (blocked) {
                Toast.makeText(
                    this@MainActivity,
                    DemoModeHelper.str(this@MainActivity, R.string.ui_8fb23563),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            Toast.makeText(
                this@MainActivity,
                DemoModeHelper.str(this@MainActivity, R.string.ui_c126832a),
                Toast.LENGTH_SHORT
            ).show()

            val syncResult = ShiftSyncCoordinator.fetchAndParseMonths(
                context = this@MainActivity,
                baseUrl = baseUrl,
                includeExtendedLeaves = true
            )
            if (isFinishing || isDestroyed) return@launch
            if (syncResult != null) {
                processSyncedCalendarResult(syncResult, baseUrl)
            } else {
                Toast.makeText(
                    this@MainActivity,
                    DemoModeHelper.str(this@MainActivity, R.string.ui_8c0ddc6d),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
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
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(this, notifId)
        }

        if (intent?.getBooleanExtra("AUTO_STAMP", false) == true) {
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val isTest = intent.getBooleanExtra("IS_TEST", false)
            intent.removeExtra("AUTO_STAMP")
            intent.removeExtra("IS_TEST")

            if (isTest) {
                val dir = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
                val msg = DemoModeHelper.str(this, R.string.test_notif_no_real_stamp, dir)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                return
            }

            pendingAction = if (isEnding) Action.STAMP_OUT else Action.STAMP_IN
            val autoMsg = DemoModeHelper.str(this, R.string.auto_stamp_in_progress)
            Toast.makeText(this, autoMsg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun maybeShowOnboardingOrDemoWelcome() {
        if (OnboardingWizardDialog.shouldShowOnLaunch(this)) {
            openOnboardingWizard(startStep = 0)
            return
        }
        maybeShowDemoWelcomeCard()
    }

    internal fun openOnboardingWizard(startStep: Int = 0, restoredFromBackup: Boolean = false) {
        OnboardingWizardDialog.show(
            context = this,
            startStep = startStep,
            restoredFromBackup = restoredFromBackup,
            onImportBackup = {
                pendingOnboardingAfterBackupImport = true
                backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onFinished = { startedRealUse ->
                if (isFinishing || isDestroyed) return@show
                pendingPermissionCheckAfterRecreate = startedRealUse
                if (applyAppThemeColors()) {
                    return@show
                }
                pendingPermissionCheckAfterRecreate = false
                navigateToTab(currentTab)
                if (startedRealUse) {
                    requestNeededPermissionsForSettings()
                }
            }
        )
    }

    private fun maybeShowDemoWelcomeCard() {
        if (!DemoModeHelper.isDemoEnabled(this)) return
        DemoModeHelper.ensureDemoSessionInitialized(this)
        val hasNotifPerm = ShiftReminderReceiver.canPostNotifications(this)
        if (hasNotifPerm) {
            DemoModeHelper.triggerDemoUpcomingShiftNotificationIfReady(this)
        }
        if (!DemoModeHelper.shouldShowDemoWelcome(this)) return

        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(this))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this))
        val altBg = UiStyleHelper.cardAltHex(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        val dialog = UiStyleHelper.createBottomSheetDialog(this, root)

        val titleTv = TextView(this).apply {
            text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_title)
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(titleTv)

        val bodyText = buildString {
            append(DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_body))
            if (!hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                append("\n\n")
                append(DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_perm_note))
            }
        }
        val bodyTv = TextView(this).apply {
            text = bodyText
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(0f, 1.25f)
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(bodyTv)

        if (!hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val btnAllow = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_allow_notif)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.onAccentTextHex()))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.primaryButtonBg(this@MainActivity, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                    requestPermissionsIfMissing(
                        needCalendar = false,
                        needNotifications = true,
                        requestCode = REQ_PERMS_DEMO_WELCOME
                    )
                }
            }
            root.addView(
                btnAllow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                )
            )

            val btnSkip = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_continue_no_notif)
                isAllCaps = false
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(this@MainActivity, altBg, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                }
            }
            root.addView(
                btnSkip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(44)
                ).apply { topMargin = dp(8) }
            )
        } else {
            val btnOk = Button(this).apply {
                text = DemoModeHelper.str(this@MainActivity, R.string.demo_welcome_ok)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.onAccentTextHex()))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.primaryButtonBg(this@MainActivity, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
                    dialog.dismiss()
                }
            }
            root.addView(
                btnOk,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                )
            )
        }

        dialog.setOnCancelListener {
            DemoModeHelper.markDemoWelcomeDismissed(this@MainActivity)
        }
        dialog.show()
    }

    private fun requestNeededPermissionsForSettings() {
        if (DemoModeHelper.isDemoEnabled(this)) return
        val prefs = numeronPrefs()
        val needCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
        val needCalendarReadOnly = !needCalendar && prefs.getBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, false)
        val needNotifications = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true) ||
            prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true) ||
            prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true) ||
            prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true) ||
            needCalendar
        requestPermissionsIfMissing(
            needCalendar = needCalendar,
            needCalendarReadOnly = needCalendarReadOnly,
            needNotifications = needNotifications,
            requestCode = REQ_PERMS_ON_SAVE
        )
    }

    private fun requestPermissionsIfMissing(
        needCalendar: Boolean,
        needNotifications: Boolean,
        requestCode: Int,
        needCalendarReadOnly: Boolean = false
    ) {
        val perms = mutableListOf<String>()
        if (needCalendar) {
            perms.add(Manifest.permission.READ_CALENDAR)
            perms.add(Manifest.permission.WRITE_CALENDAR)
        } else if (needCalendarReadOnly) {
            perms.add(Manifest.permission.READ_CALENDAR)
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
                    val appCtx = applicationContext
                    val readCalGranted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.READ_CALENDAR
                    ) == PackageManager.PERMISSION_GRANTED
                    val calGranted = readCalGranted &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.WRITE_CALENDAR
                        ) == PackageManager.PERMISSION_GRANTED
                    scope.launch(Dispatchers.IO) {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx)
                        val prefs = appCtx.numeronPrefs()
                        if (readCalGranted &&
                            CalendarSyncHelper.isConflictCheckEnabled(appCtx) &&
                            CalendarSyncHelper.getConflictCalendarIds(appCtx).isEmpty()
                        ) {
                            val readable = SettingsSystemHelper.getReadableCalendars(appCtx)
                            if (readable.isNotEmpty()) {
                                val syncTargetId = prefs.getLong(PrefKeys.CALENDAR_ID, -1L)
                                val fallback = readable.firstOrNull { it.id == syncTargetId } ?: readable.first()
                                CalendarSyncHelper.saveConflictCalendarIds(appCtx, setOf(fallback.id))
                            }
                        }
                        val syncEnabled = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
                        val neverSyncedCal = prefs.getLong(PrefKeys.LAST_CALENDAR_SYNC_MS, 0L) <= 0L
                        if (calGranted &&
                            syncEnabled &&
                            !DemoModeHelper.isDemoEnabled(appCtx) &&
                            (neverSyncedCal || !CalendarSyncHelper.hasCachedShifts(appCtx)) &&
                            UrlNormalizer.getSavedBaseUrl(appCtx).isNotEmpty()
                        ) {
                            ShiftReminderReceiver.triggerImmediateSync(appCtx)
                        }
                    }
                }
            }
            REQ_PERMS_TEST_NOTIF -> {
                val mins = pendingTestNotifMinutes
                val livePill = pendingTestNotifLivePill
                pendingTestNotifMinutes = null
                pendingTestNotifLivePill = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    triggerTestReminderNotification(mins, livePill)
                }
            }
            REQ_PERMS_MANUAL_SYNC -> {
                startCalendarSync(allowPermissionPrompt = false)
            }
            REQ_PERMS_DEMO_WELCOME -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    DemoModeHelper.triggerDemoUpcomingShiftNotificationIfReady(this)
                    val appCtx = applicationContext
                    scope.launch(Dispatchers.IO) {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    }
                }
            }
        }
    }

    private fun processSyncedCalendarResult(
        syncResult: ShiftSyncCoordinator.SyncResult,
        baseUrl: String
    ) {
        scope.launch(Dispatchers.IO) {
            val prefs = numeronPrefs()
            val syncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
            val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                this@MainActivity,
                syncResult.fetchedMonths,
                syncResult.shifts,
                updateWidgets = false
            )

            val partition = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendarDetailed(
                    this@MainActivity,
                    calId,
                    allShifts,
                    syncedMonths = syncResult.fetchedMonths
                )
            } else {
                prefs.edit().putLong(PrefKeys.LAST_CALENDAR_SYNC_MS, System.currentTimeMillis()).apply()
                CalendarSyncHelper.SyncChangePartition(emptyList(), emptyList())
            }
            ShiftReminderScheduler.scheduleShiftReminders(this@MainActivity, calId)
            if (prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true) && baseUrl.isNotBlank()) {
                ShiftReminderReceiver.syncRequestsAndNotify(this@MainActivity, baseUrl)
            }
            ShiftReminderReceiver.deferImminentBackgroundSync(this@MainActivity)
            ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
            QuickStampTileService.requestTileUpdate(this@MainActivity)

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (currentTab == Tab.SHIFTS) {
                    nativeShiftsView?.onShow(forceNetwork = false)
                } else if (currentTab == Tab.REQUESTS) {
                    nativeRequestsView?.refreshAfterWebEdit()
                }
                showSyncCompletionFeedback(
                    syncCalendar = syncCalendar,
                    calId = calId,
                    changes = partition.reviewableChanges,
                    shiftCount = allShifts.size,
                    isDemo = false,
                    autoAcceptedNewCount = partition.autoAcceptedNewSchedule.size
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val curThemeKey = UiStyleHelper.themeCacheKey(this)
        val curLangEn = DemoModeHelper.isEnglish(this)
        if (lastAppliedThemeKey.isNotEmpty() && (curThemeKey != lastAppliedThemeKey || curLangEn != appliedLangEn)) {
            applyAppThemeColors()
        }
        nativeStampView?.refreshAppAnnouncementsCard()
        updateStampUnreadBadge()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("current_tab", currentTab.name)
        outState.putBoolean("pending_perm_check", pendingPermissionCheckAfterRecreate)
        outState.putBoolean("pending_onboarding_after_recreate", pendingOnboardingAfterRecreate)
        outState.putBoolean("pending_onboarding_from_backup", pendingOnboardingFromBackup)
        nativeStampView?.getCommentDraft()?.takeIf { it.isNotEmpty() }?.let {
            outState.putString("stamp_draft_comment", it)
        }
        nativeShiftsView?.displayedMonth?.let {
            outState.putString("shifts_month", it.toString())
        }
        nativeShiftsView?.selectedPeriodStart?.let {
            outState.putString("shifts_selected_period", it.toString())
        }
        nativeShiftsView?.let { sv ->
            outState.putBoolean("shifts_week_list_mode", sv.isCenterWeekListActive)
            sv.activeWeekAnchorDate?.let { outState.putString("shifts_week_anchor", it.toString()) }
        }
        nativeRequestsView?.getCurrentFilter()?.let {
            outState.putString("req_filter", it)
        }
    }

    override fun onDestroy() {
        pastFetchBannerListener?.let { ShiftSyncCoordinator.removePastFetchListener(it) }
        pastFetchBannerListener = null
        scope.cancel()
        super.onDestroy()
    }
}
