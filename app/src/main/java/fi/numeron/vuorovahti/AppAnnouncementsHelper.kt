package fi.numeron.vuorovahti

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Looper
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
import java.time.LocalDate
import java.time.YearMonth

/**
 * Kevyt ja helposti laajennettava apuluokka Numeron Vuorovahdin omille tiedotteille leimaussivulla.
 * Ei tee verkkopyyntöjä; ajastetut ja tilannepohjaiset tiedotteet määritellään paikallisesti
 * `getActiveAnnouncements`-metodissa.
 */
internal object AppAnnouncementsHelper {

    private const val PREF_HIDDEN_IDS = "hidden_app_announcement_ids"
    private const val PREF_SEEN_IDS = "seen_app_announcement_ids"
    private const val PREF_FIRST_REAL_USE_EPOCH_DAY = "app_ann_first_real_use_epoch_day"

    private const val PAST_FETCH_TIP_MIN_DAYS = 3L
    private const val PAST_FETCH_TIP_MAX_EXISTING_MONTHS = 4
    private const val YEARLY_REPORT_MIN_MONTHS = 3
    private const val FEEDBACK_TIP_MIN_DAYS = 14L
    private const val SHARE_FRIEND_TIP_ID = "tip_share_friend_v1"
    private const val SHARE_FRIEND_TIP_MIN_DAYS = 21L
    private const val SHARE_FRIEND_TIP_MIN_ACTIVE_DAYS = 5
    private const val WIDGET_TIP_ID = "tip_widgets_quick_v1"
    private const val WIDGET_TIP_MIN_DAYS = 4L
    private const val BACKUP_TIP_ID = "tip_local_backup_v1"
    private const val BACKUP_TIP_MIN_DAYS = 30L
    private const val BACKUP_TIP_DATA_MIN_DAYS = 7L
    private const val BACKUP_TIP_MIN_PAST_MONTHS = 6
    private const val CAREER_SUMMARY_TIP_MIN_MONTHS = 12

    private val MONTH_CACHE_REGEX = ShiftDomainUtils.MONTH_CACHE_FILE_REGEX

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

