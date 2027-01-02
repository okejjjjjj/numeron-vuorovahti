package fi.numeron.vuorovahti

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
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
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import android.view.KeyEvent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.time.YearMonth
import kotlinx.coroutines.withTimeoutOrNull

object SettingsDialogHelper {

    const val PRIVACY_POLICY_URL = "https://github.com/okejjjjjj/numeron-vuorovahti/blob/main/PRIVACY.md"

    val DEFAULT_MORNING_RGB = Color.rgb(22, 101, 74)
    val DEFAULT_EVENING_RGB = Color.rgb(168, 124, 38)
    val DEFAULT_NIGHT_RGB = Color.rgb(106, 58, 128)

    fun getAvailableCalendars(context: Context): List<CalendarOption> =
        SettingsSystemHelper.getAvailableCalendars(context)

    fun getReadableCalendars(context: Context): List<CalendarOption> =
        SettingsSystemHelper.getReadableCalendars(context)

    fun showSettingsDialog(
        context: Context,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit,
        onTestNotification: (Int, Boolean?) -> Unit,
        onSaved: () -> Unit,
        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null,
        onOpenOnboarding: (() -> Unit)? = null,
        initialTabIndex: Int = 0,
        scrollToPastFetch: Boolean = false
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemoActive = DemoModeHelper.isDemoEnabled(context)
        val prefs = context.numeronPrefs()
        val ui = SettingsUiKit(context)
        val isLight = ui.isLight
        val themeCardAltHex = ui.themeCardAltHex
        val themeBtnHex = ui.themeBtnHex
        val themeWarnIcon = ui.themeWarnIcon
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors

        val bgColor = ui.bgColor
        val cardColor = ui.cardColor
        val borderColor = ui.borderColor
        val primaryTextColor = ui.primaryTextColor
        val secondaryTextColor = ui.secondaryTextColor
        val mutedTextColor = ui.mutedTextColor
        val posTextColor = ui.posTextColor
        val negTextColor = ui.negTextColor
        val warnIconColor = ui.warnIconColor

        val isWideLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                context.resources.configuration.screenWidthDp >= 600

        val rootContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }

