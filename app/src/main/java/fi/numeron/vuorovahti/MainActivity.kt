package fi.numeron.vuorovahti

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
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
import androidx.activity.OnBackPressedCallback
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
import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.YearMonth

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS_ON_SAVE = 101
        private const val REQ_PERMS_TEST_NOTIF = 102
        private const val REQ_PERMS_MANUAL_SYNC = 103
        private const val PREFS_NAME = "NumeronPrefs"
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }

    private var rootContentFrame: ViewGroup? = null
    private var activityRootView: View? = null
    private var contentContainerView: View? = null
    private var bottomNavDividerView: View? = null
    private var bottomNavBarView: View? = null

    private lateinit var nativeStampContainer: FrameLayout
    private lateinit var nativeShiftsContainer: FrameLayout
    private lateinit var nativeRequestsContainer: FrameLayout
    private var nativeStampView: NativeStampView? = null
    private var nativeShiftsView: NativeShiftsView? = null
    private var nativeRequestsView: NativeRequestsView? = null

    private lateinit var bannerDemoMode: TextView
    private lateinit var btnNavStamp: Button
    private lateinit var btnNavRequests: Button
    private lateinit var btnNavShifts: Button
    private lateinit var btnNavSettings: Button
    private lateinit var btnNavClose: Button

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var pendingAction: Action = Action.NONE
    private var pendingTestNotifMinutes: Int? = null
    private var currentTab: Tab = Tab.STAMP
    private var lastActiveNavBtn: Button? = null
    private var lastAppliedThemeKey: String = ""

    enum class Action {
        NONE, STAMP_IN, STAMP_OUT
    }

    enum class Tab {
        STAMP, REQUESTS, SHIFTS
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootContentFrame = findViewById(android.R.id.content)
        activityRootView = findViewById(R.id.activityRoot)
        contentContainerView = findViewById(R.id.contentContainer)
        bottomNavDividerView = findViewById(R.id.bottomNavDivider)
        bottomNavBarView = findViewById(R.id.bottomNavBar)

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

    private fun ensureNativeStampView(): NativeStampView {
        nativeStampView?.let { return it }
        val v = NativeStampView(
            context = this,
            scope = scope,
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
            onOpenRequestSheet = { preselectedDate, preselectedTypeId, _ ->
                ensureNativeRequestsView().openRequestFormSheet(
                    requestId = null,
                    preselectedDate = preselectedDate,
                    preselectedTypeId = preselectedTypeId
                )
            }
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
            onRequestSaved = {
                nativeShiftsView?.refreshFromCacheAndNetwork()
            }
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

    private fun applyAppThemeColors() {
        val isLight = UiStyleHelper.isLight(this)
        val bg = Color.parseColor(UiStyleHelper.bgHex(this))
        val bar = Color.parseColor(UiStyleHelper.barHex(this))
        val divider = Color.parseColor(UiStyleHelper.hairlineHex(this))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))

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

    private fun navigateToTab(tab: Tab, triggerOnShow: Boolean = true) {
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
            SettingsDialogHelper.showSettingsDialog(
                context = this,
                onManualSync = { startCalendarSync() },
                onManageChanges = { CalendarChangeTracker.showManageChangesDialog(this) },
                onTestNotification = { mins -> triggerTestReminderNotification(mins) },
                onSaved = {
                    applyAppThemeColors()
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                    scope.launch(Dispatchers.IO) {
                        CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                        ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
                        QuickStampTileService.requestTileUpdate(this@MainActivity)
                    }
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
                val summary = CalendarChangeTracker.formatSummary(changes, en)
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
        val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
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
                Toast.makeText(
                    this@MainActivity,
                    if (en) "Sync failed – check connection or credentials" else "Synkronointi epäonnistui – tarkista verkkoyhteys tai tunnukset",
                    Toast.LENGTH_LONG
                ).show()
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
        val needCalendar = prefs.getBoolean("sync_calendar_enabled", false)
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
                    val syncEnabled = prefs.getBoolean("sync_calendar_enabled", false)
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
            val syncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
            val calId = if (syncCalendar) CalendarSyncHelper.getTargetCalendarId(this@MainActivity) else null
            val nowYm = YearMonth.now()
            val fetchedMonthSet = setOf(nowYm, nowYm.plusMonths(1))
            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(this@MainActivity, fetchedMonthSet, rawShifts)

            val changes = if (syncCalendar && calId != null) {
                CalendarSyncHelper.syncShiftsToCalendar(this@MainActivity, calId, allShifts, syncedMonths = fetchedMonthSet)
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
                if (currentTab == Tab.SHIFTS) {
                    nativeShiftsView?.onShow(forceNetwork = false)
                } else if (currentTab == Tab.REQUESTS) {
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

    override fun onResume() {
        super.onResume()
        val curThemeKey = UiStyleHelper.themeCacheKey(this)
        if (lastAppliedThemeKey.isNotEmpty() && curThemeKey != lastAppliedThemeKey) {
            applyAppThemeColors()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
