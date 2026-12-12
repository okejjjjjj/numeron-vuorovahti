package fi.numeron.vuorovahti

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/**
 * Kevyt ja helposti laajennettava apuluokka Numeron Vuorovahdin omille tiedotteille leimaussivulla.
 * Ei tee verkkopyyntöjä; ajastetut ja tilannepohjaiset tiedotteet määritellään paikallisesti
 * `getActiveAnnouncements`-metodissa.
 */
internal object AppAnnouncementsHelper {

    // Vaihda falseksi (tai aja `python3 patch.py --remove-test-menu`) poistaaksesi piilotetun testitoiminnon.
    const val ENABLE_TEST_MENU = false

    private const val PREF_HIDDEN_IDS = "hidden_app_announcement_ids"
    private const val PREF_SEEN_IDS = "seen_app_announcement_ids"
    private const val PREF_FIRST_REAL_USE_EPOCH_DAY = "app_ann_first_real_use_epoch_day"
    private const val PREF_DEBUG_FORCE_ALL = "app_ann_debug_force_all"

    private const val PAST_FETCH_TIP_MIN_DAYS = 3L
    private const val PAST_FETCH_TIP_MAX_EXISTING_MONTHS = 4
    private const val FEEDBACK_TIP_MIN_DAYS = 14L

    private val MONTH_CACHE_REGEX = Regex("^vv_month_(\\d{4})_(\\d{1,2})\\.json$")

    private val stateLock = Any()
    private val demoHiddenIds = HashSet<String>()
    private val demoSeenIds = HashSet<String>()

    data class AppAnnouncement(
        val id: String,
        val title: String,
        val dateBadge: String,
        val bodyText: String,
        val actionLabel: String? = null,
        val onAction: ((Context) -> Unit)? = null,
        val secondaryActionLabel: String? = null,
        val onSecondaryAction: ((Context) -> Unit)? = null
    )

