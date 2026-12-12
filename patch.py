#!/usr/bin/env python3
# Numeron Vuorovahti - Kattava auditointi- ja optimointipatchi (osiot 1–5 yhdessä patchissa)
#
# Osio 1 (Bugit & ajatusvirheet):
# - SettingsBackupManager.kt: korjaa 5 väärää avainnimeä (highlight_other_location_shifts,
#   reminder_minutes, live_stamp_pill_enabled, track_requests, sync_calendar_enabled),
#   poistaa 5 kuollutta avainta, tukee taaksepäin vanhoja varmuuskopioavaimia palautuksessa,
#   invalidoi HolidayMedalHelper- ja CalendarChangeTracker-välimuistit, käyttää AtomicBoolean-lukkoa.
# - CalendarChangeTracker.kt & SettingsSystemHelper.kt: tyhjentää muistivälimuistin ja vuosimuutoslokin
#   nollauksessa, invalidoi HolidayMedalHelper- ja AppAnnouncementsHelper-välimuistit.
# - YearlyReportExtrasHelper.kt: korjaa todellisen KTA:n jakajan vajaalta palkkavuodelta
#   (`weightedBaseMinutes / 60.0` koko vuoden `totalMinutes / 60.0` sijaan).
# - AppAnnouncementsHelper.kt & MainActivity.kt & NumeronCacheStore.kt & YearlyArchiveStore.kt:
#   poistaa pääsäikeen levyluvun (`countPastCachedMonths` muistivälimuistiin + IO-esilataus)
#   ja kytkee `ENABLE_TEST_MENU = false` julkaisuvalmiiksi (helppo vaihtaa takaisin yhdeltä riviltä).
# - HolidayMedalHelper.kt: korjaa 31.12. Grand Slam -erikoistapauksen.
# - ScheduleShareHelper.kt, YearlyShowcaseHelper.kt, YearlyReportExportHelper.kt: AtomicBoolean-lukot.
#
# Osio 2 & 3 (Duplikaattien poisto & suorituskyky):
# - UiStyleHelper.kt: keskitetty `areAnimationsEnabled(context)` (korvaa 6 kopiota).
# - ShiftDomainUtils.kt: keskitetyt `formatDecimal` ja `formatClockMinutes`.
# - YearlyFunStatsHelper.kt & YearlyShowcaseHelper.kt: jakaa Suomen karttadatan ja mitalinauhojen
#   tyylivalinnan (`HolidayMedalHelper.ribbonStyleKey`), kierrättää Paint-oliot PNG-kortissa ja
#   skannaa Hall of Famessa vain vuodet joilla on dataa (`YearDataLoader.resolveYearsWithData`).
# - HolidayMedalHelper.kt & YearlyReportExtrasHelper.kt: poistaa `onDraw()`-allokaatiot
#   (esivälimuistitettu metallikiekon ja kiillon `LinearGradient` + `Matrix`, esiladattu `boldTypeface`).
# - DemoModeHelper.kt: välimuistittaa `generateDemoWorkShifts(context)`-listan muistiin.
#
# Osio 4 (Kovakoodatut tekstit -> strings.xml):
# - ShiftSummaryCardsHelper.kt, YearlyReportExportHelper.kt, YearlyShowcaseHelper.kt,
#   SettingsDialogComponents.kt, NativeStampView.kt + values/strings.xml & values-fi/strings.xml.
#
# Osio 5 (Rakenne & pilkkominen):
# - JsonFileStore.kt (yhteinen JSON-tiedostovarasto DayNotesManagerille, PeriodBalanceManagerille
#   ja YearlyArchiveStorelle).
# - YearDataLoader.kt (yhteinen 3-portainen kuukausidatan lukukerros).
# - YearlyReportExportHelper.kt (CSV & PDF -vienti eriytetty pois YearlyReportHelper.kt:sta).
# - NativeStampAnnouncementsCard.kt (Kortti 5 eriytetty pois NativeStampView.kt:sta).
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


def write_new_kt(path: Path, content: str, label: str) -> bool:
    norm_new = content.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print(f"  [OK - jo sovellettu] {label}")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print(f"  [LUOTU] {label}")
    return True


JSON_FILE_STORE_KT = r'''package fi.numeron.vuorovahti

import android.os.Looper
import org.json.JSONObject
import java.io.File

/**
 * Yhteinen kevyt apuluokka paikallisten JSON-tiedostojen turvalliseen lukemiseen,
 * atomiseen tallentamiseen ja taustasäikeessä ajoitettuun kirjoitukseen.
 */
internal object JsonFileStore {

    fun readJsonObject(file: File): JSONObject? {
        return try {
            if (!file.exists()) return null
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) null else JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun writeAtomically(file: File, content: String): Boolean {
        return try {
            ShiftDomainUtils.writeFileAtomically(file, content)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun persistAsyncOrSync(lock: Any, block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    block()
                }
            }
        } else {
            block()
        }
    }
}
'''
YEAR_DATA_LOADER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import java.time.LocalDate

/**
 * Yhteinen kolmiportainen kuukausidatan lukukerros vuosikoosteille, pyhämitaleille
 * ja Hall of Fame -tilastoille:
 * 1) Demotila -> DemoModeHelper.generateDemoWorkShifts
 * 2) Kuukausivälimuisti -> NumeronCacheStore.loadMonthDisplayCache
 * 3) Pysyvä vuosiarkisto -> YearlyArchiveStore.loadArchivedMonth
 * 4) Varakopio -> CalendarSyncHelper.loadCachedShifts
 */
internal object YearDataLoader {

    private val MONTH_CACHE_YEAR_REGEX = Regex("^vv_month_(\\d{4})_")

    data class MonthLoadResult(
        val data: MonthDisplayData?,
        val hasPrimarySource: Boolean
    )

    fun loadMonthDetailed(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>
    ): MonthLoadResult {
        if (isDemo) {
            val md = NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts.value, year, month)
            return MonthLoadResult(data = md, hasPrimarySource = md != null)
        }
        val diskCache = NumeronCacheStore.loadMonthDisplayCache(context, year, month)
        if (diskCache != null) {
            return MonthLoadResult(data = diskCache, hasPrimarySource = true)
        }
        val archived = YearlyArchiveStore.loadArchivedMonth(context, year, month)
        if (archived != null) {
            return MonthLoadResult(data = archived, hasPrimarySource = true)
        }
        val fallback = fallbackShifts.value.takeIf { it.isNotEmpty() }?.let {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
        }
        return MonthLoadResult(data = fallback, hasPrimarySource = false)
    }

    fun loadMonth(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>,
        memo: MutableMap<Long, MonthDisplayData?>? = null
    ): MonthDisplayData? {
        val key = (year.toLong() shl 4) or month.toLong()
        if (memo != null && memo.containsKey(key)) {
            return memo[key]
        }
        val loaded = loadMonthDetailed(context, year, month, isDemo, demoShifts, fallbackShifts).data
        memo?.put(key, loaded)
        return loaded
    }

    /**
     * Palauttaa vain ne vuodet, joilta löytyy aidosti tallennettua dataa
     * (ei täytä tyhjiä menneitä vuosia turhaan).
     */
    fun resolveYearsWithData(context: Context, maxYear: Int = LocalDate.now().year): List<Int> {
        val years = HashSet<Int>()
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context).forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        } else {
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->
                    if (!f.isFile || f.length() <= 32L) return@forEach
                    val m = MONTH_CACHE_YEAR_REGEX.find(f.name) ?: return@forEach
                    val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                    if (y <= maxYear) years.add(y)
                }
            } catch (_: Exception) {
            }
            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
            YearlyArchiveStore.getArchivedYears(context).forEach { y ->
                if (y <= maxYear) years.add(y)
            }
        }
        return years.sorted()
    }
}
'''
NATIVE_STAMP_ANNOUNCEMENTS_CARD_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast

/**
 * Leimaussivun Kortti 5: Vuorovahdin omat tiedotteet ja aloitusvinkit.
 * Erotettu NativeStampView.kt-tiedostosta luettavuuden parantamiseksi.
 */
internal class NativeStampAnnouncementsCard(private val context: Context) {

    val rootView: LinearLayout
    private val txtCaption: TextView
    private val unreadDot: View
    private val btnShowAll: Button
    private val latestRow: LinearLayout
    private val txtTitle: TextView
    private val txtMeta: TextView
    private val imgIcon: ImageView
    private val imgChevron: ImageView
    private val btnDismiss: ImageButton

    private fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

    init {
        rootView = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            visibility = View.GONE
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        header.addView(txtCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        unreadDot = View(context).apply { visibility = View.GONE }
        header.addView(
            unreadDot,
            LayoutParams(dp(7), dp(7)).apply { marginStart = dp(7) }
        )

        header.addView(View(context), LayoutParams(0, 1, 1f))

        btnShowAll = Button(context).apply {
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
                    onStateChanged = { render() }
                )
            }
        }
        header.addView(btnShowAll, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        rootView.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        latestRow = LinearLayout(context).apply {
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
                    onStateChanged = { render() }
                )
            }
        }

        imgIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        latestRow.addView(
            imgIcon,
            LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
        )

        val textCol = LinearLayout(context).apply { orientation = VERTICAL }
        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(txtTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        textCol.addView(txtMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        latestRow.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismiss = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.hideAnnouncement(context, latest)
                render()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        latestRow.addView(
            btnDismiss,
            LayoutParams(dp(34), dp(34)).apply { marginStart = dp(6) }
        )

        imgChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        latestRow.addView(
            imgChevron,
            LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2) }
        )
        rootView.addView(latestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun applyTheme() {
        val card = UiStyleHelper.cardHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)

        rootView.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )
        txtCaption.setTextColor(mutedColor)
        btnShowAll.setTextColor(accentColor)
        txtTitle.setTextColor(strongColor)
        txtMeta.setTextColor(mutedColor)
        unreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(UiStyleHelper.parseColorCached(posFgHex))
        }
        imgIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, posFgHex, 20)
        )
        imgIcon.background = UiStyleHelper.hairlineBg(context, posBgHex, 10f, posBdHex)
        imgChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismiss.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismiss.background = UiStyleHelper.rippleTransparentBg(context, 99f)
    }

    fun updateLocalizedLabels() {
        txtCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        btnDismiss.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
    }

    fun hide() {
        rootView.visibility = View.GONE
    }

    fun render() {
        val items = AppAnnouncementsHelper.getVisibleAnnouncements(context)
        if (items.isEmpty()) {
            rootView.visibility = View.GONE
            return
        }
        val latest = items.first()
        txtCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        unreadDot.visibility = if (AppAnnouncementsHelper.isUnread(context, latest)) View.VISIBLE else View.GONE
        if (items.size > 1) {
            btnShowAll.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)
            btnShowAll.visibility = View.VISIBLE
        } else {
            btnShowAll.visibility = View.GONE
        }
        txtTitle.text = latest.title
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        txtMeta.text = if (latest.dateBadge.isNotBlank()) {
            "${latest.dateBadge}  •  $tapHint"
        } else {
            tapHint
        }
        rootView.visibility = View.VISIBLE
    }
}
'''

