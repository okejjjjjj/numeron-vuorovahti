#!/usr/bin/env python3
# Numeron Vuorovahti - Aloitusvinkit, menneiden kuukausien hakuvinkki, 14 pv palaute-/tukivinkki
# sekä helposti poistettava piilotettu testivalikko asetuksiin (patch.py)
#
# Käyttö:
#   python3 patch.py                    -> asentaa/päivittää kaikki tiedotteet ja piilotetun testitoiminnon
#   python3 patch.py --remove-test-menu -> poistaa piilotetun testitoiminnon ja sen merkkijonot kokonaan
#
# Sisältö:
# 1. AppAnnouncementsHelper.kt:
#    - Aloitusvinkit ja ohjeet uutta käyttäjää varten (3 tiivistä, piilotettavaa vinkkiä:
#      perusasetukset, synkronointi & muistutukset, kalenterin työkalut & vuosikooste).
#    - Menneiden kuukausien hakuvinkki (`tip_past_fetch_v1`): näkyy oikealle käyttäjälle 3 päivän
#      käytön jälkeen, jos menneitä kuukausia on paikallisessa välimuistissa/arkistossa alle 4 kk.
#    - Vapaamuotoinen palaute- ja tukivinkki (`tip_feedback_support_v1`): näkyy oikealle käyttäjälle
#      14 päivän käytön jälkeen suorilla painikkeilla Play-kauppaan ja Tietoja & tuki -välilehdelle.
#    - Vuosikoostetiedote (`yearly_report_YYYY`, 15.12.–15.1.) säilyy ennallaan.
#    - Piilotettu testivalikko (`ENABLE_TEST_MENU = true`): pitkä painallus Asetukset -> Tietoja ->
#      Versio-riviltä avaa "Tiedotteiden testaus" -kortin, jolla kaikki tiedotteet saa aktivoitua
#      kerralla ja piilotukset nollattua. Helposti poistettavissa vaihtamalla `ENABLE_TEST_MENU = false`
#      tai ajamalla `python3 patch.py --remove-test-menu`.
# 2. MainActivity.kt & SettingsDialogHelper.kt:
#    - Lisää `openSettingsToTab(initialTabIndex)` ja `initialTabIndex: Int = 0`-parametrin, jotta
#      tiedotteiden napit avaavat asetukset suoraan oikealle välilehdelle (0=Yhteys, 1=Kalenteri,
#      2=Ilmoitukset, 3=Tietoja & tuki).
# 3. SettingsAboutTabBuilder.kt:
#    - Lisää piilotetun pitkän painalluksen versioriville (eristetty `[ANNOUNCEMENT_TEST_TRIGGER_START/END]`).
# 4. NativeStampView.kt, DemoModeHelper.kt, SettingsSystemHelper.kt:
#    - Varmistaa kortin 5 (`appBulletinsCard`) ja demotilan tyhjennyksen (idempotentti).
# 5. values/strings.xml & values-fi/strings.xml:
#    - Lisää kaikki uudet lokalisoidut tekstit (FI/EN).
# 6. YearlyReportHelper.kt (bugikorjaus edellisen patchin käännösvirheeseen):
#    - Siirtää virheellisesti `fun startNextPage()`-metodin sisään päätyneen PDF:n
#      `// 6. Vuoden lisät ja kertakorvaukset`-lohkon oikealle paikalleen ennen lopullista
#      `drawFooter(canvas, pageNum)` + `pdf.finishPage(page)` -kutsua (`Unresolved reference: ensureSpace`).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