        // === YLÄPALKKI ===
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardColor)
            setPadding(
                context.dp(18),
                context.dp(if (isWideLandscape) 8 else 16),
                context.dp(16),
                context.dp(if (isWideLandscape) 8 else 12)
            )
        }
        val headerTitleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = if (isWideLandscape) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = context.dp(16)
                }
            } else {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        }
        headerTitleCol.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.nav_settings)
            textSize = if (isWideLandscape) 18f else 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor)
        })
        if (!isWideLandscape) {
            headerTitleCol.addView(TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_name)
                textSize = 12f
                setTextColor(mutedTextColor)
                setPadding(0, context.dp(1), 0, 0)
            })
        }
        headerBar.addView(headerTitleCol)

        var dialogRef: Dialog? = null
        var isDialogDismissed = false

        // === 4 VÄLILEHDEN SEGMENTTIPALKKI ===
        val tabBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
        }
        if (isWideLandscape) {
            headerBar.addView(
                tabBar,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            rootContainer.addView(headerBar)
        } else {
            rootContainer.addView(headerBar)
            val tabBarHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cardColor)
                setPadding(context.dp(12), context.dp(2), context.dp(12), context.dp(10))
            }
            tabBarHost.addView(tabBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootContainer.addView(tabBarHost)
        }

        val divider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        // === SISÄLTÖALUE (4 OSION SÄILIÖT + VAAKAPYYHKÄISY) ===
        val contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(16))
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
        val swipeThresholdPx = context.dp(64)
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
            val animOn = UiStyleHelper.areAnimationsEnabled(context)
            if (slideDirection == 0 && animOn) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0 && animOn) {
                        sec.translationX = context.dp(28).toFloat() * slideDirection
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
            tabBar.selectIndex(idx, animate = animatePill && animOn)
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
                setPadding(context.dp(4), context.dp(2), context.dp(4), context.dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = context.dp(34)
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
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = context.dp(12)
            }
        }
        updateBanner.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_6f472e7e)
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(warnIconColor)
        })
        val updateBannerSubTv = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d0ee0e2c)
            textSize = 13f
            setTextColor(UiStyleHelper.parseColorCached(themeWarnFg))
            setPadding(0, context.dp(4), 0, context.dp(8))
        }
        updateBanner.addView(updateBannerSubTv)
        val btnBannerUpdate = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d626165f)
            val (uBg, uBd, uFg) = UiStyleHelper.updateBannerButtonColors(context)
            ui.styleButton(this, uBg, uBd, uFg)
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = context.dp(2)
            setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }
        }
        updateBanner.addView(btnBannerUpdate)
        contentRoot.addView(updateBanner)

        contentRoot.addView(secConn)
        contentRoot.addView(secCal)
        contentRoot.addView(secNotif)
        contentRoot.addView(secAbout)

        val initialSyncCalendar = prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
        val initialShiftReminders = prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
        val initialGuardEnabled = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
        val initialTrackRequests = prefs.getBoolean(PrefKeys.TRACK_REQUESTS, true)
        val initialNotifyShiftChanges = prefs.getBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialGuardEnabled || initialTrackRequests || initialNotifyShiftChanges

        var asyncInitCompleted = false
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        // =====================================================================
        // OSIO 1: YLEISET, YHTEYS & TILA (secConn) -> SettingsConnectionTabBuilder.kt
        // =====================================================================
        var salaryModifiedInSettings = false
        var settingsSavedTriggered = false
        val connTab = SettingsConnectionTabBuilder.build(
            context = context,
            secConn = secConn,
            ui = ui,
            prefs = prefs,
            en = en,
            anyBackgroundEnabled = anyBackgroundEnabled,
            isDialogDismissedProvider = { isDialogDismissed },
            existingPasswordProvider = { existingPassword },
            onWipeDismissAndSave = {
                isDialogDismissed = true
                try { dialogRef?.dismiss() } catch (_: Exception) {}
                onSaved()
            },
            onSalaryChanged = { salaryModifiedInSettings = true },
            onImportBackup = onImportBackup?.let { cb ->
                {
                    isDialogDismissed = true
                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                    cb.invoke()
                }
            }
        )
        val initialThemeMode = connTab.initialThemeMode
        val initialAppLanguage = connTab.initialAppLanguage
        val savedServerUrlPref = connTab.savedServerUrlPref
        val savedOrgPref = connTab.savedOrgPref
        val editOrg = connTab.editOrg
        val editUser = connTab.editUser
        val editPass = connTab.editPass
        val tvTestStatus = connTab.tvTestStatus
        val powerManager = connTab.powerManager
        val batteryOptValueTv = connTab.batteryOptValueTv
        val batteryOptSubTv = connTab.batteryOptSubTv
        val btnManageBulletins = connTab.btnManageBulletins
        val updateBulletinsButtonLabel = connTab.updateBulletinsButtonLabel

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal) -> SettingsCalendarTabBuilder.kt
        // =====================================================================
        val calTab = SettingsCalendarTabBuilder.build(
            context = context,
            secCal = secCal,
            ui = ui,
            prefs = prefs,
            initialSyncCalendar = initialSyncCalendar,
            defaultMorningRgb = DEFAULT_MORNING_RGB,
            defaultEveningRgb = DEFAULT_EVENING_RGB,
            defaultNightRgb = DEFAULT_NIGHT_RGB
        )
        val switchSyncCalendar = calTab.switchSyncCalendar
        val applyCalendarOptions = calTab.applyCalendarOptions
        val initialConflictCheckEnabled = calTab.initialConflictCheckEnabled
        val switchConflictCheck = calTab.switchConflictCheck
        val applyReadableCalendarOptions = calTab.applyReadableCalendarOptions
        val editUserTag = calTab.editUserTag
        val btnSync = calTab.btnSync
        val btnChanges = calTab.btnChanges
        val initialMorningRgb = calTab.initialMorningRgb
        val initialEveningRgb = calTab.initialEveningRgb
        val initialNightRgb = calTab.initialNightRgb
        val initialTintedShifts = calTab.initialTintedShifts
        val shiftStylePicker = calTab.shiftStylePicker
        val initialShowShiftPeriods = calTab.initialShowShiftPeriods
        val switchShowShiftPeriods = calTab.switchShowShiftPeriods
        val initialPeriodBalance = calTab.initialPeriodBalance
        val switchPeriodBalance = calTab.switchPeriodBalance
        val initialShowHolidays = calTab.initialShowHolidays
        val switchShowHolidays = calTab.switchShowHolidays
        val initialShortRest = calTab.initialShortRest
        val switchShortRest = calTab.switchShortRest
        val initialHighlightOther = calTab.initialHighlightOther
        val switchHighlightOther = calTab.switchHighlightOther
        val editHomeUnit = calTab.editHomeUnit
        val populateHomeUnitChips = calTab.populateHomeUnitChips

        // =====================================================================
        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif) -> SettingsNotifTabBuilder.kt
        // =====================================================================
        val notifTab = SettingsNotifTabBuilder.build(
            context = context,
            secNotif = secNotif,
            ui = ui,
            prefs = prefs,
            en = en,
            initialShiftReminders = initialShiftReminders,
            initialGuardEnabled = initialGuardEnabled,
            initialTrackRequests = initialTrackRequests,
            initialNotifyShiftChanges = initialNotifyShiftChanges
        )
        val switchShiftReminders = notifTab.switchShiftReminders
        val reminderPicker = notifTab.reminderPicker
        val switchForgottenGuard = notifTab.switchForgottenGuard
        val guardPicker = notifTab.guardPicker
        val switchLivePill = notifTab.switchLivePill
        val updateLivePillPermCtaVisibility = notifTab.updateLivePillPermCtaVisibility
        val switchTrackRequests = notifTab.switchTrackRequests
        val switchNotifyShiftChanges = notifTab.switchNotifyShiftChanges
        val btnTestNotif = notifTab.btnTestNotif
        val btnTestQuickStamp = notifTab.btnTestQuickStamp
        val exactAlarmValueTv = notifTab.exactAlarmValueTv
        val exactAlarmSubTv = notifTab.exactAlarmSubTv
        val notifPermValueTv = notifTab.notifPermValueTv
        val notifPermSubTv = notifTab.notifPermSubTv
        val livePillStatusPair = notifTab.livePillStatusPair
        val updateNotifHealthBanner = notifTab.updateHealthBanner

        // =====================================================================
        // OSIO 4: TIETOJA & TUKI (secAbout) -> SettingsAboutTabBuilder.kt
        // =====================================================================
        val aboutTab = SettingsAboutTabBuilder.build(
            context = context,
            secAbout = secAbout,
            ui = ui,
            onOpenOnboarding = onOpenOnboarding?.let { cb ->
                {
                    isDialogDismissed = true
                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                    cb.invoke()
                }
            }
        )
        val billingHelper = aboutTab.billingHelper
        val versionSubTv = aboutTab.versionSubTv

        if (isWideLandscape) {
            fun arrangeSectionInTwoColumns(sec: LinearLayout) {
                val count = sec.childCount
                if (count < 2) return
                val children = ArrayList<View>(count)
                for (i in 0 until count) {
                    children.add(sec.getChildAt(i))
                }
                sec.removeAllViews()
                val columnsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isBaselineAligned = false
                }
                val leftCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val halfGap = context.dp(6)
                columnsRow.addView(
                    leftCol,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = halfGap
                    }
                )
                columnsRow.addView(
                    rightCol,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = halfGap
                    }
                )
                children.forEachIndexed { idx, child ->
                    if (idx % 2 == 0) leftCol.addView(child) else rightCol.addView(child)
                }
                sec.addView(
                    columnsRow,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                )
            }
            arrangeSectionInTwoColumns(secConn)
            arrangeSectionInTwoColumns(secCal)
            arrangeSectionInTwoColumns(secNotif)
            arrangeSectionInTwoColumns(secAbout)
        }

        // === ALAPALKKI ===
        val bottomDivider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(bottomDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setBackgroundColor(cardColor)
            setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(12))
        }

        val btnCancel = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_10cb154e)
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setTextColor(secondaryTextColor)
            isAllCaps = false
            textSize = 14f
            setPadding(context.dp(18), context.dp(10), context.dp(18), context.dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = context.dp(10)
            }
        }

        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setTextColor(UiStyleHelper.onAccentColor())
            isAllCaps = false
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(context.dp(26), context.dp(10), context.dp(26), context.dp(10))
            UiStyleHelper.attachPressScale(this)
        }

        footerBar.addView(btnCancel)
        footerBar.addView(btnSave)
        rootContainer.addView(footerBar)

        // Kokoruudun dialogi
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val headerBaseTop = context.dp(if (isWideLandscape) 8 else 16)
        val headerBaseStart = context.dp(18)
        val headerBaseEnd = context.dp(16)
        val headerBaseBottom = context.dp(if (isWideLandscape) 8 else 12)
        val contentBaseStart = context.dp(14)
        val contentBaseTop = context.dp(12)
        val contentBaseEnd = context.dp(14)
        val contentBaseBottom = context.dp(16)
        val footerBaseStart = context.dp(16)
        val footerBaseTop = context.dp(if (isWideLandscape) 6 else 10)
        val footerBaseEnd = context.dp(16)
        val footerBaseBottom = context.dp(if (isWideLandscape) 8 else 12)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val sysInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysInsets.bottom, imeInsets.bottom)
            headerBar.setPadding(
                headerBaseStart + sysInsets.left,
                headerBaseTop + sysInsets.top,
                headerBaseEnd + sysInsets.right,
                headerBaseBottom
            )
            contentRoot.setPadding(
                contentBaseStart + sysInsets.left,
                contentBaseTop,
                contentBaseEnd + sysInsets.right,
                contentBaseBottom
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
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = isLight
                isAppearanceLightNavigationBars = isLight
            }
            if (UiStyleHelper.areAnimationsEnabled(context)) {
                setWindowAnimations(R.style.Animation_Vuorovahti_SettingsDialog)
            }
        }
        dialogRef = dialog

        val initialUserTag = prefs.getString(PrefKeys.CALENDAR_USER_TAG, "").orEmpty().trim()
        val initialHomeUnit = DemoModeHelper.resolveHomeUnitName(context).trim()
        val initialReminderMins = prefs.getInt(PrefKeys.REMINDER_MINUTES, 15)
        val initialGuardMinutes = prefs.getInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, 15)
        val initialLivePill = ShiftReminderReceiver.isLivePillEnabled(context)

        fun hasUnsavedChanges(): Boolean {
            val rawOrg = editOrg.text.toString().trim()
            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val userChanged = if (asyncInitCompleted) typedUser != initialUser else typedUser.isNotEmpty()
            val passChanged = typedPass.isNotEmpty()
            val selCal = if (asyncInitCompleted) calTab.getSelectedCalendarOption() else null
            val initCalId = calTab.getInitialSelectedCalId()
            val calChanged = initCalId != null && selCal != null && selCal.id != initCalId
            val conflictCalsChanged = asyncInitCompleted &&
                calTab.getSelectedConflictCalendarIds() != calTab.getInitialConflictCalendarIds()
            val remMins = reminderPicker.getValue()
            val grdMins = guardPicker.getValue()

            return rawOrg != savedOrgPref ||
                userChanged ||
                passChanged ||
                connTab.getSelectedThemeMode() != initialThemeMode ||
                connTab.getSelectedAppLanguage() != initialAppLanguage ||
                switchSyncCalendar.isChecked != initialSyncCalendar ||
                calChanged ||
                switchConflictCheck.isChecked != initialConflictCheckEnabled ||
                conflictCalsChanged ||
                editUserTag.text.toString().trim() != initialUserTag ||
                calTab.getSelectedMorningRgb() != initialMorningRgb ||
                calTab.getSelectedEveningRgb() != initialEveningRgb ||
                calTab.getSelectedNightRgb() != initialNightRgb ||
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
                switchNotifyShiftChanges.isChecked != initialNotifyShiftChanges ||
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

        selectSettingsTab(initialTabIndex.coerceIn(0, tabSections.lastIndex), slideDirection = 0, animatePill = false)

        // Ladataan raskas I/O taustasäikeessä (kalenterit, salatut tunnukset, estotila, muutosten määrä)
        val dialogScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        dialogScope.launch {
            val loadedData = withContext(Dispatchers.IO) {
                val cals = getAvailableCalendars(context)
                val readableCals = getReadableCalendars(context)
                val u = SecureCredentialManager.getUsername(context) ?: ""
                val p = SecureCredentialManager.getPassword(context) ?: ""
                val blocked = !isDemoActive && BackgroundAuthHelper.isCredentialBlocked(context)
                val changesCount = CalendarChangeTracker.getLastChanges(context).size
                val cachedBulletins = if (isDemoActive) {
                    DemoModeHelper.generateDemoBulletins(context)
                } else {
                    NumeronCacheStore.loadCachedBulletins(context).orEmpty()
                }
                arrayOf<Any>(cals, u, p, blocked, changesCount, cachedBulletins, readableCals)
            }
            if (isDialogDismissed) return@launch

            @Suppress("UNCHECKED_CAST")
            val cals = loadedData[0] as List<CalendarOption>
            @Suppress("UNCHECKED_CAST")
            val readableCals = loadedData[6] as List<CalendarOption>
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
            connTab.syncAuthAccountState(u, existingPassword.isNotEmpty(), wasBlockedOnOpen)
            applyCalendarOptions(cals)
            applyReadableCalendarOptions(readableCals)
            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
            val suggestedUnits = withContext(Dispatchers.IO) {
                val locations = ArrayList<String>()
                val srcShifts = ShiftDomainUtils.loadCachedOrDemoWorkShifts(context)
                for (sh in srcShifts) {
                    if (!sh.isAllDayLeave && sh.location.isNotBlank()) {
                        locations.add(sh.location)
                    }
                }
                if (!isDemoActive && locations.isEmpty()) {
                    val curYm = YearMonth.now()
                    for (ym in listOf(curYm.minusMonths(1), curYm, curYm.plusMonths(1))) {
                        val mc = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
                        for (day in mc.days.values) {
                            for (sh in day.shifts) {
                                if (sh.location.isNotBlank()) {
                                    locations.add(sh.location)
                                }
                            }
                        }
                    }
                }
                ShiftDomainUtils.extractSuggestedUnitTokens(locations, maxCount = 14)
            }
            if (!isDialogDismissed) {
                populateHomeUnitChips(suggestedUnits)
            }
            @Suppress("UNCHECKED_CAST")
            val loadedBulletins = loadedData[5] as? List<BulletinItem>
            updateBulletinsButtonLabel(loadedBulletins)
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
                        dialogScope.launch {
                            val freshCached = withContext(Dispatchers.IO) {
                                if (DemoModeHelper.isDemoEnabled(context)) {
                                    DemoModeHelper.generateDemoBulletins(context)
                                } else {
                                    NumeronCacheStore.loadCachedBulletins(context)
                                }
                            }
                            if (!isDialogDismissed) {
                                updateBulletinsButtonLabel(freshCached)
                            }
                        }
                    }
                }
            )
        }
        btnChanges.setOnClickListener {
            handleRequestClose { onManageChanges() }
        }
        btnTestNotif.setOnClickListener {
            val testMins = reminderPicker.getValue()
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
            val selectedCal = calTab.getSelectedCalendarOption()
            val initialSelectedCalId = calTab.getInitialSelectedCalId()
            val selectedThemeMode = connTab.getSelectedThemeMode()
            val selectedAppLanguage = connTab.getSelectedAppLanguage()
            val selectedMorningRgb = calTab.getSelectedMorningRgb()
            val selectedEveningRgb = calTab.getSelectedEveningRgb()
            val selectedNightRgb = calTab.getSelectedNightRgb()
            val userTag = editUserTag.text.toString().trim()
            val reminderMins = reminderPicker.getValue()

            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()

            val newSyncCalendar = switchSyncCalendar.isChecked
            val newConflictCheckEnabled = switchConflictCheck.isChecked
            val selectedConflictCalIds = calTab.getSelectedConflictCalendarIds()
            val newShiftReminders = switchShiftReminders.isChecked
            val newTrackRequests = switchTrackRequests.isChecked
            val newNotifyShiftChanges = switchNotifyShiftChanges.isChecked
            val newShowShiftPeriods = switchShowShiftPeriods.isChecked
            val newPeriodBalance = switchPeriodBalance.isChecked
            val newShowHolidays = switchShowHolidays.isChecked
            val newShortRest = switchShortRest.isChecked
            val newHighlightOther = switchHighlightOther.isChecked
            val newHomeUnit = editHomeUnit.text.toString().trim()
            val newTintedShifts = shiftStylePicker.isTinted()
            val newGuardEnabled = switchForgottenGuard.isChecked
            val guardMins = guardPicker.getValue()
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
                val hadRealAccount = !isDemoActive && savedServerUrlPref.isNotEmpty() && effectiveInitialUser.isNotEmpty()
                val accountSwitched = hadRealAccount && !isDemo && (
                    !normalizedUrl.equals(savedServerUrlPref, ignoreCase = true) ||
                        !savedUser.equals(effectiveInitialUser, ignoreCase = true)
                    )
                if (authChanged) {
                    SecureCredentialManager.saveCredentials(appCtxForSave, savedUser, savedPass)
                    BackgroundAuthHelper.clearSessionCache(appCtxForSave)
                }
                if (accountSwitched) {
                    try {
                        NumeronApiClient.clearStampPanelCaches(appCtxForSave)
                        NumeronRequestsApi.clearFormTemplateCache(appCtxForSave)
                        PeriodBalanceManager.clearAllBaselines(appCtxForSave)
                        YearlyArchiveStore.clearAll(appCtxForSave)
                        NumeronCacheStore.clearAccountDiskCaches(appCtxForSave)
                        CalendarSyncHelper.clearCachedShifts(appCtxForSave)
                        CalendarChangeTracker.clearChanges(appCtxForSave, clearYearlyLog = true)
                        HolidayMedalHelper.invalidateCache(clearFallback = true)
                        AppAnnouncementsHelper.invalidatePastMonthsCache()
                        ShiftSyncCoordinator.clearAttemptedUnitEnrichCache()
                    } catch (_: Exception) {
                    }
                }
                if (enteringDemo) {
                    try {
                        ShiftReminderScheduler.cancelAllShiftReminders(appCtxForSave)
                        ShiftReminderReceiver.cancelActiveStampNotifications(appCtxForSave)
                        CalendarSyncHelper.clearCachedShifts(appCtxForSave)
                        NumeronCacheStore.clearMemoryCaches()
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiSync")
                        WorkManager.getInstance(appCtxForSave).cancelUniqueWork("NumeronVuorovahtiImmediateSync")
                    } catch (_: Exception) {
                    }
                }

                prefs.edit()
                    .putString(PrefKeys.ORG_RAW_INPUT, rawOrg)
                    .putString(PrefKeys.SERVER_URL, normalizedUrl)
                    .putBoolean(PrefKeys.DEMO_MODE, isDemo)
                    .putBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, newSyncCalendar)
                    .putBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, newConflictCheckEnabled)
                    .putBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, newShiftReminders)
                    .putBoolean(PrefKeys.TRACK_REQUESTS, newTrackRequests)
                    .putBoolean(PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED, newNotifyShiftChanges)
                    .putBoolean(PrefKeys.SHOW_SHIFT_PERIODS, newShowShiftPeriods)
                    .putBoolean(PeriodBalanceManager.PREF_ENABLED, newPeriodBalance)
                    .putBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, newShowHolidays)
                    .putBoolean(PrefKeys.SHOW_SHORT_REST_WARNING, newShortRest)

                    .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)
                    .putBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, newGuardEnabled)
                    .putInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, guardMins)
                    .putString(PrefKeys.CALENDAR_USER_TAG, userTag)
                    .putInt(PrefKeys.REMINDER_MINUTES, reminderMins)
                    .putInt(PrefKeys.COLOR_MORNING_RGB, selectedMorningRgb)
                    .putInt(PrefKeys.COLOR_EVENING_RGB, selectedEveningRgb)
                    .putInt(PrefKeys.COLOR_NIGHT_RGB, selectedNightRgb)
                    .also { if (newLivePillChecked != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, newLivePillChecked) }
                    .also { if (selectedCal != null) it.putLong(PrefKeys.CALENDAR_ID, selectedCal.id) }
                    .apply()
                CalendarSyncHelper.saveConflictCalendarIds(appCtxForSave, selectedConflictCalIds)
                if (isDemo == isDemoActive) {
                    DemoModeHelper.saveHighlightOtherLocationSetting(context, newHighlightOther, newHomeUnit)
                }
                UiStyleHelper.setThemeMode(appCtxForSave, selectedThemeMode)
                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)
                val newLangEn = DemoModeHelper.isEnglish(appCtxForSave)
                if (!isDemo && !enteringDemo && !authChanged && newLangEn != en) {
                    withTimeoutOrNull(4_000L) {
                        BackgroundAuthHelper.syncServerLanguage(appCtxForSave)
                    }
                }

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
                settingsSavedTriggered = true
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
                        val exitAct = context as? Activity
                        val uiAlive = exitAct == null || (!exitAct.isFinishing && !exitAct.isDestroyed)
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
                        withContext(Dispatchers.Main) checkMain@{
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@checkMain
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

            val exactAllowed = ShiftReminderScheduler.canScheduleExactAlarms(context)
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
            updateNotifHealthBanner(notifsAllowed, exactAllowed, nowIgnoringBattery)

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

        var lastExactAllowed = ShiftReminderScheduler.canScheduleExactAlarms(context)
        var lastReadCalPermAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        var lastCalPermAllowed = lastReadCalPermAllowed &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = ShiftReminderScheduler.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    }
                }
                lastExactAllowed = nowExact
                val nowReadCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val nowCalPerm = nowReadCalPerm &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                if ((!lastCalPermAllowed && nowCalPerm) || (!lastReadCalPermAllowed && nowReadCalPerm)) {
                    dialogScope.launch {
                        val (reloadedWritable, reloadedReadable) = withContext(Dispatchers.IO) {
                            getAvailableCalendars(context) to getReadableCalendars(context)
                        }
                        if (!isDialogDismissed) {
                            applyCalendarOptions(reloadedWritable)
                            applyReadableCalendarOptions(reloadedReadable)
                        }
                    }
                }
                lastReadCalPermAllowed = nowReadCalPerm
                lastCalPermAllowed = nowCalPerm
            }
        }
        rootContainer.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        dialog.setOnDismissListener {
            isDialogDismissed = true
            pendingAfterSaveAction = null
            pendingAfterSaveIsManualSync = false
            ui.cancelAllAnimations()
            connTab.cancelTestCredentialsJob()
            connTab.cancelPastFetchJob()
            dialogScope.cancel()
            rootContainer.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            billingHelper.destroy()
            if (salaryModifiedInSettings && !settingsSavedTriggered) {
                onSaved()
            }
        }
        dialog.show()
        ViewCompat.requestApplyInsets(rootContainer)
        if (scrollToPastFetch && initialTabIndex == 0) {
            scrollView.post {
                if (!isDialogDismissed) {
                    val targetY = (connTab.pastFetchCard.top - context.dp(8)).coerceAtLeast(0)
                    scrollView.smoothScrollTo(0, targetY)
                }
            }
        }
        ui.checkForAppUpdate(
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv
        )
    }

}