EN_STRINGS = [
    ("weekday_holiday_one", "Weekday holiday (1)"),
    ("weekday_holiday_many", "Weekday holidays (%1$d)"),
    ("yearly_pdf_avg_hours_unit", "h / d"),
    ("yearly_share_route_short", "Helsinki ↔ %1$s"),
    ("status_demo_label", "Demo"),
    ("common_ok", "OK"),
]

FI_STRINGS = [
    ("weekday_holiday_one", "Arkipyhävapaa (1)"),
    ("weekday_holiday_many", "Arkipyhävapaat (%1$d)"),
    ("yearly_pdf_avg_hours_unit", "h / pv"),
    ("yearly_share_route_short", "Hki ↔ %1$s"),
    ("status_demo_label", "Demo"),
    ("common_ok", "OK"),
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


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun areAnimationsEnabled(context: Context): Boolean" in text:
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    if "import android.provider.Settings" not in text:
        a_imp = "import android.content.Context\n"
        if a_imp not in text:
            print("  [VIRHE] import android.content.Context ei löytynyt: UiStyleHelper.kt")
            return False
        text = text.replace(a_imp, a_imp + "import android.provider.Settings\n", 1)

    a_end = "\n}\n\ninternal fun Context.dp("
    if a_end not in text:
        print("  [VIRHE] UiStyleHelper loppuankkuri puuttuu")
        return False
    anim_fn = """
    fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }
"""
    text = text.replace(a_end, anim_fn + a_end, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    return False


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun formatDecimal(" in text and "fun formatClockMinutes(" in text:
        print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
        return False

    anchor = """    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        return String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", sep)
    }"""
    if anchor not in text:
        print("  [VIRHE] formatHoursDecimal-ankkuri puuttuu: ShiftDomainUtils.kt")
        return False
    extra = anchor + """

    fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String {
        val sep = if (en) "." else ","
        val safe = if (value.isFinite() && value >= 0.0) value else 0.0
        val fmt = if (decimals <= 0) "%,.0f" else "%,.${decimals}f"
        return String.format(Locale.US, fmt, safe).replace(",", " ").replace(".", sep)
    }

    fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }"""
    text = text.replace(anchor, extra, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if '"highlight_other_location_shifts"' in text and "AtomicBoolean(false)" in text and "LEGACY_KEY_MAP" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    if "import java.util.concurrent.atomic.AtomicBoolean" not in text:
        a_imp = "import kotlinx.coroutines.withContext\n"
        if a_imp in text:
            text = text.replace(a_imp, a_imp + "import java.util.concurrent.atomic.AtomicBoolean\n", 1)

    old_keys = """    private val SAFE_PREF_KEYS: Set<String> = setOf(
        "app_theme_mode",
        "app_language",
        "tinted_shift_badges",
        "color_morning_rgb",
        "color_evening_rgb",
        "color_night_rgb",
        "home_unit_name",
        "highlight_other_location",
        "show_shift_periods",
        "show_finnish_holidays",
        "show_short_rest_warning",
        "shift_period_anchor_iso",
        "period_balance_tracking_enabled",
        "shift_reminders_enabled",
        "shift_reminder_minutes",
        "forgotten_stamp_guard_enabled",
        "forgotten_stamp_guard_minutes",
        "live_pill_enabled",
        "track_requests_enabled",
        "notify_shift_changes_enabled",
        "calendar_sync_enabled",
        "calendar_user_tag",
        "sync_all_day_leaves",
        "cal_color_morning",
        "cal_color_evening",
        "cal_color_night",
        "cal_color_leave",
        "allowance_salary_mode",
        "allowance_salary_value",
        "allowance_monthly_divisor",
        "allowance_salary_history_json",
        "unit_commute_km_json",
        "unit_merge_map_json",
        "yearly_commute_mode",
        "yearly_change_log_v1"
    )"""
    new_keys = """    private val SAFE_PREF_KEYS: Set<String> = setOf(
        "app_theme_mode",
        "app_language",
        "tinted_shift_badges",
        "color_morning_rgb",
        "color_evening_rgb",
        "color_night_rgb",
        "home_unit_name",
        "highlight_other_location_shifts",
        "show_shift_periods",
        "show_finnish_holidays",
        "show_short_rest_warning",
        "shift_period_anchor_iso",
        "period_balance_tracking_enabled",
        "shift_reminders_enabled",
        "reminder_minutes",
        "forgotten_stamp_guard_enabled",
        "forgotten_stamp_guard_minutes",
        "live_stamp_pill_enabled",
        "track_requests",
        "notify_shift_changes_enabled",
        "sync_calendar_enabled",
        "calendar_user_tag",
        "allowance_salary_mode",
        "allowance_salary_value",
        "allowance_monthly_divisor",
        "allowance_salary_history_json",
        "unit_commute_km_json",
        "unit_merge_map_json",
        "yearly_commute_mode",
        "yearly_change_log_v1"
    )

    private val LEGACY_KEY_MAP: Map<String, String> = mapOf(
        "highlight_other_location" to "highlight_other_location_shifts",
        "shift_reminder_minutes" to "reminder_minutes",
        "live_pill_enabled" to "live_stamp_pill_enabled",
        "track_requests_enabled" to "track_requests",
        "calendar_sync_enabled" to "sync_calendar_enabled"
    )"""
    if old_keys in text:
        text = text.replace(old_keys, new_keys, 1)

    old_lock = """    @Volatile
    private var isExporting: Boolean = false

    fun exportAndShareBackup(context: Context) {
        if (isExporting) return
        isExporting = true"""
    new_lock = """    private val isExporting = AtomicBoolean(false)

    fun exportAndShareBackup(context: Context) {
        if (!isExporting.compareAndSet(false, true)) return"""
    if old_lock in text:
        text = text.replace(old_lock, new_lock, 1)
    text = text.replace("                    isExporting = false", "                    isExporting.set(false)", 1)

    old_import_loop = """                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k !in SAFE_PREF_KEYS) continue
                    val entry = prefsObj.optJSONObject(k) ?: continue
                    when (entry.optString("t", "")) {
                        "b" -> { editor.putBoolean(k, entry.optBoolean("v")); prefsCount++ }
                        "i" -> { editor.putInt(k, entry.optInt("v")); prefsCount++ }
                        "l" -> { editor.putLong(k, entry.optLong("v")); prefsCount++ }
                        "f" -> { editor.putFloat(k, entry.optDouble("v").toFloat()); prefsCount++ }
                        "s" -> { editor.putString(k, entry.optString("v", "")); prefsCount++ }
                    }
                }"""
    new_import_loop = """                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val k = LEGACY_KEY_MAP[rawKey] ?: rawKey
                    if (k !in SAFE_PREF_KEYS) continue
                    val entry = prefsObj.optJSONObject(rawKey) ?: continue
                    when (entry.optString("t", "")) {
                        "b" -> { editor.putBoolean(k, entry.optBoolean("v")); prefsCount++ }
                        "i" -> { editor.putInt(k, entry.optInt("v")); prefsCount++ }
                        "l" -> { editor.putLong(k, entry.optLong("v")); prefsCount++ }
                        "f" -> { editor.putFloat(k, entry.optDouble("v").toFloat()); prefsCount++ }
                        "s" -> { editor.putString(k, entry.optString("v", "")); prefsCount++ }
                    }
                }"""
    if old_import_loop in text:
        text = text.replace(old_import_loop, new_import_loop, 1)

    old_imp_end = """            YearlyArchiveStore.importArchiveJson(context, root.optJSONObject("yearlyArchive"))

            ImportResult("""
    new_imp_end = """            YearlyArchiveStore.importArchiveJson(context, root.optJSONObject("yearlyArchive"))
            HolidayMedalHelper.invalidateCache()
            CalendarChangeTracker.invalidateCache()
            AppAnnouncementsHelper.invalidatePastMonthsCache()

            ImportResult("""
    if old_imp_end in text:
        text = text.replace(old_imp_end, new_imp_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun clearChanges(context: Context, clearYearlyLog: Boolean = false)" in text and "fun invalidateCache()" in text:
        print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
        return False

    old_clear = """    fun clearChanges(context: Context) = synchronized(trackerLock) {
        context.numeronPrefs()
            .edit()
            .remove(KEY_CHANGES)
            .apply()
    }"""
    new_clear = """    fun invalidateCache() = synchronized(trackerLock) {
        cachedChangesRaw = null
        cachedChangesList = null
    }

    fun clearChanges(context: Context, clearYearlyLog: Boolean = false) = synchronized(trackerLock) {
        val editor = context.applicationContext.numeronPrefs()
            .edit()
            .remove(KEY_CHANGES)
        if (clearYearlyLog) {
            editor.remove(KEY_YEARLY_CHANGE_LOG)
        }
        editor.apply()
        cachedChangesRaw = null
        cachedChangesList = null
    }"""
    if old_clear not in text:
        print("  [VIRHE] clearChanges-ankkuri puuttuu: CalendarChangeTracker.kt")
        return False
    text = text.replace(old_clear, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    return False


def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "HolidayMedalHelper.invalidateCache()" in text and "clearChanges(appCtx, clearYearlyLog = true)" in text:
        print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
        return False

    old_wipe = "        CalendarChangeTracker.clearChanges(appCtx)"
    new_wipe = (
        "        CalendarChangeTracker.clearChanges(appCtx, clearYearlyLog = true)\n"
        "        HolidayMedalHelper.invalidateCache()\n"
        "        AppAnnouncementsHelper.invalidatePastMonthsCache()"
    )
    if old_wipe not in text:
        print("  [VIRHE] clearChanges(appCtx)-ankkuri puuttuu: SettingsSystemHelper.kt")
        return False
    text = text.replace(old_wipe, new_wipe, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt")
        return True
    return False


def patch_app_announcements_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "const val ENABLE_TEST_MENU = false" in text
        and "fun preload(context: Context)" in text
        and "fun invalidatePastMonthsCache()" in text
    ):
        print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
        return False

    if "import android.os.Looper" not in text:
        a_imp = "import android.content.ContextWrapper\n"
        if a_imp in text:
            text = text.replace(a_imp, a_imp + "import android.os.Looper\n", 1)

    text = text.replace("const val ENABLE_TEST_MENU = true", "const val ENABLE_TEST_MENU = false", 1)

    old_count = """    private fun countPastCachedMonths(context: Context, today: LocalDate): Int {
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
    }"""

    new_count = """    @Volatile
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
    }"""

    if old_count in text:
        text = text.replace(old_count, new_count, 1)

    old_clr = """    fun clearDemoState() {
        synchronized(stateLock) {
            demoHiddenIds.clear()
            demoSeenIds.clear()
        }
    }"""
    new_clr = """    fun clearDemoState() {
        synchronized(stateLock) {
            demoHiddenIds.clear()
            demoSeenIds.clear()
        }
        invalidatePastMonthsCache()
    }"""
    if old_clr in text:
        text = text.replace(old_clr, new_clr, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    return False


def patch_main_activity_preload(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "AppAnnouncementsHelper.preload(this@MainActivity)" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False
    anchor = "            CalendarChangeTracker.preload(this@MainActivity)\n"
    if anchor not in text:
        print("  [VIRHE] CalendarChangeTracker.preload-ankkuri puuttuu: MainActivity.kt")
        return False
    text = text.replace(anchor, anchor + "            AppAnnouncementsHelper.preload(this@MainActivity)\n", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "AppAnnouncementsHelper.invalidatePastMonthsCache()" in text:
        print("  [OK - jo sovellettu] NumeronCacheStore.kt")
        return False
    anchor = "            HolidayMedalHelper.invalidateCache()\n"
    if anchor not in text:
        print("  [VIRHE] HolidayMedalHelper.invalidateCache()-ankkuri puuttuu: NumeronCacheStore.kt")
        return False
    text = text.replace(anchor, anchor + "            AppAnnouncementsHelper.invalidatePastMonthsCache()\n", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        return True
    return False


def patch_day_notes_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "JsonFileStore.readJsonObject(" in text and "JsonFileStore.persistAsyncOrSync(" in text:
        print("  [OK - jo sovellettu] DayNotesManager.kt")
        return False

    # Poista Looper-import kun persistAsyncOrSync siirretään JsonFileStoreen
    text = text.replace("import android.os.Looper\n", "", 1)

    old_load1 = """            val file = storageFile(context, demo)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))"""
    new_load1 = "            val root = JsonFileStore.readJsonObject(storageFile(context, demo)) ?: return"
    if old_load1 in text:
        text = text.replace(old_load1, new_load1, 1)

    old_load2 = """            val file = compStorageFile(context, demo)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))"""
    new_load2 = "            val root = JsonFileStore.readJsonObject(compStorageFile(context, demo)) ?: return"
    if old_load2 in text:
        text = text.replace(old_load2, new_load2, 1)

    old_persist = """    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun schedulePersistLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (loadedForDemo == demo) {
                        persistLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistLocked(appCtx, demo)
        }
    }

    private fun schedulePersistCompLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (compLoadedForDemo == demo) {
                        persistCompLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistCompLocked(appCtx, demo)
        }
    }"""

    new_persist = """    private fun persistLocked(context: Context, demo: Boolean) {
        JsonFileStore.writeAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        JsonFileStore.writeAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
    }

    private fun schedulePersistLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        JsonFileStore.persistAsyncOrSync(lock) {
            if (loadedForDemo == demo) {
                persistLocked(appCtx, demo)
            }
        }
    }

    private fun schedulePersistCompLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        JsonFileStore.persistAsyncOrSync(lock) {
            if (compLoadedForDemo == demo) {
                persistCompLocked(appCtx, demo)
            }
        }
    }"""
    if old_persist in text:
        text = text.replace(old_persist, new_persist, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DayNotesManager.kt")
        return True
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "JsonFileStore.readJsonObject(" in text and "JsonFileStore.persistAsyncOrSync(" in text:
        print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
        return False

    text = text.replace("import android.os.Looper\n", "", 1)

    old_load = """            val file = storageFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))"""
    new_load = "            val root = JsonFileStore.readJsonObject(storageFile(context)) ?: return"
    if old_load in text:
        text = text.replace(old_load, new_load, 1)

    old_persist = """    private fun persistLocked(context: Context) {
        try {
            applyRetentionPoliciesLocked()
            val root = JSONObject().put("periods", serializeBaselinesLocked())
            ShiftDomainUtils.writeFileAtomically(storageFile(context), root.toString())
        } catch (_: Exception) {
        }
    }"""
    new_persist = """    private fun persistLocked(context: Context) {
        applyRetentionPoliciesLocked()
        val root = JSONObject().put("periods", serializeBaselinesLocked())
        JsonFileStore.writeAtomically(storageFile(context), root.toString())
    }"""
    if old_persist in text:
        text = text.replace(old_persist, new_persist, 1)

    old_sched = """    private fun schedulePersistLocked(context: Context) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    persistLocked(appCtx)
                }
            }
        } else {
            persistLocked(appCtx)
        }
    }"""
    new_sched = """    private fun schedulePersistLocked(context: Context) {
        val appCtx = context.applicationContext
        JsonFileStore.persistAsyncOrSync(lock) {
            persistLocked(appCtx)
        }
    }"""
    if old_sched in text:
        text = text.replace(old_sched, new_sched, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt")
        return True
    return False


def patch_yearly_archive_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "JsonFileStore.readJsonObject(" in text and "ShiftDomainUtils.formatClockMinutes(" in text and "AppAnnouncementsHelper.invalidatePastMonthsCache()" in text:
        print("  [OK - jo sovellettu] YearlyArchiveStore.kt")
        return False

    old_fmt = """    private fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }"""
    if old_fmt in text:
        text = text.replace(old_fmt, "", 1)
        text = text.replace("formatClockMinutes(", "ShiftDomainUtils.formatClockMinutes(")

    old_load = """            val file = archiveFile(appCtx)
            if (file.exists()) {
                val root = JSONObject(file.readText(Charsets.UTF_8))"""
    new_load = """            val root = JsonFileStore.readJsonObject(archiveFile(appCtx))
            if (root != null) {"""
    if old_load in text:
        text = text.replace(old_load, new_load, 1)

    old_persist = """    private fun persistLocked(appCtx: Context): Boolean {
        return try {
            val raw = buildRootJsonLocked().toString()
            ShiftDomainUtils.writeFileAtomically(archiveFile(appCtx), raw)
            HolidayMedalHelper.invalidateCache()
            true
        } catch (_: Exception) {
            false
        }
    }"""
    new_persist = """    private fun persistLocked(appCtx: Context): Boolean {
        val ok = JsonFileStore.writeAtomically(archiveFile(appCtx), buildRootJsonLocked().toString())
        if (ok) {
            HolidayMedalHelper.invalidateCache()
            AppAnnouncementsHelper.invalidatePastMonthsCache()
        }
        return ok
    }"""
    if old_persist in text:
        text = text.replace(old_persist, new_persist, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyArchiveStore.kt")
        return True
    return False


def patch_holiday_medal_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "internal fun ribbonStyleKey(" in text
        and "private var shineBaseShader: LinearGradient? = null" in text
        and "YearDataLoader.loadMonth(" in text
        and "val nextYearGrandSlam =" in text
    ):
        print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
        return False

    # 1. Import Matrix, poista Settings-import
    if "import android.graphics.Matrix" not in text:
        text = text.replace("import android.graphics.LinearGradient\n", "import android.graphics.LinearGradient\nimport android.graphics.Matrix\n", 1)
    text = text.replace("import android.provider.Settings\n", "", 1)

    # 2. Korvaa paikallinen areAnimationsEnabled -> UiStyleHelper.areAnimationsEnabled
    old_anim_fn = """    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }"""
    if old_anim_fn in text:
        text = text.replace(old_anim_fn, "", 1)
        text = text.replace("areAnimationsEnabled(context)", "UiStyleHelper.areAnimationsEnabled(context)")

    # 3. Tee ribbonStyleKey internaliksi YearlyShowcaseHelperin uudelleenkäyttöä varten
    text = text.replace("    private fun ribbonStyleKey(kind: HolidayKind): String = when (kind) {", "    internal fun ribbonStyleKey(kind: HolidayKind): String = when (kind) {", 1)

    # 4. Delegoi loadMonthForMedals yhteiseen YearDataLoader-luokkaan
    old_load_m = """    private fun loadMonthForMedals(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>
    ): MonthDisplayData? {
        return if (isDemo) {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts.value, year, month)
        } else {
            NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                ?: YearlyArchiveStore.loadArchivedMonth(context, year, month)
                ?: fallbackShifts.value.takeIf { it.isNotEmpty() }?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                }
        }
    }"""
    new_load_m = """    private fun loadMonthForMedals(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>
    ): MonthDisplayData? = YearDataLoader.loadMonth(
        context = context,
        year = year,
        month = month,
        isDemo = isDemo,
        demoShifts = demoShifts,
        fallbackShifts = fallbackShifts
    )"""
    if old_load_m in text:
        text = text.replace(old_load_m, new_load_m, 1)

    # 5. Korjaa 31.12. Grand Slam -erikoistapaus
    old_dec31 = """            if (nextYearNyStreak >= 2) {
                dateMedals[dec31] = HolidayMedal(
                    kind = HolidayKind.NEW_YEAR,
                    tier = tierForStreak(nextYearNyStreak),
                    year = year + 1,
                    streakYears = nextYearNyStreak,
                    startYear = (year + 1) - nextYearNyStreak + 1
                )
            }"""
    new_dec31 = """            if (nextYearNyStreak >= 2) {
                dateMedals[dec31] = HolidayMedal(
                    kind = HolidayKind.NEW_YEAR,
                    tier = tierForStreak(nextYearNyStreak),
                    year = year + 1,
                    streakYears = nextYearNyStreak,
                    startYear = (year + 1) - nextYearNyStreak + 1
                )
            } else if (nextYearNyStreak == 1) {
                val nextY = year + 1
                val nextYearGrandSlam =
                    checkWorkedHoliday(context, nextY, HolidayKind.CHRISTMAS, isDemo, demoShifts, fallbackShifts, monthMemo) == true &&
                        checkWorkedHoliday(context, nextY, HolidayKind.MIDSUMMER, isDemo, demoShifts, fallbackShifts, monthMemo) == true &&
                        checkWorkedHoliday(context, nextY, HolidayKind.EASTER, isDemo, demoShifts, fallbackShifts, monthMemo) == true
                if (nextYearGrandSlam) {
                    dateMedals[dec31] = HolidayMedal(
                        kind = HolidayKind.GRAND_SLAM,
                        tier = MedalTier.GOLD,
                        year = nextY,
                        streakYears = 4,
                        startYear = nextY
                    )
                }
            }"""
    if old_dec31 in text:
        text = text.replace(old_dec31, new_dec31, 1)

    # 6. Poista per-frame LinearGradient-allokaatiot HolidayMedalView.onDraw()-metodista (cache + Matrix)
    old_shine_fields = """        private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
        private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
        private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62f else 52f
        private var shineProgress: Float = -1f
        private var wasShiningLastFrame: Boolean = false
        private var animator: ValueAnimator? = null"""
    new_shine_fields = """        private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
        private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
        private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62 else 52
        private val shineMatrix = Matrix()
        private var cachedShaderW: Float = 0f
        private var cachedShaderH: Float = 0f
        private var shineBaseShader: LinearGradient? = null
        private var shineProgress: Float = -1f
        private var wasShiningLastFrame: Boolean = false
        private var animator: ValueAnimator? = null

        private fun ensureShadersForSize(w: Float, h: Float, cx: Float, cy: Float, r: Float) {
            if (cachedShaderW == w && cachedShaderH == h && metalDiscPaint.shader != null) return
            cachedShaderW = w
            cachedShaderH = h
            metalDiscPaint.shader = LinearGradient(
                cx - r,
                cy - r,
                cx + r,
                cy + r,
                intArrayOf(metalHighlight, metalColor, metalShadow),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            val dirX = 0.80f
            val dirY = 0.60f
            val bandHalf = 0.44f * r
            val midAlpha = (maxShineAlpha * 0.55f).toInt()
            val edgeAlpha = (maxShineAlpha * 0.12f).toInt()
            shineBaseShader = LinearGradient(
                -dirX * bandHalf,
                -dirY * bandHalf,
                dirX * bandHalf,
                dirY * bandHalf,
                intArrayOf(
                    shineTransparent,
                    ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                    ColorUtils.setAlphaComponent(shineColor, midAlpha),
                    ColorUtils.setAlphaComponent(shineColor, maxShineAlpha),
                    ColorUtils.setAlphaComponent(shineColor, midAlpha),
                    ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                    shineTransparent
                ),
                floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
                Shader.TileMode.CLAMP
            )
        }"""
    if old_shine_fields in text:
        text = text.replace(old_shine_fields, new_shine_fields, 1)

    old_disc_shader = """            // 2. Metallisävytetty mitalikiekko (3D-gradientti + kohoreunus)
            metalDiscPaint.shader = LinearGradient(
                cx - r,
                cy - r,
                cx + r,
                cy + r,
                intArrayOf(metalHighlight, metalColor, metalShadow),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, metalDiscPaint)"""
    new_disc_shader = """            // 2. Metallisävytetty mitalikiekko (esivälimuistitettu 3D-gradientti + kohoreunus)
            ensureShadersForSize(w, h, cx, cy, r)
            canvas.drawCircle(cx, cy, r, metalDiscPaint)"""
    if old_disc_shader in text:
        text = text.replace(old_disc_shader, new_disc_shader, 1)

    old_shine_draw = """            // 5. Hienovarainen, pehmeä viisto metallikiilto (liukuu koko kiekon yli reunasta reunaan)
            if (animateEnabled && shineProgress in 0f..1f) {
                val u = shineProgress
                val smooth = u * u * (3f - 2f * u)
                val motion = 0.85f * u + 0.15f * smooth
                val edgeFade = when {
                    u < 0.10f -> {
                        val t = u / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    u > 0.90f -> {
                        val t = (1f - u) / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    else -> 1f
                }
                val peakAlpha = (maxShineAlpha * edgeFade).toInt().coerceIn(0, 255)
                if (peakAlpha > 1) {
                    val save = canvas.save()
                    tmpPath.reset()
                    tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                    canvas.clipPath(tmpPath)
                    val dirX = 0.80f
                    val dirY = 0.60f
                    val offset = (-1.65f + 3.30f * motion) * r
                    val bandHalf = 0.44f * r
                    val mx = cx + dirX * offset
                    val my = cy + dirY * offset
                    val midAlpha = (peakAlpha * 0.55f).toInt()
                    val edgeAlpha = (peakAlpha * 0.12f).toInt()
                    shinePaint.shader = LinearGradient(
                        mx - dirX * bandHalf,
                        my - dirY * bandHalf,
                        mx + dirX * bandHalf,
                        my + dirY * bandHalf,
                        intArrayOf(
                            shineTransparent,
                            ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                            ColorUtils.setAlphaComponent(shineColor, midAlpha),
                            ColorUtils.setAlphaComponent(shineColor, peakAlpha),
                            ColorUtils.setAlphaComponent(shineColor, midAlpha),
                            ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                            shineTransparent
                        ),
                        floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, r, shinePaint)
                    canvas.restoreToCount(save)
                }
            }"""
    new_shine_draw = """            // 5. Hienovarainen, pehmeä viisto metallikiilto (nolla-allokaatio Matrix-siirrolla)
            val baseShader = shineBaseShader
            if (animateEnabled && baseShader != null && shineProgress in 0f..1f) {
                val u = shineProgress
                val smooth = u * u * (3f - 2f * u)
                val motion = 0.85f * u + 0.15f * smooth
                val edgeFade = when {
                    u < 0.10f -> {
                        val t = u / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    u > 0.90f -> {
                        val t = (1f - u) / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    else -> 1f
                }
                val paintAlpha = (255f * edgeFade).toInt().coerceIn(0, 255)
                if (paintAlpha > 4) {
                    val save = canvas.save()
                    tmpPath.reset()
                    tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                    canvas.clipPath(tmpPath)
                    val offset = (-1.65f + 3.30f * motion) * r
                    val mx = cx + 0.80f * offset
                    val my = cy + 0.60f * offset
                    shineMatrix.setTranslate(mx, my)
                    baseShader.setLocalMatrix(shineMatrix)
                    shinePaint.shader = baseShader
                    shinePaint.alpha = paintAlpha
                    canvas.drawCircle(cx, cy, r, shinePaint)
                    canvas.restoreToCount(save)
                }
            }"""
    if old_shine_draw in text:
        text = text.replace(old_shine_draw, new_shine_draw, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        return True
    return False


def patch_yearly_report_extras_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "(weightedBaseMinutes / 60.0)" in text
        and "private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)" in text
        and "UiStyleHelper.areAnimationsEnabled(context)" in text
    ):
        print("  [OK - jo sovellettu] YearlyReportExtrasHelper.kt")
        return False

    # 1. Poista käyttämätön Settings-import & paikallinen areAnimationsEnabled
    text = text.replace("import android.provider.Settings\n", "", 1)
    old_anim_fn = """    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }"""
    if old_anim_fn in text:
        text = text.replace(old_anim_fn, "", 1)
        text = text.replace("areAnimationsEnabled(context)", "UiStyleHelper.areAnimationsEnabled(context)")

    # 2. Korjaa todellisen KTA:n jakaja vajaalta palkkavuodelta
    old_kta = """            effectiveHourlyRate = if (weightedBaseMinutes > 0 && totalMinutes > 0 && combinedEur != null) {
                (weightedBaseRateSum / weightedBaseMinutes.toDouble()) + (combinedEur / (totalMinutes / 60.0))
            } else {
                null
            }"""
    new_kta = """            effectiveHourlyRate = if (weightedBaseMinutes > 0 && combinedEur != null) {
                (weightedBaseRateSum / weightedBaseMinutes.toDouble()) + (combinedEur / (weightedBaseMinutes / 60.0))
            } else {
                null
            }"""
    if old_kta in text:
        text = text.replace(old_kta, new_kta, 1)

    # 3. Nosta boldTypeface kentäksi pois MonthlyHoursBarChartView.onDraw()-silmukasta
    old_tf_field = "        private val tmpRect = RectF()"
    new_tf_field = "        private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)\n        private val tmpRect = RectF()"
    if "private val boldTypeface =" not in text and old_tf_field in text:
        text = text.replace(old_tf_field, new_tf_field, 1)
    text = text.replace(
        "                    Typeface.create(Typeface.DEFAULT, Typeface.BOLD)\n                } else {\n                    Typeface.DEFAULT",
        "                    boldTypeface\n                } else {\n                    Typeface.DEFAULT",
        1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportExtrasHelper.kt")
        return True
    return False


def patch_yearly_fun_stats_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "internal const val EARTH_CIRCUMFERENCE_KM" in text
        and "internal val FINLAND_BORDER" in text
        and "UiStyleHelper.areAnimationsEnabled(context)" in text
        and "ShiftDomainUtils.formatDecimal(" in text
    ):
        print("  [OK - jo sovellettu] YearlyFunStatsHelper.kt")
        return False

    text = text.replace("import android.provider.Settings\n", "", 1)

    # Tee karttadata internaliksi YearlyShowcaseHelperin uudelleenkäyttöä varten
    text = text.replace("    private const val EARTH_CIRCUMFERENCE_KM = 40075.0", "    internal const val EARTH_CIRCUMFERENCE_KM = 40075.0", 1)
    text = text.replace("    private data class CommuteCity(", "    internal data class CommuteCity(", 1)
    text = text.replace("    private val HELSINKI = CommuteCity(", "    internal val HELSINKI = CommuteCity(", 1)
    text = text.replace("    private val FINLAND_CITIES = listOf(", "    internal val FINLAND_CITIES = listOf(", 1)
    text = text.replace("    private val FINLAND_BORDER = floatArrayOf(", "    internal val FINLAND_BORDER = floatArrayOf(", 1)
    text = text.replace("    private fun pickCommuteCity(totalKm: Double):", "    internal fun pickCommuteCity(totalKm: Double):", 1)

    old_anim_fn = """    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }"""
    if old_anim_fn in text:
        text = text.replace(old_anim_fn, "", 1)
        text = text.replace("areAnimationsEnabled(context)", "UiStyleHelper.areAnimationsEnabled(context)")

    old_fmt = """    private fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String {
        val sep = if (en) "." else ","
        val safe = if (value.isFinite() && value >= 0.0) value else 0.0
        val fmt = if (decimals <= 0) "%,.0f" else "%,.${decimals}f"
        return String.format(Locale.US, fmt, safe).replace(",", " ").replace(".", sep)
    }

    private fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }"""
    new_fmt = """    private fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String =
        ShiftDomainUtils.formatDecimal(value, en, decimals)

    private fun formatClockMinutes(mins: Int): String =
        ShiftDomainUtils.formatClockMinutes(mins)"""
    if old_fmt in text:
        text = text.replace(old_fmt, new_fmt, 1)

    # Tarkista jäikö Locale käyttämättömäksi
    body_no_imp = "\n".join(l for l in text.splitlines() if not l.startswith("import "))
    if not re.search(r"\bLocale\b", body_no_imp):
        text = text.replace("import java.util.Locale\n", "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyFunStatsHelper.kt")
        return True
    return False


def patch_yearly_insights_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "UiStyleHelper.areAnimationsEnabled(context)" in text and "ShiftDomainUtils.formatDecimal(perMonth, en, 1)" in text:
        print("  [OK - jo sovellettu] YearlyInsightsHelper.kt")
        return False

    text = text.replace("import android.provider.Settings\n", "", 1)
    old_anim_fn = """    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }"""
    if old_anim_fn in text:
        text = text.replace(old_anim_fn, "", 1)
        text = text.replace("areAnimationsEnabled(context)", "UiStyleHelper.areAnimationsEnabled(context)")

    old_permo = """            val sep = if (en) "." else ","
            val perMoStr = String.format(Locale.US, "%.1f", perMonth).replace(".", sep)"""
    new_permo = "            val perMoStr = ShiftDomainUtils.formatDecimal(perMonth, en, 1)"
    if old_permo in text:
        text = text.replace(old_permo, new_permo, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyInsightsHelper.kt")
        return True
    return False


def patch_yearly_showcase_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "private val isSharingYearCard = AtomicBoolean(false)" in text
        and "YearDataLoader.resolveYearsWithData(" in text
        and "HolidayMedalHelper.ribbonStyleKey(" in text
        and "YearlyFunStatsHelper.FINLAND_BORDER" in text
        and "R.string.yearly_share_route_short" in text
    ):
        print("  [OK - jo sovellettu] YearlyShowcaseHelper.kt")
        return False

    # 1. Importit
    if "import java.util.concurrent.atomic.AtomicBoolean" not in text:
        text = text.replace("import java.util.Locale\n", "import java.util.Locale\nimport java.util.concurrent.atomic.AtomicBoolean\n", 1)
    text = text.replace("import android.provider.Settings\n", "", 1)

    # 2. AtomicBoolean + poista kopioidut karttavakiot / areAnimationsEnabled / formatDecimal
    old_head = """    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    private const val EARTH_CIRCUMFERENCE_KM = 40075.0

    @Volatile
    private var isSharingYearCard: Boolean = false"""
    new_head = """    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    private val isSharingYearCard = AtomicBoolean(false)"""
    if old_head in text:
        text = text.replace(old_head, new_head, 1)

    old_geo_pat = re.compile(
        r'    private data class ShareCity[\s\S]*?    private fun formatDecimal\(value: Double, en: Boolean, decimals: Int = 1\): String \{[\s\S]*?\n    \}\n'
    )
    if old_geo_pat.search(text):
        text = old_geo_pat.sub("", text, count=1)

    text = text.replace("formatDecimal(", "ShiftDomainUtils.formatDecimal(")
    text = text.replace("EARTH_CIRCUMFERENCE_KM", "YearlyFunStatsHelper.EARTH_CIRCUMFERENCE_KM")
    text = text.replace("areAnimationsEnabled(context)", "UiStyleHelper.areAnimationsEnabled(context)")

    # 3. Käytä YearDataLoader.resolveYearsWithData Hall of Famessa (ei tyhjiä vuosia)
    text = text.replace(
        "val years = YearlyReportHelper.resolveAvailableYears(appCtx, currentYear)",
        "val years = YearDataLoader.resolveYearsWithData(appCtx, currentYear)",
        1,
    )

    # 4. AtomicBoolean shareYearCardAsPng-metodissa
    old_share_guard = """        if (isSharingYearCard) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.ui_1892d971), Toast.LENGTH_SHORT).show()
            return
        }
        isSharingYearCard = true"""
    new_share_guard = """        if (!isSharingYearCard.compareAndSet(false, true)) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.ui_1892d971), Toast.LENGTH_SHORT).show()
            return
        }"""
    if old_share_guard in text:
        text = text.replace(old_share_guard, new_share_guard, 1)
    text = text.replace("                    isSharingYearCard = false", "                    isSharingYearCard.set(false)", 1)

    # 5. Poista duplikoitu styleKey when-lohko -> HolidayMedalHelper.ribbonStyleKey(m.kind)
    old_style_key = """                val styleKey = when (m.kind) {
                    HolidayMedalHelper.HolidayKind.INDEPENDENCE -> "independence"
                    HolidayMedalHelper.HolidayKind.CHRISTMAS -> "christmas"
                    HolidayMedalHelper.HolidayKind.MIDSUMMER -> "midsummer"
                    HolidayMedalHelper.HolidayKind.MAY_DAY -> "mayday"
                    HolidayMedalHelper.HolidayKind.GRAND_SLAM, HolidayMedalHelper.HolidayKind.DOUBLE, HolidayMedalHelper.HolidayKind.LEAP_DAY -> "royal"
                    HolidayMedalHelper.HolidayKind.NIGHT_VETERAN -> "night"
                    HolidayMedalHelper.HolidayKind.IRON_HEALTH -> "health"
                    HolidayMedalHelper.HolidayKind.MARATHON_STREAK, HolidayMedalHelper.HolidayKind.QUICK_TURNAROUND -> "fire"
                    else -> "default"
                }"""
    if old_style_key in text:
        text = text.replace(old_style_key, "                val styleKey = HolidayMedalHelper.ribbonStyleKey(m.kind)", 1)

    # 6. Käytä YearlyFunStatsHelper.FINLAND_BORDER / HELSINKI / pickCommuteCity + lokalisoidut reittitekstit + vähemmän Paint-allokaatioita
    text = text.replace("for (i in FINLAND_BORDER.indices step 2)", "val finBorder = YearlyFunStatsHelper.FINLAND_BORDER\n            for (i in finBorder.indices step 2)", 1)
    text = text.replace("FINLAND_BORDER[i]", "finBorder[i]")
    text = text.replace("FINLAND_BORDER[i + 1]", "finBorder[i + 1]")
    text = text.replace(
        "val targetCity = SHARE_CITIES.minByOrNull { abs(it.roundTripKm - commuteKm) } ?: SHARE_CITIES.last()",
        "val targetCity = YearlyFunStatsHelper.pickCommuteCity(commuteKm).first",
        1,
    )
    text = text.replace("HELSINKI.nx", "YearlyFunStatsHelper.HELSINKI.nx", 1)
    text = text.replace("HELSINKI.ny", "YearlyFunStatsHelper.HELSINKI.ny", 1)

    # Poista silmukan sisäinen Paint-allokaatio ja kovakoodattu "Hki ↔"
    old_leg_loop = """        var legY = y + 96f
        for ((sCol, cnt, lblRes) in slices) {
            val pct = ((cnt / totSh) * 100f).roundToInt()
            fillPaint.color = sCol
            canvas.drawCircle(pad + 244f, legY - 7f, 9f, fillPaint)
            val lPaint = Paint(smallPaint).apply { color = primaryCol; textSize = 23f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            canvas.drawText("${DemoModeHelper.str(context, lblRes)} $pct %", pad + 266f, legY, lPaint)
            legY += 48f
        }"""
    new_leg_loop = """        val boldLabelPaint = Paint(subPaint).apply { color = primaryCol; textSize = 23f }
        var legY = y + 96f
        for ((sCol, cnt, lblRes) in slices) {
            val pct = ((cnt / totSh) * 100f).roundToInt()
            fillPaint.color = sCol
            canvas.drawCircle(pad + 244f, legY - 7f, 9f, fillPaint)
            canvas.drawText("${DemoModeHelper.str(context, lblRes)} $pct %", pad + 266f, legY, boldLabelPaint)
            legY += 48f
        }"""
    if old_leg_loop in text:
        text = text.replace(old_leg_loop, new_leg_loop, 1)

    old_hki = '            canvas.drawText("Hki ↔ ${targetCity.name}", txtX, y + 178f, Paint(smallPaint).apply { color = secondaryCol; textSize = 22f })'
    new_hki = '            val routeTxt = DemoModeHelper.str(context, R.string.yearly_share_route_short, targetCity.name)\n            canvas.drawText(routeTxt, txtX, y + 178f, Paint(smallPaint).apply { color = secondaryCol; textSize = 22f })'
    if old_hki in text:
        text = text.replace(old_hki, new_hki, 1)

    # Siivoa mahdollisesti käyttämättä jäänyt abs-import
    body_no_imp = "\n".join(l for l in text.splitlines() if not l.startswith("import "))
    if not re.search(r"\babs\b", body_no_imp):
        text = text.replace("import kotlin.math.abs\n", "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyShowcaseHelper.kt")
        return True
    return False


def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "private val isRenderingPng = AtomicBoolean(false)" in text:
        print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
        return False

    if "import java.util.concurrent.atomic.AtomicBoolean" not in text:
        text = text.replace("import kotlinx.coroutines.withContext\n", "import kotlinx.coroutines.withContext\nimport java.util.concurrent.atomic.AtomicBoolean\n", 1)

    text = text.replace(
        "    @Volatile\n    private var isRenderingPng: Boolean = false",
        "    private val isRenderingPng = AtomicBoolean(false)",
        1,
    )
    old_guard = """        if (isRenderingPng) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_1892d971),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        isRenderingPng = true"""
    new_guard = """        if (!isRenderingPng.compareAndSet(false, true)) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_1892d971),
                Toast.LENGTH_SHORT
            ).show()
            return
        }"""
    if old_guard in text:
        text = text.replace(old_guard, new_guard, 1)
    text = text.replace("                    isRenderingPng = false", "                    isRenderingPng.set(false)", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt")
        return True
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "private var cachedFullDemoKey: String? = null" in text:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")
        return False

    old_cache = """    private var cachedDemoHistoryKey: String? = null
    private var cachedDemoHistoryShifts: List<WorkShift>? = null

    private fun clearDemoHistoryMemoryCache() {
        synchronized(demoHistoryLock) {
            cachedDemoHistoryKey = null
            cachedDemoHistoryShifts = null
        }
    }"""
    new_cache = """    private var cachedDemoHistoryKey: String? = null
    private var cachedDemoHistoryShifts: List<WorkShift>? = null
    private var cachedFullDemoKey: String? = null
    private var cachedFullDemoShifts: List<WorkShift>? = null

    private fun clearDemoHistoryMemoryCache() {
        synchronized(demoHistoryLock) {
            cachedDemoHistoryKey = null
            cachedDemoHistoryShifts = null
            cachedFullDemoKey = null
            cachedFullDemoShifts = null
        }
    }"""
    if old_cache not in text:
        print("  [VIRHE] demoHistoryLock-ankkuri puuttuu: DemoModeHelper.kt")
        return False
    text = text.replace(old_cache, new_cache, 1)

    old_gen = """    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val base = generateBaseDemoWorkShifts(context)
        return applyDemoStampOverridesToShifts(context, base)
    }"""
    new_gen = """    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val prefs = context.numeronPrefs()
        val cacheKey = buildString {
            append(prefs.getInt("demo_shift_variant", 0))
            append('|').append(LocalDate.now())
            append('|').append(isEnglish(context))
            append('|').append(prefs.getLong(KEY_DEMO_HISTORY_SEED, 0L))
            append('|').append(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "").orEmpty())
            append('|').append(prefs.getString(KEY_DEMO_TODAY_START_MINUTES, "").orEmpty())
        }
        synchronized(demoHistoryLock) {
            val cached = cachedFullDemoShifts
            if (cached != null && cachedFullDemoKey == cacheKey) {
                return cached
            }
        }
        val base = generateBaseDemoWorkShifts(context)
        val built = applyDemoStampOverridesToShifts(context, base)
        synchronized(demoHistoryLock) {
            cachedFullDemoKey = cacheKey
            cachedFullDemoShifts = built
        }
        return built
    }"""
    if old_gen not in text:
        print("  [VIRHE] generateDemoWorkShifts-ankkuri puuttuu: DemoModeHelper.kt")
        return False
    # Varmistetaan ettei KEY_DEMO_TODAY_START_MINUTES ole määrittelemätön: käytetään demo_today_shift_start_hour / todellisia avaimia
    if "KEY_DEMO_TODAY_START_MINUTES" not in text:
        new_gen = new_gen.replace(
            'append(\'|\').append(prefs.getString(KEY_DEMO_TODAY_START_MINUTES, "").orEmpty())',
            'append(\'|\').append(getDemoTodayShiftStart(context))',
        )
    text = text.replace(old_gen, new_gen, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    return False


def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.string.weekday_holiday_one" in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    old_hol = """        val en = DemoModeHelper.isEnglish(context)
        val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val itemsText = holidays.joinToString(", ") { (date, name) ->
            val dow = weekdays[date.dayOfWeek.value - 1]
            "$dow ${date.format(FMT_SHORT_DATE)} $name"
        }
        val prefix = if (en) {
            if (holidays.size == 1) "Weekday holiday (1)" else "Weekday holidays (${holidays.size})"
        } else {
            if (holidays.size == 1) "Arkipyhävapaa (1)" else "Arkipyhävapaat (${holidays.size})"
        }"""
    new_hol = """        val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
        val itemsText = holidays.joinToString(", ") { (date, name) ->
            val dow = weekdays[date.dayOfWeek.value - 1]
            "$dow ${date.format(FMT_SHORT_DATE)} $name"
        }
        val prefix = if (holidays.size == 1) {
            DemoModeHelper.str(context, R.string.weekday_holiday_one)
        } else {
            DemoModeHelper.str(context, R.string.weekday_holiday_many, holidays.size)
        }"""
    if old_hol not in text:
        print("  [VIRHE] formatWeekdayHolidaysLabel-ankkuri puuttuu: ShiftSummaryCardsHelper.kt")
        return False
    text = text.replace(old_hol, new_hol, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    return False


def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if 'DemoModeHelper.str(context, R.string.dur_m, currentMinutes)' in text:
        print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
        return False

    text = text.replace('valueTv.text = "$currentMinutes min"', 'valueTv.text = DemoModeHelper.str(context, R.string.dur_m, currentMinutes)', 1)
    text = text.replace('"$currentMinutes min ✎"', '"${DemoModeHelper.str(context, R.string.dur_m, currentMinutes)} ✎"', 1)
    text = text.replace('text = "$p min"', 'text = DemoModeHelper.str(context, R.string.dur_m, p)', 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt")
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "private val appAnnouncementsCard: NativeStampAnnouncementsCard" in text
        and "R.string.status_demo_label" in text
        and "R.string.common_ok" in text
    ):
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 1. Kovakoodatut tekstit -> strings.xml
    text = text.replace('txtStatus.text = "Demo"', 'txtStatus.text = DemoModeHelper.str(context, R.string.status_demo_label)', 1)
    text = text.replace('text = "OK"', 'text = DemoModeHelper.str(context, R.string.common_ok)', 1)

    # 2. Eriytä Kortti 5 -> NativeStampAnnouncementsCard
    old_fields = """    private val appBulletinsCard: LinearLayout
    private val txtAppBulletinsCaption: TextView
    private val appBulletinUnreadDot: View
    private val btnAllAppBulletins: Button
    private val appBulletinLatestRow: LinearLayout
    private val txtAppBulletinTitle: TextView
    private val txtAppBulletinMeta: TextView
    private val imgAppBulletinIcon: ImageView
    private val imgAppBulletinChevron: ImageView
    private val btnDismissAppBulletin: ImageButton"""
    if old_fields in text:
        text = text.replace(old_fields, "    private val appAnnouncementsCard: NativeStampAnnouncementsCard", 1)

    pat_card5 = re.compile(
        r'        // === KORTTI 5: VUOROVAHDIN OMAT TIEDOTTEET ===[\s\S]*?'
        r'        content\.addView\(appBulletinsCard, LayoutParams\(LayoutParams\.MATCH_PARENT, LayoutParams\.WRAP_CONTENT\)\)'
    )
    if pat_card5.search(text):
        text = pat_card5.sub(
            "        // === KORTTI 5: VUOROVAHDIN OMAT TIEDOTTEET (eriytetty NativeStampAnnouncementsCard.kt) ===\n"
            "        appAnnouncementsCard = NativeStampAnnouncementsCard(context)\n"
            "        content.addView(appAnnouncementsCard.rootView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))",
            text,
            count=1,
        )

    old_bg = """        appBulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )"""
    if old_bg in text:
        text = text.replace(old_bg, "        appAnnouncementsCard.applyTheme()", 1)

    old_theme = """        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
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
    if old_theme in text:
        text = text.replace("\n" + old_theme, "", 1)

    old_loc = """        txtAppBulletinsCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        btnDismissAppBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)"""
    if old_loc in text:
        text = text.replace(old_loc, "        appAnnouncementsCard.updateLocalizedLabels()", 1)

    text = text.replace("            appBulletinsCard.visibility = View.GONE", "            appAnnouncementsCard.hide()", 1)

    old_render = """    private fun renderAppBulletinsCard() {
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
    }"""
    if old_render in text:
        text = text.replace(old_render, "    private fun renderAppBulletinsCard() {\n        appAnnouncementsCard.render()\n    }", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def split_and_patch_yearly_report_helper(pkg: Path) -> int:
    yrh_p = pkg / "YearlyReportHelper.kt"
    exp_p = pkg / "YearlyReportExportHelper.kt"
    text, nl = read_text_keep_nl(yrh_p)
    orig = text
    changed = 0

    # 1. Yhteinen YearDataLoader.loadMonthDetailed + UiStyleHelper.areAnimationsEnabled
    if "YearDataLoader.loadMonthDetailed(" not in text:
        old_loop = """        for (month in 1..12) {
            val diskCache = if (isDemo) null else NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            val archivedMonth = if (isDemo || diskCache != null) null else YearlyArchiveStore.loadArchivedMonth(context, year, month)
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache
                    ?: archivedMonth
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null && archivedMonth == null) {
                missingMonths.add(month)
            }"""
        new_loop = """        val demoLazy = lazy { demoShifts }
        val fallbackLazy = lazy { fallbackShifts }
        for (month in 1..12) {
            val loadRes = YearDataLoader.loadMonthDetailed(context, year, month, isDemo, demoLazy, fallbackLazy)
            val md = loadRes.data
            if (!isDemo && month <= maxFetchableMonth && !loadRes.hasPrimarySource) {
                missingMonths.add(month)
            }"""
        if old_loop in text:
            text = text.replace(old_loop, new_loop, 1)

    # 2. Käytä UiStyleHelper.areAnimationsEnabled(context) showDialogissa
    old_anim_local = """        val animationsEnabled = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }"""
    if old_anim_local in text:
        text = text.replace(old_anim_local, "        val animationsEnabled = UiStyleHelper.areAnimationsEnabled(context)", 1)
        text = text.replace("import android.provider.Settings\n", "", 1)

    # 3. Käytä YearDataLoader.resolveYearsWithData pohjana resolveAvailableYears:ssa
    old_resolve = """    private val MONTH_CACHE_YEAR_REGEX = Regex("^vv_month_(\\\\d{4})_")

    fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
        val years = HashSet<Int>()
        years.add(maxYear)
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context).forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        } else {
            for (yOff in 1..4) {
                years.add(maxYear - yOff)
            }
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->
                    if (!f.isFile || f.length() <= 32L) return@forEach
                    val m = MONTH_CACHE_YEAR_REGEX.find(f.name) ?: return@forEach
                    val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                    if (y <= maxYear) years.add(y)
                }
            } catch (_: Exception) {
            }
            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
            YearlyArchiveStore.getArchivedYears(context).forEach { y ->
                if (y <= maxYear) years.add(y)
            }
        }
        return years.sorted()
    }"""
    new_resolve = """    fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
        val years = LinkedHashSet(YearDataLoader.resolveYearsWithData(context, maxYear))
        years.add(maxYear)
        if (!DemoModeHelper.isDemoEnabled(context)) {
            for (yOff in 1..4) {
                years.add(maxYear - yOff)
            }
        }
        return years.sorted()
    }"""
    if old_resolve in text:
        text = text.replace(old_resolve, new_resolve, 1)

    # 4. Tee formatKm internaliksi vientiluokkaa varten
    text = text.replace("    private fun formatKm(km: Double, en: Boolean): String {", "    internal fun formatKm(km: Double, en: Boolean): String {", 1)

    # 5. Eriytä CSV & PDF -vienti tiedostoon YearlyReportExportHelper.kt
    if not exp_p.exists() or "YearlyReportExportHelper.exportCsv(" not in text:
        marker = "    private fun csvEscape(raw: String): String {"
        idx = text.find(marker)
        if idx == -1:
            if exp_p.exists() and "YearlyReportExportHelper.exportCsv(" in text:
                print("  [OK - jo sovellettu] YearlyReportExportHelper.kt")
            else:
                print("  [VIRHE] csvEscape-ankkuri puuttuu: YearlyReportHelper.kt")
                return changed
        else:
            tail = text[idx:]
            # Poista viimeinen sulkeva '}' (YearlyReportHelper-objektin loppusulku)
            last_brace = tail.rfind("\n}")
            if last_brace == -1:
                print("  [VIRHE] YearlyReportHelper loppusulku puuttuu")
                return changed
            export_methods = tail[:last_brace]

            # Muunna export-koodi itsenäiseen YearlyReportExportHelper-objektiin
            export_methods = export_methods.replace(
                "report: YearlyReportData",
                "report: YearlyReportHelper.YearlyReportData",
            )
            export_methods = export_methods.replace(
                "getUnitCommuteKmMap(",
                "YearlyReportHelper.getUnitCommuteKmMap(",
            )
            export_methods = export_methods.replace(
                "formatKm(",
                "YearlyReportHelper.formatKm(",
            )
            export_methods = export_methods.replace(
                "        if (isExporting) return\n        isExporting = true",
                "        if (!isExporting.compareAndSet(false, true)) return",
            )
            export_methods = export_methods.replace(
                "                    isExporting = false",
                "                    isExporting.set(false)",
            )
            export_methods = export_methods.replace(
                'val unitStr = if (en) "h / d" else "h / pv"',
                "val unitStr = DemoModeHelper.str(appCtx, R.string.yearly_pdf_avg_hours_unit)",
            )

            export_kt = """package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Vuosi- ja työmatkakoosteen CSV- ja PDF-vienti.
 * Erotettu YearlyReportHelper.kt-tiedostosta luettavuuden ja ylläpidettävyyden parantamiseksi.
 */
internal object YearlyReportExportHelper {

    private val isExporting = AtomicBoolean(false)

""" + export_methods + "\n}\n"

            if write_new_kt(exp_p, export_kt, "YearlyReportExportHelper.kt"):
                changed += 1

            # Korvaa YearlyReportHelper.kt:n loppu ohuilla delegaateilla
            forwarding = (
                "    fun exportCsv(context: Context, report: YearlyReportData) =\n"
                "        YearlyReportExportHelper.exportCsv(context, report)\n\n"
                "    fun exportPdf(context: Context, report: YearlyReportData) =\n"
                "        YearlyReportExportHelper.exportPdf(context, report)\n"
                "}\n"
            )
            text = text[:idx] + forwarding

            # Poista isExporting-kenttä ja nyt käyttämättömät vienti-importit YearlyReportHelper.kt:sta
            text = text.replace("    @Volatile\n    private var isExporting: Boolean = false\n\n", "", 1)
            for imp_line in [
                "import android.graphics.pdf.PdfDocument\n",
                "import java.io.File\n",
                "import java.io.FileOutputStream\n",
            ]:
                text = text.replace(imp_line, "", 1)
    else:
        print("  [OK - jo sovellettu] YearlyReportExportHelper.kt")

    if text != orig:
        write_text_keep_nl(yrh_p, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")

    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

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

    # Uudet modulaariset apuluokat
    for fname, content in [
        ("JsonFileStore.kt", JSON_FILE_STORE_KT),
        ("YearDataLoader.kt", YEAR_DATA_LOADER_KT),
        ("NativeStampAnnouncementsCard.kt", NATIVE_STAMP_ANNOUNCEMENTS_CARD_KT),
    ]:
        if write_new_kt(pkg / fname, content, fname):
            changed += 1

    # Olemassa olevien tiedostojen korjaukset ja optimoinnit
    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("AppAnnouncementsHelper.kt", patch_app_announcements_helper),
        ("MainActivity.kt", patch_main_activity_preload),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("DayNotesManager.kt", patch_day_notes_manager),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("YearlyArchiveStore.kt", patch_yearly_archive_store),
        ("HolidayMedalHelper.kt", patch_holiday_medal_helper),
        ("YearlyReportExtrasHelper.kt", patch_yearly_report_extras_helper),
        ("YearlyFunStatsHelper.kt", patch_yearly_fun_stats_helper),
        ("YearlyInsightsHelper.kt", patch_yearly_insights_helper),
        ("YearlyShowcaseHelper.kt", patch_yearly_showcase_helper),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
        ("SettingsDialogComponents.kt", patch_settings_dialog_components),
        ("NativeStampView.kt", patch_native_stamp_view),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += split_and_patch_yearly_report_helper(pkg)

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