APP_ANNOUNCEMENTS_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.content.ContextWrapper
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
    const val ENABLE_TEST_MENU = true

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

    private fun countPastCachedMonths(context: Context, today: LocalDate): Int {
        val appCtx = context.applicationContext
        // Jos pysyvässä vuosiarkistossa on jo merkittävästi dataa, vanhaa historiaa on jo tallessa
        try {
            val archiveFile = File(appCtx.filesDir, "vv_yearly_archive.json")
            if (archiveFile.exists() && archiveFile.length() > 1500L) {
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
        return count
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
'''

TEST_STRING_KEYS = [
    "app_ann_test_kicker",
    "app_ann_test_title",
    "app_ann_test_status",
    "app_ann_test_state_on",
    "app_ann_test_state_off",
    "app_ann_test_enable_btn",
    "app_ann_test_disable_btn",
    "app_ann_test_reset_btn",
    "app_ann_test_toast_on",
    "app_ann_test_toast_off",
    "app_ann_test_toast_reset",
]

EN_STRINGS = [
    ("app_ann_card_caption", "VUOROVAHTI NOTICE"),
    ("app_ann_sheet_kicker", "VUOROVAHTI NOTICE"),
    ("app_ann_all_kicker", "VUOROVAHTI NOTICES (%1$d)"),
    ("app_ann_yearly_badge", "Vuorovahti"),
    ("app_ann_tip_badge", "Tip"),
    ("app_ann_yearly_title", "Your %1$d Yearly Report is ready"),
    (
        "app_ann_yearly_body",
        "Your %1$d work hours, shift split, traveled commutes, and year fun facts are ready to review.\\n\\n"
        "You can find the report anytime via:\\n"
        "Shifts tab → top-right menu (⋯) → Yearly &amp; commute report.\\n\\n"
        "You can also open it directly using the button below, or hide this notice.",
    ),
    ("app_ann_yearly_open_btn", "Open %1$d Yearly Report"),
    ("app_ann_onb_basics_title", "Tip: Make Vuorovahti yours"),
    (
        "app_ann_onb_basics_body",
        "Take a quick look at Settings to tailor the app to your routine:\\n\\n"
        "• Set your home unit so shifts at other locations get highlighted (↗).\\n"
        "• Customize shift colors and choose Light, Dark, or AMOLED theme.\\n"
        "• Enter your monthly or hourly salary in period summaries to see euro estimates for shift allowances.",
    ),
    ("app_ann_onb_basics_btn", "Open Calendar &amp; Look settings"),
    ("app_ann_onb_sync_title", "Tip: Reminders, calendar sync &amp; quick stamp"),
    (
        "app_ann_onb_sync_body",
        "Get the most out of background features:\\n\\n"
        "• Enable Google Calendar sync to keep shifts automatically in your calendar.\\n"
        "• Turn on shift reminders and the Live stamp notification.\\n"
        "• Add the home-screen widget or Quick Settings tile for one-tap stamping.\\n"
        "• Disable battery optimization for Vuorovahti so reminders arrive on time.",
    ),
    ("app_ann_onb_sync_btn", "Open Notifications settings"),
    ("app_ann_onb_tools_title", "Tip: Calendar tools, notes &amp; yearly report"),
    (
        "app_ann_onb_tools_body",
        "Handy tools built into the Shifts tab:\\n\\n"
        "• Tap any day to view details, add personal notes, or log one-time compensations (e.g. call-out bonus).\\n"
        "• Use the top-bar search to find free weekends, nights, leaves, requests, or notes.\\n"
        "• Open top-right menu (⋯) → Yearly &amp; commute report to track annual hours, commutes, and fun stats.",
    ),
    ("app_ann_past_fetch_title", "Tip: Fetch past months for search &amp; yearly report"),
    (
        "app_ann_past_fetch_body",
        "Now that you've settled into Vuorovahti, you can pull your earlier shifts and Numeron comments into local cache with a single one-time fetch.\\n\\n"
        "This fills up your calendar search and Yearly Report right away — and it never modifies your Google Calendar.\\n\\n"
        "You'll find it in Settings → Connection → Fetch past entries.",
    ),
    ("app_ann_past_fetch_btn", "Open Fetch past entries"),
    ("app_ann_feedback_title", "How has Vuorovahti been working for you?"),
    (
        "app_ann_feedback_body",
        "You've been using Vuorovahti for a couple of weeks now — hopefully it has made daily shifts and clocking in a bit smoother!\\n\\n"
        "If the app has been helpful, a quick review on Google Play helps other shift workers discover it. You can also optionally support development with a small coffee tip on the About &amp; support tab.\\n\\n"
        "Feel free to hide this notice anytime — thanks for using the app!",
    ),
    ("app_ann_feedback_rate_btn", "Leave feedback on Google Play"),
    ("app_ann_feedback_support_btn", "Open About &amp; support"),
    ("app_ann_test_kicker", "HIDDEN TEST TOOL"),
    ("app_ann_test_title", "Vuorovahti notices testing"),
    ("app_ann_test_status", "Force all active: %1$s\\nVisible now: %2$d / %3$d\\nReal usage counter: %4$s"),
    ("app_ann_test_state_on", "ON"),
    ("app_ann_test_state_off", "OFF"),
    ("app_ann_test_enable_btn", "Activate all notices for testing"),
    ("app_ann_test_disable_btn", "Turn off notice test mode"),
    ("app_ann_test_reset_btn", "Reset hidden &amp; read notices"),
    ("app_ann_test_toast_on", "All notices activated for testing"),
    ("app_ann_test_toast_off", "Notice test mode disabled"),
    ("app_ann_test_toast_reset", "Hidden and read notices reset"),
]

FI_STRINGS = [
    ("app_ann_card_caption", "VUOROVAHDIN TIEDOTE"),
    ("app_ann_sheet_kicker", "VUOROVAHDIN TIEDOTE"),
    ("app_ann_all_kicker", "VUOROVAHDIN TIEDOTTEET (%1$d)"),
    ("app_ann_yearly_badge", "Vuorovahti"),
    ("app_ann_tip_badge", "Vinkki"),
    ("app_ann_yearly_title", "Vuoden %1$d vuosikooste on valmiina"),
    (
        "app_ann_yearly_body",
        "Vuoden %1$d työtunnit, vuorojakauma, kuljetut työmatkat ja vuoden nippelit ovat nyt tarkasteltavissa.\\n\\n"
        "Löydät vuosikoosteen milloin tahansa näin:\\n"
        "Vuorot-välilehti → oikean yläkulman valikko (⋯) → Vuosi- ja työmatkakooste.\\n\\n"
        "Voit myös avata koosteen suoraan alla olevasta painikkeesta tai piilottaa tämän tiedotteen.",
    ),
    ("app_ann_yearly_open_btn", "Avaa vuoden %1$d vuosikooste"),
    ("app_ann_onb_basics_title", "Vinkki: Säädä perusasetukset omiksi"),
    (
        "app_ann_onb_basics_body",
        "Asetuksista saat sovelluksen istumaan omaan arkeesi hetkessä:\\n\\n"
        "• Aseta kotiyksikkö, jotta vieraiden osastojen vuorot korostuvat (↗).\\n"
        "• Säädä vuorojen värit sekä vaalea, tumma tai AMOLED-teema.\\n"
        "• Syötä kuukausi- tai tuntipalkka jaksoyhteenvedossa, niin näet ilta-, yö-, la- ja su-lisät euroarvioina.",
    ),
    ("app_ann_onb_basics_btn", "Avaa kalenteriasetukset"),
    ("app_ann_onb_sync_title", "Vinkki: Muistutukset, kalenteri ja pikaleimaus"),
    (
        "app_ann_onb_sync_body",
        "Ota taustatoiminnot halutessasi käyttöön:\\n\\n"
        "• Aktivoi Google-kalenterisynkronointi, niin työvuorot päivittyvät kalenteriisi automaattisesti.\\n"
        "• Ota käyttöön leimausmuistutukset ja Live-leimausilmoitus.\\n"
        "• Lisää aloitusnäytön widget tai pika-asetusruutu nopeaa leimausta varten.\\n"
        "• Poista akun optimointi Vuorovahdilta, jotta muistutukset tulevat ajallaan.",
    ),
    ("app_ann_onb_sync_btn", "Avaa ilmoitusasetukset"),
    ("app_ann_onb_tools_title", "Vinkki: Kalenterin työkalut ja vuosikooste"),
    (
        "app_ann_onb_tools_body",
        "Vuorot-välilehdeltä löytyy arkea helpottavia työkaluja:\\n\\n"
        "• Napauta päivää nähdäksesi viikkonäkymän ja lisätäksesi muistiinpanoja tai kertakorvauksia (esim. hälytysraha).\\n"
        "• Yläpalkin haulla löydät vapaat viikonloput, yövuorot, lomat, toiveet ja muistiinpanot.\\n"
        "• Oikean yläkulman valikosta (⋯) → Vuosi- ja työmatkakooste näet koko vuoden tunnit, työmatkat ja nippelit.",
    ),
    ("app_ann_past_fetch_title", "Vinkki: Hae menneet kuukaudet talteen"),
    (
        "app_ann_past_fetch_body",
        "Kun sovellus alkaa olla tuttu, voit hakea yhdellä kertahaulla aiempien kuukausien työvuorot ja Numeronin kommentit paikalliseen välimuistiin.\\n\\n"
        "Näin saat heti kalenterihaun ja vuosikoosteen täyteen historiaa — haku ei koske Google-kalenteriin.\\n\\n"
        "Toiminto löytyy: Asetukset → Yhteys → Hae menneet merkinnät.",
    ),
    ("app_ann_past_fetch_btn", "Avaa menneiden haku"),
    ("app_ann_feedback_title", "Miten Vuorovahti on pelittänyt?"),
    (
        "app_ann_feedback_body",
        "Olet käyttänyt Vuorovahtia nyt pari viikkoa – toivottavasti arki vuorojen ja leimausten kanssa on sujunut sen ansiosta vähän vaivattomammin!\\n\\n"
        "Jos sovellus on ollut hyödyksi, lyhyt arvostelu Google Playssa auttaa muita vuorotyöläisiä löytämään sen. Kehitystä voi halutessaan tukea myös pienellä kahvirahalla Tietoja &amp; tuki -välilehdellä.\\n\\n"
        "Tämän viestin voi huoletta piilottaa – kiitos kun käytät sovellusta!",
    ),
    ("app_ann_feedback_rate_btn", "Anna palautetta Play-kaupassa"),
    ("app_ann_feedback_support_btn", "Avaa Tietoja &amp; tuki"),
    ("app_ann_test_kicker", "PIILOTETTU TESTITYÖKALU"),
    ("app_ann_test_title", "Vuorovahdin tiedotteiden testaus"),
    ("app_ann_test_status", "Kaikki pakotettu aktiiviseksi: %1$s\\nNäkyvissä nyt: %2$d / %3$d\\nTodellisen käytön laskuri: %4$s"),
    ("app_ann_test_state_on", "PÄÄLLÄ"),
    ("app_ann_test_state_off", "POIS"),
    ("app_ann_test_enable_btn", "Aktivoi kaikki tiedotteet testiin"),
    ("app_ann_test_disable_btn", "Poista testitila käytöstä"),
    ("app_ann_test_reset_btn", "Nollaa piilotetut ja luetut tiedotteet"),
    ("app_ann_test_toast_on", "Kaikki tiedotteet aktivoitu testiin"),
    ("app_ann_test_toast_off", "Tiedotteiden testitila pois päältä"),
    ("app_ann_test_toast_reset", "Piilotetut ja luetut tiedotteet nollattu"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def write_announcements_helper(path: Path) -> bool:
    norm_new = APP_ANNOUNCEMENTS_HELPER_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] AppAnnouncementsHelper.kt")
    return True


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal fun openSettingsToTab(" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    old_block = """        btnNavSettings.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            SettingsDialogHelper.showSettingsDialog(
                context = this,
                onManualSync = { startCalendarSync() },
                onManageChanges = { CalendarChangeTracker.showManageChangesDialog(this) },
                onTestNotification = { mins, livePill -> triggerTestReminderNotification(mins, livePill) },
                onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
                onImportBackup = {
                    backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onSaved = {
                    val appCtx = applicationContext
                    AppCoroutines.launchIo {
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
        }"""

    new_block = """        btnNavSettings.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            openSettingsToTab(0)
        }"""

    helper_method = """
    internal fun openSettingsToTab(initialTabIndex: Int = 0) {
        SettingsDialogHelper.showSettingsDialog(
            context = this,
            onManualSync = { startCalendarSync() },
            onManageChanges = { CalendarChangeTracker.showManageChangesDialog(this) },
            onTestNotification = { mins, livePill -> triggerTestReminderNotification(mins, livePill) },
            onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
            onImportBackup = {
                backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            initialTabIndex = initialTabIndex,
            onSaved = {
                val appCtx = applicationContext
                AppCoroutines.launchIo {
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
"""

    if old_block not in text:
        print("  [VIRHE] btnNavSettings.setOnClickListener-ankkuria ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(old_block, new_block, 1)

    anchor_back = "    private fun setupBackNavigation() {"
    if anchor_back not in text:
        print("  [VIRHE] setupBackNavigation-ankkuria ei löytynyt: MainActivity.kt")
        return False
    text = text.replace(anchor_back, helper_method + "\n" + anchor_back, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "initialTabIndex: Int = 0" in text and "onBulletinsChanged = onBulletinsChanged," in text:
        print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
        return False

    old_sig = """        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null
    ) {"""
    new_sig = """        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null,
        initialTabIndex: Int = 0
    ) {"""
    if "initialTabIndex: Int = 0" not in text:
        if old_sig not in text:
            print("  [VIRHE] showSettingsDialog-signatuuria ei löytynyt: SettingsDialogHelper.kt")
            return False
        text = text.replace(old_sig, new_sig, 1)

    old_about_call = """        val aboutTab = SettingsAboutTabBuilder.build(
            context = context,
            secAbout = secAbout,
            ui = ui,
            onImportBackup = onImportBackup?.let {"""
    new_about_call = """        val aboutTab = SettingsAboutTabBuilder.build(
            context = context,
            secAbout = secAbout,
            ui = ui,
            onBulletinsChanged = onBulletinsChanged,
            onImportBackup = onImportBackup?.let {"""
    if "onBulletinsChanged = onBulletinsChanged," not in text:
        if old_about_call not in text:
            print("  [VIRHE] SettingsAboutTabBuilder.build-kutsua ei löytynyt: SettingsDialogHelper.kt")
            return False
        text = text.replace(old_about_call, new_about_call, 1)

    old_init_tab = "        selectSettingsTab(0, slideDirection = 0, animatePill = false)"
    new_init_tab = "        selectSettingsTab(initialTabIndex.coerceIn(0, tabSections.lastIndex), slideDirection = 0, animatePill = false)"
    if old_init_tab in text:
        text = text.replace(old_init_tab, new_init_tab, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_settings_about_tab_builder(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "[ANNOUNCEMENT_TEST_TRIGGER_START]" in text and "onBulletinsChanged: () -> Unit = {}," in text:
        print("  [OK - jo sovellettu] SettingsAboutTabBuilder.kt")
        return False

    old_sig = """        ui: SettingsUiKit,
        onImportBackup: (() -> Unit)? = null
    ): SettingsAboutTabResult {"""
    new_sig = """        ui: SettingsUiKit,
        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null
    ): SettingsAboutTabResult {"""
    if "onBulletinsChanged: () -> Unit = {}," not in text:
        if old_sig not in text:
            print("  [VIRHE] SettingsAboutTabBuilder.build-signatuuria ei löytynyt: SettingsAboutTabBuilder.kt")
            return False
        text = text.replace(old_sig, new_sig, 1)

    old_ver_click = "        aboutCard.getChildAt(aboutCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }"
    new_ver_click = """        val versionRow = aboutCard.getChildAt(aboutCard.childCount - 1)
        versionRow.setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }
        // [ANNOUNCEMENT_TEST_TRIGGER_START]
        if (AppAnnouncementsHelper.ENABLE_TEST_MENU) {
            versionRow.setOnLongClickListener {
                UiStyleHelper.performTickHaptic(it, strong = true)
                AppAnnouncementsHelper.showDebugTestSheet(context, onBulletinsChanged)
                true
            }
        }
        // [ANNOUNCEMENT_TEST_TRIGGER_END]"""
    if "[ANNOUNCEMENT_TEST_TRIGGER_START]" not in text:
        if old_ver_click not in text:
            print("  [VIRHE] versionRow-klikkausankkuria ei löytynyt: SettingsAboutTabBuilder.kt")
            return False
        text = text.replace(old_ver_click, new_ver_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsAboutTabBuilder.kt")
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private val appBulletinsCard: LinearLayout" in text and "private fun renderAppBulletinsCard()" in text:
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    anchor_fields = "    private val btnDismissLatestBulletin: ImageButton\n"
    new_fields = anchor_fields + """    private val appBulletinsCard: LinearLayout
    private val txtAppBulletinsCaption: TextView
    private val appBulletinUnreadDot: View
    private val btnAllAppBulletins: Button
    private val appBulletinLatestRow: LinearLayout
    private val txtAppBulletinTitle: TextView
    private val txtAppBulletinMeta: TextView
    private val imgAppBulletinIcon: ImageView
    private val imgAppBulletinChevron: ImageView
    private val btnDismissAppBulletin: ImageButton
"""
    if anchor_fields not in text:
        print("  [VIRHE] btnDismissLatestBulletin-kenttäankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_fields, new_fields, 1)

    anchor_card = "        content.addView(bulletinsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))\n"
    new_card = """        content.addView(
            bulletinsCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 5: VUOROVAHDIN OMAT TIEDOTTEET ===
        appBulletinsCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            visibility = View.GONE
        }

        val appBulletinsHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtAppBulletinsCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        appBulletinsHeader.addView(txtAppBulletinsCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        appBulletinUnreadDot = View(context).apply {
            visibility = View.GONE
        }
        appBulletinsHeader.addView(
            appBulletinUnreadDot,
            LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(7)
            }
        )

        appBulletinsHeader.addView(View(context), LayoutParams(0, 1, 1f))

        btnAllAppBulletins = Button(context).apply {
            visibility = View.GONE
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(32)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener {
                if (AppAnnouncementsHelper.getVisibleAnnouncements(context).isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAllAnnouncementsSheet(
                    context = context,
                    onStateChanged = { renderAppBulletinsCard() }
                )
            }
        }
        appBulletinsHeader.addView(btnAllAppBulletins, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        appBulletinsCard.addView(appBulletinsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        appBulletinLatestRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(4), dp(8), dp(2), dp(6))
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAnnouncementDetailSheet(
                    context = context,
                    item = latest,
                    onStateChanged = { renderAppBulletinsCard() }
                )
            }
        }

        imgAppBulletinIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        appBulletinLatestRow.addView(
            imgAppBulletinIcon,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
        )

        val appBulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtAppBulletinTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        appBulletinTextCol.addView(txtAppBulletinTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtAppBulletinMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        appBulletinTextCol.addView(txtAppBulletinMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        appBulletinLatestRow.addView(appBulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismissAppBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.hideAnnouncement(context, latest)
                renderAppBulletinsCard()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        appBulletinLatestRow.addView(
            btnDismissAppBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(6)
            }
        )

        imgAppBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        appBulletinLatestRow.addView(
            imgAppBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(2)
            }
        )
        appBulletinsCard.addView(appBulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(appBulletinsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
"""
    if anchor_card not in text:
        print("  [VIRHE] bulletinsCard addView-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_card, new_card, 1)

    anchor_card_bg = """        bulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""
    new_card_bg = anchor_card_bg + """
        appBulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )"""
    if anchor_card_bg not in text:
        print("  [VIRHE] bulletinsCard.background-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_card_bg, new_card_bg, 1)

    anchor_theme_items = "        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)"
    new_theme_items = anchor_theme_items + """

        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
        txtAppBulletinsCaption.setTextColor(mutedColor)
        btnAllAppBulletins.setTextColor(accentColor)
        txtAppBulletinTitle.setTextColor(strongColor)
        txtAppBulletinMeta.setTextColor(mutedColor)
        appBulletinUnreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(UiStyleHelper.parseColorCached(posFgHex))
        }
        imgAppBulletinIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, posFgHex, 20)
        )
        imgAppBulletinIcon.background = UiStyleHelper.hairlineBg(context, posBgHex, 10f, posBdHex)
        imgAppBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismissAppBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismissAppBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)"""
    if anchor_theme_items not in text:
        print("  [VIRHE] btnDismissLatestBulletin.background-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_theme_items, new_theme_items, 1)

    anchor_loc = "        btnDismissLatestBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)\n"
    new_loc = (
        anchor_loc
        + "        txtAppBulletinsCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)\n"
        + "        btnDismissAppBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)\n"
    )
    if anchor_loc not in text:
        print("  [VIRHE] updateLocalizedLabels-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_loc, new_loc, 1)

    anchor_blank = "            bulletinsCard.visibility = View.GONE\n"
    new_blank = anchor_blank + "            appBulletinsCard.visibility = View.GONE\n"
    if anchor_blank not in text:
        print("  [VIRHE] bulletinsCard.visibility = View.GONE -ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_blank, new_blank, 1)

    anchor_render = """    private fun renderBulletinsCard() {
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)"""
    new_render = """    private fun renderAppBulletinsCard() {
        val items = AppAnnouncementsHelper.getVisibleAnnouncements(context)
        if (items.isEmpty()) {
            appBulletinsCard.visibility = View.GONE
            return
        }
        val latest = items.first()
        txtAppBulletinsCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        appBulletinUnreadDot.visibility = if (AppAnnouncementsHelper.isUnread(context, latest)) View.VISIBLE else View.GONE
        if (items.size > 1) {
            btnAllAppBulletins.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)
            btnAllAppBulletins.visibility = View.VISIBLE
        } else {
            btnAllAppBulletins.visibility = View.GONE
        }
        txtAppBulletinTitle.text = latest.title
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        txtAppBulletinMeta.text = if (latest.dateBadge.isNotBlank()) {
            "${latest.dateBadge}  •  $tapHint"
        } else {
            tapHint
        }
        appBulletinsCard.visibility = View.VISIBLE
    }

    private fun renderBulletinsCard() {
        renderAppBulletinsCard()
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)"""
    if anchor_render not in text:
        print("  [VIRHE] renderBulletinsCard-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_render, new_render, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def patch_clear_demo_state(path: Path, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "AppAnnouncementsHelper.clearDemoState()" in text:
        print(f"  [OK - jo sovellettu] {label}")
        return False
    anchor = "        NativeBulletinsSheet.clearDemoState()"
    if anchor not in text:
        print(f"  [VIRHE] NativeBulletinsSheet.clearDemoState()-ankkuria ei löytynyt: {label}")
        return False
    text = text.replace(anchor, anchor + "\n        AppAnnouncementsHelper.clearDemoState()", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    return False


def patch_yearly_pdf_allowances_fix(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    pat_misplaced = re.compile(
        r'(                    fun startNextPage\(\) \{\n)'
        r'([ \t]*// 6\. Vuoden lisät ja kertakorvaukset\n[\s\S]*?                    \}\n\n)'
        r'                    drawFooter\(canvas, pageNum\)\n'
        r'(                        pdf\.finishPage\(page\))'
    )
    m = pat_misplaced.search(text)
    if not m:
        print("  [OK - jo korjattu] YearlyReportHelper.kt")
        return False

    extracted_block = m.group(2)
    # Normalisoi ensimmäisen kommenttirivin sisennys 20 välilyöntiin (24 -> 20)
    extracted_block = re.sub(
        r'^[ \t]*(// 6\. Vuoden lisät ja kertakorvaukset\n)',
        r'                    \1',
        extracted_block,
        count=1,
    )

    # Palauta startNextPage() alkuperäiseen siistiin muotoon
    fixed_start = (
        m.group(1)
        + "                        drawFooter(canvas, pageNum)\n"
        + m.group(3)
    )
    text = text[:m.start()] + fixed_start + text[m.end():]

    # Sijoita lohko oikealle paikalleen exportPdf:n loppuun (20 välilyönnin sisennyksellä)
    end_anchor = "\n                    drawFooter(canvas, pageNum)\n                    pdf.finishPage(page)"
    if end_anchor not in text:
        print("  [VIRHE] exportPdf:n lopullista drawFooter-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(end_anchor, "\n" + extracted_block + end_anchor.lstrip("\n"), 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [KORJATTU] YearlyReportHelper.kt (PDF-lisälohko siirretty pois startNextPage-metodista)")
        return True
    print("  [OK - jo korjattu] YearlyReportHelper.kt")
    return False


def remove_test_menu(root: Path) -> int:
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    # 1. Poista piilotettu triggeri SettingsAboutTabBuilder.kt-tiedostosta
    about_p = pkg / "SettingsAboutTabBuilder.kt"
    if about_p.exists():
        text, nl = read_text_keep_nl(about_p)
        orig = text
        text = re.sub(
            r'\n[ \t]*// \[ANNOUNCEMENT_TEST_TRIGGER_START\][\s\S]*?// \[ANNOUNCEMENT_TEST_TRIGGER_END\]',
            "",
            text,
        )
        if text != orig:
            write_text_keep_nl(about_p, text, nl)
            print("  [POISTETTU TESTIVALIKKO] SettingsAboutTabBuilder.kt")
            changed += 1
        else:
            print("  [OK - jo poistettu] SettingsAboutTabBuilder.kt")

    # 2. Poista testivalikon metodit ja kytke ENABLE_TEST_MENU = false AppAnnouncementsHelper.kt:ssa
    ann_p = pkg / "AppAnnouncementsHelper.kt"
    if ann_p.exists():
        text, nl = read_text_keep_nl(ann_p)
        orig = text
        text = text.replace("const val ENABLE_TEST_MENU = true", "const val ENABLE_TEST_MENU = false")
        text = re.sub(
            r'\n[ \t]*// \[ANNOUNCEMENT_TEST_CODE_START\][\s\S]*?// \[ANNOUNCEMENT_TEST_CODE_END\]\n?',
            "\n",
            text,
        )
        text = text.replace(
            "        val forceAll = ENABLE_TEST_MENU && isDebugForceAllEnabled(context)",
            "        val forceAll = false",
        )
        text = re.sub(r'^[ \t]*private const val PREF_DEBUG_FORCE_ALL = [^\n]+\n', "", text, flags=re.MULTILINE)
        if text != orig:
            write_text_keep_nl(ann_p, text, nl)
            print("  [POISTETTU TESTIVALIKKO] AppAnnouncementsHelper.kt")
            changed += 1
        else:
            print("  [OK - jo poistettu] AppAnnouncementsHelper.kt")

    # 3. Poista testivalikon merkkijonot molemmista strings.xml-tiedostoista
    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        p = res / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for k in TEST_STRING_KEYS:
            pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
            text = pat.sub("", text)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [POISTETTU TESTITEKSTIT] {rel}")
            changed += 1
        else:
            print(f"  [OK - jo poistettu] {rel}")

    print(f"\nTestitoiminnon poisto valmis! Muokattuja tiedostoja: {changed}.")
    return 0


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    if "--remove-test-menu" in sys.argv[1:]:
        return remove_test_menu(root)

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    if write_announcements_helper(pkg / "AppAnnouncementsHelper.kt"):
        changed += 1

    for fname, fn in [
        ("MainActivity.kt", patch_main_activity),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("SettingsAboutTabBuilder.kt", patch_settings_about_tab_builder),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("DemoModeHelper.kt", lambda p: patch_clear_demo_state(p, "DemoModeHelper.kt")),
        ("SettingsSystemHelper.kt", lambda p: patch_clear_demo_state(p, "SettingsSystemHelper.kt")),
        ("YearlyReportHelper.kt", patch_yearly_pdf_allowances_fix),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