    private fun resolveRealUsageStats(context: Context, today: LocalDate): Pair<Long, Int> {
        if (DemoModeHelper.isDemoEnabled(context)) return -1L to 0
        if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) return -1L to 0
        val prefs = context.applicationContext.numeronPrefs()
        val savedDay = prefs.getLong(PREF_FIRST_REAL_USE_EPOCH_DAY, 0L)
        val todayEpoch = today.toEpochDay()
        if (savedDay <= 0L) {
            prefs.edit()
                .putLong(PREF_FIRST_REAL_USE_EPOCH_DAY, todayEpoch)
                .putLong(PrefKeys.APP_LAST_ACTIVE_EPOCH_DAY, todayEpoch)
                .putInt(PrefKeys.APP_ACTIVE_USE_DAYS, 1)
                .apply()
            return 0L to 1
        }
        val realDays = (todayEpoch - savedDay).coerceAtLeast(0L)
        val lastActiveDay = prefs.getLong(PrefKeys.APP_LAST_ACTIVE_EPOCH_DAY, 0L)
        var activeDays = prefs.getInt(PrefKeys.APP_ACTIVE_USE_DAYS, 0).coerceAtLeast(0)
        if (lastActiveDay != todayEpoch) {
            activeDays += 1
            prefs.edit()
                .putLong(PrefKeys.APP_LAST_ACTIVE_EPOCH_DAY, todayEpoch)
                .putInt(PrefKeys.APP_ACTIVE_USE_DAYS, activeDays)
                .apply()
        }
        return realDays to activeDays
    }

    internal fun shouldShowShareFriendTip(
        isDemo: Boolean,
        realDays: Long,
        activeDays: Int,
        alreadyShared: Boolean
    ): Boolean {
        if (isDemo || alreadyShared) return false
        return realDays >= SHARE_FRIEND_TIP_MIN_DAYS && activeDays >= SHARE_FRIEND_TIP_MIN_ACTIVE_DAYS
    }

    internal fun shouldShowPastFetchTip(
        isDemo: Boolean,
        isPastFetchRunning: Boolean,
        realDays: Long,
        pastCachedMonths: Int,
        pastAlreadyFetched: Boolean,
        careerPromptDismissed: Boolean
    ): Boolean {
        if (isDemo || isPastFetchRunning || pastAlreadyFetched || careerPromptDismissed) return false
        return realDays >= PAST_FETCH_TIP_MIN_DAYS && pastCachedMonths < PAST_FETCH_TIP_MAX_EXISTING_MONTHS
    }

    internal fun shouldShowWidgetsTip(
        isDemo: Boolean,
        realDays: Long,
        hasAnyWidget: Boolean
    ): Boolean {
        if (isDemo || realDays < WIDGET_TIP_MIN_DAYS) return false
        return !hasAnyWidget
    }

    internal fun resolveTaxCardReminderTargetYearPure(
        today: LocalDate,
        isDemo: Boolean,
        salaryActive: Boolean,
        taxEntryYears: Set<Int>
    ): Int? {
        if (isDemo || !salaryActive) return null
        val (prevYear, targetYear) = when (today.monthValue) {
            12 -> today.year to (today.year + 1)
            1 -> (today.year - 1) to today.year
            else -> return null
        }
        return if (prevYear in taxEntryYears && targetYear !in taxEntryYears) targetYear else null
    }

    internal fun hasNonEmptyJsonContent(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        return trimmed.isNotEmpty() && trimmed != "{}" && trimmed != "[]"
    }

    internal fun shouldShowBackupTip(
        isDemo: Boolean,
        realDays: Long,
        alreadyExported: Boolean,
        pastCachedMonths: Int,
        hasCustomData: Boolean
    ): Boolean {
        if (isDemo || alreadyExported) return false
        return realDays >= BACKUP_TIP_MIN_DAYS ||
            (realDays >= BACKUP_TIP_DATA_MIN_DAYS && (pastCachedMonths >= BACKUP_TIP_MIN_PAST_MONTHS || hasCustomData))
    }

    internal fun shouldMentionCareerSummaryInToolsTip(
        isDemo: Boolean,
        totalCachedMonths: Int
    ): Boolean = isDemo || totalCachedMonths >= CAREER_SUMMARY_TIP_MIN_MONTHS

    fun markOnboardingTipsSeenAndHidden(context: Context) {
        val tipIds = listOf("onboarding_basics_v1", "onboarding_sync_notif_v1", "onboarding_tools_v1")
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val hidden = prefs.getStringSet(PREF_HIDDEN_IDS, null)?.toMutableSet() ?: LinkedHashSet()
            val seen = prefs.getStringSet(PREF_SEEN_IDS, null)?.toMutableSet() ?: LinkedHashSet()
            val changedHidden = hidden.addAll(tipIds)
            val changedSeen = seen.addAll(tipIds)
            if (changedHidden || changedSeen) {
                prefs.edit()
                    .putStringSet(PREF_HIDDEN_IDS, hidden)
                    .putStringSet(PREF_SEEN_IDS, seen)
                    .apply()
            }
        }
    }

    fun markBackupExported(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) {
                demoHiddenIds.add(BACKUP_TIP_ID)
                demoSeenIds.add(BACKUP_TIP_ID)
            }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updatedHidden = HashSet(prefs.getStringSet(PREF_HIDDEN_IDS, null).orEmpty())
            val updatedSeen = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            updatedHidden.add(BACKUP_TIP_ID)
            updatedSeen.add(BACKUP_TIP_ID)
            prefs.edit()
                .putBoolean(PrefKeys.APP_BACKUP_EXPORTED, true)
                .putStringSet(PREF_HIDDEN_IDS, updatedHidden)
                .putStringSet(PREF_SEEN_IDS, updatedSeen)
                .apply()
        }
    }

    private fun hasAnyHomeScreenWidget(context: Context): Boolean {
        return try {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx) ?: return false
            val shiftIds = mgr.getAppWidgetIds(ComponentName(appCtx, ShiftWidgetProvider::class.java))
            if (shiftIds != null && shiftIds.isNotEmpty()) return true
            val stripIds = mgr.getAppWidgetIds(ComponentName(appCtx, ShiftWeekStripWidgetProvider::class.java))
            stripIds != null && stripIds.isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    fun markAppSharedWithFriend(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) {
                demoHiddenIds.add(SHARE_FRIEND_TIP_ID)
                demoSeenIds.add(SHARE_FRIEND_TIP_ID)
            }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updatedHidden = HashSet(prefs.getStringSet(PREF_HIDDEN_IDS, null).orEmpty())
            val updatedSeen = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            updatedHidden.add(SHARE_FRIEND_TIP_ID)
            updatedSeen.add(SHARE_FRIEND_TIP_ID)
            prefs.edit()
                .putBoolean(PrefKeys.APP_SHARED_WITH_FRIEND, true)
                .putStringSet(PREF_HIDDEN_IDS, updatedHidden)
                .putStringSet(PREF_SEEN_IDS, updatedSeen)
                .apply()
        }
    }

    @Volatile
    private var cachedPastMonthsCount: Int? = null
    @Volatile
    private var cachedMonthsByYear: Map<Int, Int>? = null
    @Volatile
    private var cachedHasLocalNotes: Boolean = false
    @Volatile
    private var cachedPastMonthsEpochDay: Long = Long.MIN_VALUE

    fun invalidatePastMonthsCache() {
        cachedPastMonthsCount = null
        cachedMonthsByYear = null
        cachedHasLocalNotes = false
        cachedPastMonthsEpochDay = Long.MIN_VALUE
    }

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        computePastCachedMonthsDisk(context.applicationContext, LocalDate.now())
    }

    private fun computePastCachedMonthsDisk(appCtx: Context, today: LocalDate): Int {
        val todayEpoch = today.toEpochDay()
        val nowYm = YearMonth.from(today)
        val uniqueMonths = HashSet<YearMonth>()
        try {
            YearlyArchiveStore.getArchivedYearMonths(appCtx).forEach { ym ->
                uniqueMonths.add(ym)
            }
        } catch (_: Exception) {
        }
        try {
            appCtx.cacheDir?.listFiles()?.forEach { f ->
                if (!f.isFile || f.length() <= 32L) return@forEach
                val m = MONTH_CACHE_REGEX.matchEntire(f.name) ?: return@forEach
                val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
                if (mo in 1..12) {
                    uniqueMonths.add(YearMonth.of(y, mo))
                }
            }
        } catch (_: Exception) {
        }
        val pastCount = uniqueMonths.count { it.isBefore(nowYm) }
        val byYear = HashMap<Int, Int>()
        for (ym in uniqueMonths) {
            byYear[ym.year] = (byYear[ym.year] ?: 0) + 1
        }
        val hasNotesOrComp = try {
            val filesDir = appCtx.filesDir
            val notesFile = java.io.File(filesDir, "vv_day_notes.json")
            val compFile = java.io.File(filesDir, "vv_day_compensations.json")
            (notesFile.isFile && notesFile.length() > 4L) || (compFile.isFile && compFile.length() > 4L)
        } catch (_: Exception) {
            false
        }
        cachedPastMonthsCount = pastCount
        cachedMonthsByYear = byYear
        cachedHasLocalNotes = hasNotesOrComp
        cachedPastMonthsEpochDay = todayEpoch
        return pastCount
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

    private fun countCoveredMonthsForYear(context: Context, year: Int, today: LocalDate): Int {
        val todayEpoch = today.toEpochDay()
        val cachedMap = cachedMonthsByYear
        if (cachedMap != null && cachedPastMonthsEpochDay == todayEpoch) {
            return cachedMap[year] ?: 0
        }
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                computePastCachedMonthsDisk(appCtx, today)
            }
            return cachedMap?.get(year) ?: 0
        }
        computePastCachedMonthsDisk(appCtx, today)
        return cachedMonthsByYear?.get(year) ?: 0
    }

    private fun countTotalCachedMonths(context: Context, today: LocalDate): Int {
        val todayEpoch = today.toEpochDay()
        val cachedMap = cachedMonthsByYear
        if (cachedMap != null && cachedPastMonthsEpochDay == todayEpoch) {
            return cachedMap.values.sum()
        }
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                computePastCachedMonthsDisk(appCtx, today)
            }
            return cachedMap?.values?.sum() ?: 0
        }
        computePastCachedMonthsDisk(appCtx, today)
        return cachedMonthsByYear?.values?.sum() ?: 0
    }

    /**
     * Palauttaa tällä hetkellä ajankohtaiset Vuorovahdin omat tiedotteet tärkeysjärjestyksessä.
     */
    fun getActiveAnnouncements(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): List<AppAnnouncement> {
        val list = ArrayList<AppAnnouncement>(6)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val (realDays, activeDays) = resolveRealUsageStats(context, today)
        val badgeApp = DemoModeHelper.str(context, R.string.app_ann_yearly_badge)
        val badgeTip = DemoModeHelper.str(context, R.string.app_ann_tip_badge)

        val isPastFetchRunning = ShiftSyncCoordinator.isPastHistoryFetchRunning()

        // 1. Vuosikoostetiedote: aktiivinen 15.12. – 15.1., kun vuodelta on oikeasti dataa
        //    (demotilassa heti; oikeassa käytössä vasta >= 2 pv käytön jälkeen eikä kesken taustahaun).
        val isYearlyWindow = (today.monthValue == 12 && today.dayOfMonth >= 15) ||
            (today.monthValue == 1 && today.dayOfMonth <= 15)
        if (isYearlyWindow && !isPastFetchRunning) {
            val reportYear = if (today.monthValue == 1) today.year - 1 else today.year
            val hasReportData = isDemo || (
                realDays >= 2L &&
                    countCoveredMonthsForYear(context, reportYear, today) >= YEARLY_REPORT_MIN_MONTHS
                )
            if (hasReportData) {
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
        }

        // 1b. Hienovarainen verokorttimuistutus vuodenvaihteessa (joulu–tammikuu),
        //     jos palkka-arvio on päällä, aiempi veroprosentti löytyy ja tulevan/alkaneen vuoden puuttuu.
        val salaryActive = !isDemo && ShiftAllowanceHelper.isSalaryEstimatesActive(context)
        val targetTaxYear = if (salaryActive && (today.monthValue == 12 || today.monthValue == 1)) {
            val taxYears = ShiftAllowanceHelper.getTaxHistory(context).mapTo(HashSet()) { it.effectiveFrom.year }
            resolveTaxCardReminderTargetYearPure(today, isDemo = false, salaryActive = true, taxEntryYears = taxYears)
        } else {
            null
        }
        if (targetTaxYear != null) {
            val taxBodyRes = if (today.monthValue == 1) {
                R.string.app_ann_tax_card_body_jan
            } else {
                R.string.app_ann_tax_card_body_dec
            }
            run {
                list.add(
                    AppAnnouncement(
                        id = "tax_card_reminder_$targetTaxYear",
                        title = DemoModeHelper.str(context, R.string.app_ann_tax_card_title, targetTaxYear),
                        dateBadge = badgeTip,
                        bodyText = DemoModeHelper.str(context, taxBodyRes, targetTaxYear),
                        actionLabel = DemoModeHelper.str(context, R.string.app_ann_tax_card_btn),
                        onAction = { ctx ->
                            SalarySettingsSheet.show(ctx, expandTaxCard = true) {
                                val appCtx = ctx.applicationContext
                                AppCoroutines.launchIo {
                                    ShiftWidgetProvider.updateAllWidgets(appCtx)
                                    QuickStampTileService.requestTileUpdate(appCtx)
                                }
                            }
                        }
                    )
                )
            }
        }

        // 2. Menneiden kuukausien hakuvinkki oikealle käyttäjälle (kun sovellus on tullut tutuksi >= 3 pv
        //    eikä vanhaa historiaa ole vielä haettu tai uuden työntekijän ohitusta kuitattu).
        val appPrefs = context.applicationContext.numeronPrefs()
        val pastAlreadyFetched = ShiftSyncCoordinator.hasSubstantialPastHistoryFetched(context, today)
        val careerPromptDismissed = appPrefs.getBoolean(PrefKeys.CAREER_HISTORY_PROMPT_DISMISSED, false)
        val pastCachedMonths = if (!isDemo) countPastCachedMonths(context, today) else 0
        val showPastFetchTip = shouldShowPastFetchTip(
            isDemo = isDemo,
            isPastFetchRunning = isPastFetchRunning,
            realDays = realDays,
            pastCachedMonths = pastCachedMonths,
            pastAlreadyFetched = pastAlreadyFetched,
            careerPromptDismissed = careerPromptDismissed
        )
        if (showPastFetchTip) {
            list.add(
                AppAnnouncement(
                    id = "tip_past_fetch_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_past_fetch_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_past_fetch_body),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_past_fetch_btn),
                    onAction = { ctx -> MainActivity.findIn(ctx)?.openSettingsToTab(0, scrollToPastFetch = true) }
                )
            )
        }

        // 2b. Widgetit, pika-asetusruutu ja Live-ilmoitus (päivä 4+, kun aloitusnäytön widgetiä ei vielä ole).
        val supportsLivePill = Build.VERSION.SDK_INT >= 36
        val livePillActive = supportsLivePill &&
            ShiftReminderReceiver.isLivePillEnabled(context) &&
            ShiftReminderReceiver.canPostPromotedNotifications(context)
        val showLiveTipDetails = supportsLivePill && !livePillActive
        if (shouldShowWidgetsTip(
                isDemo = isDemo,
                realDays = realDays,
                hasAnyWidget = !isDemo && hasAnyHomeScreenWidget(context)
            )
        ) {
            list.add(
                AppAnnouncement(
                    id = WIDGET_TIP_ID,
                    title = DemoModeHelper.str(context, R.string.app_ann_widgets_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(
                        context,
                        if (showLiveTipDetails) R.string.app_ann_widgets_body_live else R.string.app_ann_widgets_body
                    ),
                    actionLabel = if (showLiveTipDetails) DemoModeHelper.str(context, R.string.app_ann_widgets_btn_notif) else null,
                    onAction = if (showLiveTipDetails) {
                        { ctx -> MainActivity.findIn(ctx)?.openSettingsToTab(2) }
                    } else {
                        null
                    }
                )
            )
        }

        // 2c. Paikallisen JSON-varmuuskopion muistutus (päivä 30+ tai päivä 7+ kun >= 6 kk / omia tietoja).
        val alreadyExportedBackup = !isDemo && appPrefs.getBoolean(PrefKeys.APP_BACKUP_EXPORTED, false)
        val hasCustomLocalData = !isDemo && (
            cachedHasLocalNotes ||
                salaryActive ||
                hasNonEmptyJsonContent(appPrefs.getString(PrefKeys.REQUEST_TEMPLATES_JSON, "")) ||
                hasNonEmptyJsonContent(appPrefs.getString(PrefKeys.UNIT_COMMUTE_KM_JSON, "")) ||
                hasNonEmptyJsonContent(appPrefs.getString(PrefKeys.UNIT_MERGE_MAP_JSON, ""))
            )
        if (shouldShowBackupTip(
                isDemo = isDemo,
                realDays = realDays,
                alreadyExported = alreadyExportedBackup,
                pastCachedMonths = pastCachedMonths,
                hasCustomData = hasCustomLocalData
            )
        ) {
            list.add(
                AppAnnouncement(
                    id = BACKUP_TIP_ID,
                    title = DemoModeHelper.str(context, R.string.app_ann_backup_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_backup_body),
                    actionLabel = DemoModeHelper.str(context, R.string.backup_btn_export),
                    onAction = { ctx -> SettingsBackupManager.exportAndShareBackup(ctx) }
                )
            )
        }

        // 3. Vapaamuotoinen kevyt palaute- ja tukivinkki oikealle käyttäjälle 14 pv käytön jälkeen.
        val showFeedbackTip = !isDemo && realDays >= FEEDBACK_TIP_MIN_DAYS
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
                    onSecondaryAction = { ctx -> MainActivity.findIn(ctx)?.openSettingsToTab(3) }
                )
            )
        }

        // 4. Vinkkaa kaverille -kehote aktiiviselle käyttäjälle (>= 21 pv ja >= 5 aktiivista käyttöpäivää).
        val alreadyShared = !isDemo && context.applicationContext.numeronPrefs()
            .getBoolean(PrefKeys.APP_SHARED_WITH_FRIEND, false)
        if (shouldShowShareFriendTip(isDemo, realDays, activeDays, alreadyShared)) {
            list.add(
                AppAnnouncement(
                    id = SHARE_FRIEND_TIP_ID,
                    title = DemoModeHelper.str(context, R.string.app_ann_share_title),
                    dateBadge = badgeApp,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_share_body),
                    actionLabel = DemoModeHelper.str(context, R.string.share_app_btn),
                    onAction = { ctx -> SettingsSystemHelper.shareAppWithFriend(ctx) }
                )
            )
        }

        // 4–6. Aloitusvinkit ja ohjeet uutta käyttäjää varten (ohitetaan, jos käyttöönottoapuri on jo tehty).
        val onboardingDone = !isDemo && context.applicationContext.numeronPrefs()
            .getBoolean(PrefKeys.ONBOARDING_COMPLETED, false)
        if (!onboardingDone) {
            list.add(
                AppAnnouncement(
                    id = "onboarding_basics_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_onb_basics_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_onb_basics_body),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_onb_basics_btn),
                    onAction = { ctx -> MainActivity.findIn(ctx)?.openSettingsToTab(1) }
                )
            )
            list.add(
                AppAnnouncement(
                    id = "onboarding_sync_notif_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_onb_sync_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_onb_sync_body),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_onb_sync_btn),
                    onAction = { ctx -> MainActivity.findIn(ctx)?.openSettingsToTab(2) }
                )
            )
        }
        if (!onboardingDone || realDays >= 2L) {
            val totalCachedMonths = if (!isDemo) countTotalCachedMonths(context, today) else 0
            val mentionCareer = shouldMentionCareerSummaryInToolsTip(isDemo, totalCachedMonths)
            list.add(
                AppAnnouncement(
                    id = "onboarding_tools_v1",
                    title = DemoModeHelper.str(context, R.string.app_ann_onb_tools_title),
                    dateBadge = badgeTip,
                    bodyText = DemoModeHelper.str(
                        context,
                        if (mentionCareer) R.string.app_ann_onb_tools_body_with_career else R.string.app_ann_onb_tools_body
                    )
                )
            )
        }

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
            setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(8))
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
                setPadding(0, context.dp(6), 0, context.dp(14))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val bodyCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cardAltHex, 14f)
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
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
                bottomMargin = context.dp(14)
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
                setTextColor(UiStyleHelper.onAccentColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, accentHex, 12f, strokeHex = null)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingAway = true
                    dialog.dismiss()
                    onAction.invoke(context)
                    onStateChanged?.invoke()
                }
            }
            root.addView(
                btnAction,
                LayoutParams(LayoutParams.MATCH_PARENT, context.dp(44)).apply {
                    bottomMargin = context.dp(8)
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
                LayoutParams(LayoutParams.MATCH_PARENT, context.dp(42)).apply {
                    bottomMargin = context.dp(10)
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
        actionRow.addView(btnHide, LayoutParams(0, context.dp(44), 1f).apply { marginEnd = context.dp(8) })
        actionRow.addView(btnClose, LayoutParams(0, context.dp(44), 1.35f))
        root.addView(actionRow, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(44)))

        dialog.show()
    }

    fun showAllAnnouncementsSheet(
        context: Context,
        onStateChanged: (() -> Unit)? = null
    ) {
        val initialVisible = getVisibleAnnouncements(context)
        if (initialVisible.isEmpty()) return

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
            setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(8))
        }

        val headerTv = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, context.dp(10))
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
                    setPadding(context.dp(14), context.dp(12), context.dp(8), context.dp(12))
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
                            setPadding(0, context.dp(2), 0, 0)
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
                            setPadding(0, context.dp(4), 0, 0)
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
                    LayoutParams(context.dp(18), context.dp(18)).apply { marginStart = context.dp(6) }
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
                    LayoutParams(context.dp(34), context.dp(34)).apply { marginStart = context.dp(4) }
                )

                listHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = if (i < visible.lastIndex) context.dp(8) else context.dp(12)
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
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(44)))
        dialog.show()
    }
}