    private fun findMainActivity(context: Context): MainActivity? {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is MainActivity) return cur
            cur = cur.baseContext
        }
        return cur as? MainActivity
    }

    private fun resolveRealUsageDays(context: Context, today: LocalDate): Long {
        if (DemoModeHelper.isDemoEnabled(context)) return -1L
        if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) return -1L
        val prefs = context.applicationContext.numeronPrefs()
        val savedDay = prefs.getLong(PREF_FIRST_REAL_USE_EPOCH_DAY, 0L)
        val todayEpoch = today.toEpochDay()
        if (savedDay <= 0L) {
            prefs.edit().putLong(PREF_FIRST_REAL_USE_EPOCH_DAY, todayEpoch).apply()
            return 0L
        }
        return (todayEpoch - savedDay).coerceAtLeast(0L)
    }

    @Volatile
    private var cachedPastMonthsCount: Int? = null
    @Volatile
    private var cachedPastMonthsEpochDay: Long = Long.MIN_VALUE

    fun invalidatePastMonthsCache() {
        cachedPastMonthsCount = null
        cachedPastMonthsEpochDay = Long.MIN_VALUE
    }

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        computePastCachedMonthsDisk(context.applicationContext, LocalDate.now())
    }

    private fun computePastCachedMonthsDisk(appCtx: Context, today: LocalDate): Int {
        val todayEpoch = today.toEpochDay()
        try {
            val archiveFile = File(appCtx.filesDir, "vv_yearly_archive.json")
            if (archiveFile.exists() && archiveFile.length() > 1500L) {
                cachedPastMonthsCount = PAST_FETCH_TIP_MAX_EXISTING_MONTHS
                cachedPastMonthsEpochDay = todayEpoch
                return PAST_FETCH_TIP_MAX_EXISTING_MONTHS
            }
        } catch (_: Exception) {
        }
        val nowYm = YearMonth.from(today)
        var count = 0
        try {
            appCtx.cacheDir?.list()?.forEach { name ->
                val m = MONTH_CACHE_REGEX.matchEntire(name) ?: return@forEach
                val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
                if (mo in 1..12 && YearMonth.of(y, mo).isBefore(nowYm)) {
                    count++
                }
            }
        } catch (_: Exception) {
        }
        cachedPastMonthsCount = count
        cachedPastMonthsEpochDay = todayEpoch
        return count
    }

    private fun countPastCachedMonths(context: Context, today: LocalDate): Int {
        val todayEpoch = today.toEpochDay()
        val cached = cachedPastMonthsCount
        if (cached != null && cachedPastMonthsEpochDay == todayEpoch) {
            return cached
        }
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                computePastCachedMonthsDisk(appCtx, today)
            }
            return cached ?: PAST_FETCH_TIP_MAX_EXISTING_MONTHS
        }
        return computePastCachedMonthsDisk(appCtx, today)
    }

    // [ANNOUNCEMENT_TEST_CODE_START]
    fun isDebugForceAllEnabled(context: Context): Boolean {
        if (!ENABLE_TEST_MENU) return false
        return context.applicationContext
            .numeronPrefs()
            .getBoolean(PREF_DEBUG_FORCE_ALL, false)
    }

    fun setDebugForceAllEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .numeronPrefs()
            .edit()
            .putBoolean(PREF_DEBUG_FORCE_ALL, enabled)
            .apply()
    }

    fun resetAllAnnouncementStates(context: Context) {
        synchronized(stateLock) {
            demoHiddenIds.clear()
            demoSeenIds.clear()
            context.applicationContext
                .numeronPrefs()
                .edit()
                .remove(PREF_HIDDEN_IDS)
                .remove(PREF_SEEN_IDS)
                .apply()
        }
    }

    fun showDebugTestSheet(
        context: Context,
        onStateChanged: (() -> Unit)? = null
    ) {
        if (!ENABLE_TEST_MENU) return
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_ann_test_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_ann_test_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(6))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val statusTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = UiStyleHelper.hairlineBg(context, cardAltHex, 12f)
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(
            statusTv,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        val btnToggleAll = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnResetStates = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.app_ann_test_reset_btn)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
        }
        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
        }

        fun refreshSheetUi() {
            val forced = isDebugForceAllEnabled(context)
            val activeCount = getActiveAnnouncements(context).size
            val visibleCount = getVisibleAnnouncements(context).size
            val realDays = resolveRealUsageDays(context, LocalDate.now())
            statusTv.setTextColor(secondaryColor)
            statusTv.text = DemoModeHelper.str(
                context,
                R.string.app_ann_test_status,
                DemoModeHelper.str(context, if (forced) R.string.app_ann_test_state_on else R.string.app_ann_test_state_off),
                visibleCount,
                activeCount,
                if (realDays >= 0L) "$realDays d" else "Demo"
            )
            if (forced) {
                btnToggleAll.text = DemoModeHelper.str(context, R.string.app_ann_test_disable_btn)
                btnToggleAll.setTextColor(UiStyleHelper.parseColorCached(negFg))
                btnToggleAll.background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, strokeHex = negBd)
            } else {
                btnToggleAll.text = DemoModeHelper.str(context, R.string.app_ann_test_enable_btn)
                btnToggleAll.setTextColor(UiStyleHelper.parseColorCached(posFg))
                btnToggleAll.background = UiStyleHelper.rippleHairlineBg(context, posBg, 12f, strokeHex = posBd)
            }
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        btnToggleAll.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val next = !isDebugForceAllEnabled(context)
            setDebugForceAllEnabled(context, next)
            if (next) {
                resetAllAnnouncementStates(context)
            }
            onStateChanged?.invoke()
            refreshSheetUi()
            Toast.makeText(
                context,
                DemoModeHelper.str(
                    context,
                    if (next) R.string.app_ann_test_toast_on else R.string.app_ann_test_toast_off
                ),
                Toast.LENGTH_SHORT
            ).show()
        }

        btnResetStates.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            resetAllAnnouncementStates(context)
            onStateChanged?.invoke()
            refreshSheetUi()
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.app_ann_test_toast_reset),
                Toast.LENGTH_SHORT
            ).show()
        }

        btnClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            dialog.dismiss()
        }

        root.addView(
            btnToggleAll,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
        )
        root.addView(
            btnResetStates,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(6) }
        )
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))

        refreshSheetUi()
        dialog.show()
    }
    // [ANNOUNCEMENT_TEST_CODE_END]

    /**
     * Palauttaa tällä hetkellä ajankohtaiset Vuorovahdin omat tiedotteet tärkeysjärjestyksessä.
     */
    fun getActiveAnnouncements(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): List<AppAnnouncement> {
        val list = ArrayList<AppAnnouncement>(6)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val realDays = resolveRealUsageDays(context, today)
        val forceAll = ENABLE_TEST_MENU && isDebugForceAllEnabled(context)
        val badgeApp = DemoModeHelper.str(context, R.string.app_ann_yearly_badge)
        val badgeTip = DemoModeHelper.str(context, R.string.app_ann_tip_badge)

        // 1. Vuosikoostetiedote: aktiivinen 15.12. – 15.1.
        val isYearlyWindow = (today.monthValue == 12 && today.dayOfMonth >= 15) ||
            (today.monthValue == 1 && today.dayOfMonth <= 15)
        if (forceAll || isYearlyWindow) {
            val reportYear = if (today.monthValue == 1) today.year - 1 else today.year
            list.add(
                AppAnnouncement(
                    id = "yearly_report_$reportYear",
                    title = DemoModeHelper.str(context, R.string.app_ann_yearly_title, reportYear),
                    dateBadge = badgeApp,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_yearly_body, reportYear),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_yearly_open_btn, reportYear),
                    onAction = { ctx -> YearlyReportHelper.showDialog(ctx, reportYear) }
                )
            )
        }

        // 2. Menneiden kuukausien hakuvinkki oikealle käyttäjälle (kun sovellus on tullut tutuksi >= 3 pv
        //    eikä vanhaa historiaa ole vielä haettu).
        val showPastFetchTip = forceAll || (
            !isDemo &&
                realDays >= PAST_FETCH_TIP_MIN_DAYS &&
                countPastCachedMonths(context, today) < PAST_FETCH_TIP_MAX_EXISTING_MONTHS
            )
        if (showPastFetchTip) {
            list.add(
                AppAnnouncement(
                    id = "tip_past_fetch_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_past_fetch_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_past_fetch_body),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_past_fetch_btn),
                    onAction = { ctx -> findMainActivity(ctx)?.openSettingsToTab(0) }
                )
            )
        }

        // 3. Vapaamuotoinen kevyt palaute- ja tukivinkki oikealle käyttäjälle 14 pv käytön jälkeen.
        val showFeedbackTip = forceAll || (!isDemo && realDays >= FEEDBACK_TIP_MIN_DAYS)
        if (showFeedbackTip) {
            list.add(
                AppAnnouncement(
                    id = "tip_feedback_support_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_feedback_title),
                    dateBadge = badgeApp,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_feedback_body),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_feedback_rate_btn),
                    onAction = { ctx -> SettingsSystemHelper.openPlayStorePage(ctx) },
                    secondaryActionLabel = DemoModeHelper.str(context, R.string.app_ann_feedback_support_btn),
                    onSecondaryAction = { ctx -> findMainActivity(ctx)?.openSettingsToTab(3) }
                )
            )
        }

        // 4–6. Aloitusvinkit ja ohjeet uutta käyttäjää varten (käyttäjä voi piilottaa kunkin kerralla pois).
        list.add(
            AppAnnouncement(
                id = "onboarding_basics_v1",
                title = DemoModeHelper.str(context, R.string.app_ann_onb_basics_title),
                dateBadge = badgeTip,
                bodyText = DemoModeHelper.str(context, R.string.app_ann_onb_basics_body),
                actionLabel = DemoModeHelper.str(context, R.string.app_ann_onb_basics_btn),
                onAction = { ctx -> findMainActivity(ctx)?.openSettingsToTab(1) }
            )
        )
        list.add(
            AppAnnouncement(
                id = "onboarding_sync_notif_v1",
                title = DemoModeHelper.str(context, R.string.app_ann_onb_sync_title),
                dateBadge = badgeTip,
                bodyText = DemoModeHelper.str(context, R.string.app_ann_onb_sync_body),
                actionLabel = DemoModeHelper.str(context, R.string.app_ann_onb_sync_btn),
                onAction = { ctx -> findMainActivity(ctx)?.openSettingsToTab(2) }
            )
        )
        list.add(
            AppAnnouncement(
                id = "onboarding_tools_v1",
                title = DemoModeHelper.str(context, R.string.app_ann_onb_tools_title),
                dateBadge = badgeTip,
                bodyText = DemoModeHelper.str(context, R.string.app_ann_onb_tools_body)
            )
        )

        return list
    }

    private fun getHiddenIds(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(stateLock) { demoHiddenIds.toSet() }
        }
        return synchronized(stateLock) {
            context.applicationContext
                .numeronPrefs()
                .getStringSet(PREF_HIDDEN_IDS, null)
                ?.toSet()
                .orEmpty()
        }
    }

    private fun getSeenIds(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(stateLock) { demoSeenIds.toSet() }
        }
        return synchronized(stateLock) {
            context.applicationContext
                .numeronPrefs()
                .getStringSet(PREF_SEEN_IDS, null)
                ?.toSet()
                .orEmpty()
        }
    }

    fun getVisibleAnnouncements(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): List<AppAnnouncement> {
        val active = getActiveAnnouncements(context, today)
        if (active.isEmpty()) return emptyList()
        val hidden = getHiddenIds(context)
        if (hidden.isEmpty()) return active
        return active.filterNot { it.id in hidden }
    }

    fun isUnread(context: Context, item: AppAnnouncement): Boolean {
        return item.id !in getSeenIds(context)
    }

    fun markSeen(context: Context, item: AppAnnouncement) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) { demoSeenIds.add(item.id) }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updated = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            if (updated.add(item.id)) {
                prefs.edit().putStringSet(PREF_SEEN_IDS, updated).apply()
            }
        }
    }

    fun hideAnnouncement(context: Context, item: AppAnnouncement) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) {
                demoHiddenIds.add(item.id)
                demoSeenIds.add(item.id)
            }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updatedHidden = HashSet(prefs.getStringSet(PREF_HIDDEN_IDS, null).orEmpty())
            val updatedSeen = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            updatedHidden.add(item.id)
            updatedSeen.add(item.id)
            prefs.edit()
                .putStringSet(PREF_HIDDEN_IDS, updatedHidden)
                .putStringSet(PREF_SEEN_IDS, updatedSeen)
                .apply()
        }
    }

    fun clearDemoState() {
        synchronized(stateLock) {
            demoHiddenIds.clear()
            demoSeenIds.clear()
        }
        invalidatePastMonthsCache()
    }

    fun showAnnouncementDetailSheet(
        context: Context,
        item: AppAnnouncement,
        onDismissReturn: (() -> Unit)? = null,
        onStateChanged: (() -> Unit)? = null
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
        val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)

        markSeen(context, item)
        onStateChanged?.invoke()

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_ann_sheet_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        if (item.dateBadge.isNotBlank()) {
            topRow.addView(
                TextView(context).apply {
                    text = item.dateBadge
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        root.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        root.addView(
            TextView(context).apply {
                text = item.title
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(14))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val bodyCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cardAltHex, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        bodyCard.addView(
            TextView(context).apply {
                text = item.bodyText
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.3f)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            bodyCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
        var navigatingAway = false
        val returnOnDismiss = (onDismissReturn != null)
        dialog.setOnDismissListener {
            if (returnOnDismiss && !navigatingAway) {
                onDismissReturn?.invoke()
            }
        }

        val actionLabel = item.actionLabel
        val onAction = item.onAction
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            val btnAction = Button(context).apply {
                text = actionLabel
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, accentHex, 12f, strokeHex = null)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingAway = true
                    dialog.dismiss()
                    onAction.invoke(context)
                }
            }
            root.addView(
                btnAction,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        val secondaryLabel = item.secondaryActionLabel
        val onSecondary = item.onSecondaryAction
        if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
            val btnSecondary = Button(context).apply {
                text = secondaryLabel
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(infoFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingAway = true
                    dialog.dismiss()
                    onSecondary.invoke(context)
                }
            }
            root.addView(
                btnSecondary,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnHide = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, strokeHex = negBd)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                hideAnnouncement(context, item)
                onStateChanged?.invoke()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
                dialog.dismiss()
            }
        }
        val btnClose = Button(context).apply {
            text = if (onDismissReturn != null) {
                DemoModeHelper.str(context, R.string.ui_c4eb4e56)
            } else {
                DemoModeHelper.str(context, R.string.ui_a4b30410)
            }
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        actionRow.addView(btnHide, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        actionRow.addView(btnClose, LayoutParams(0, dp(44), 1.35f))
        root.addView(actionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }

    fun showAllAnnouncementsSheet(
        context: Context,
        onStateChanged: (() -> Unit)? = null
    ) {
        val initialVisible = getVisibleAnnouncements(context)
        if (initialVisible.isEmpty()) return

        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val headerTv = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(headerTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val listHost = LinearLayout(context).apply { orientation = VERTICAL }
        root.addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        fun renderList() {
            val visible = getVisibleAnnouncements(context)
            if (visible.isEmpty()) {
                dialog.dismiss()
                return
            }
            headerTv.text = DemoModeHelper.str(context, R.string.app_ann_all_kicker, visible.size)
            listHost.removeAllViews()

            for ((i, item) in visible.withIndex()) {
                val preview = item.bodyText.replace("\n", " ").trim()
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 14f)
                    setPadding(dp(14), dp(12), dp(8), dp(12))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        dialog.dismiss()
                        showAnnouncementDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = { showAllAnnouncementsSheet(context, onStateChanged) },
                            onStateChanged = onStateChanged
                        )
                    }
                }

                val textCol = LinearLayout(context).apply { orientation = VERTICAL }
                textCol.addView(
                    TextView(context).apply {
                        text = item.title
                        setTextColor(strongColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
                if (item.dateBadge.isNotBlank()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = item.dateBadge
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(2), 0, 0)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                if (preview.isNotEmpty()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = preview
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }

                row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(18), dp(18)).apply { marginStart = dp(6) }
                )
                row.addView(
                    ImageButton(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                        background = UiStyleHelper.rippleTransparentBg(context, 99f)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            hideAnnouncement(context, item)
                            onStateChanged?.invoke()
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_4ecdda68),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderList()
                        }
                    },
                    LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4) }
                )

                listHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = if (i < visible.lastIndex) dp(8) else dp(12)
                    }
                )
            }
        }

        renderList()

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
        dialog.show()
    }
}
